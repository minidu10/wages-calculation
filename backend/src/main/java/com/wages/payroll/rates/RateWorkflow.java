package com.wages.payroll.rates;

import java.util.function.Consumer;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.wages.payroll.api.error.ApiException;
import com.wages.payroll.common.BusinessClock;
import com.wages.payroll.common.PeriodLocks;
import com.wages.payroll.masterdata.Enums.ApprovalStatus;
import com.wages.payroll.security.CurrentUser;

/**
 * Maker-Checker workflow shared by every rate type.
 * <pre>
 *   propose (maker) -> PENDING --revise/withdraw (same maker)--> ...
 *                      PENDING --approve/reject (different user)--> APPROVED | REJECTED (frozen)
 * </pre>
 * The database independently enforces 4-eyes (CHECK), immutability of reviewed rows (trigger)
 * and "never effective inside a locked period" (trigger); these checks give clear messages first.
 */
@Service
public class RateWorkflow {

    private final PeriodLocks locks;
    private final BusinessClock clock;

    public RateWorkflow(PeriodLocks locks, BusinessClock clock) {
        this.locks = locks;
        this.clock = clock;
    }

    @Transactional
    public <T extends RateVersion> T propose(JpaRepository<T, Long> repo, T rate) {
        requireOpen(rate);
        rate.markProposed(CurrentUser.username());
        return repo.saveAndFlush(rate);
    }

    @Transactional
    public <T extends RateVersion> T revise(JpaRepository<T, Long> repo, long id, int expectedVersion,
                                            Consumer<T> changes) {
        T rate = load(repo, id);
        requirePending(rate);
        requireVersion(rate, expectedVersion);
        requireProposer(rate, "revise");
        changes.accept(rate);
        requireOpen(rate);
        return repo.saveAndFlush(rate);
    }

    @Transactional
    public <T extends RateVersion> void withdraw(JpaRepository<T, Long> repo, long id, int expectedVersion) {
        T rate = load(repo, id);
        requirePending(rate);
        requireVersion(rate, expectedVersion);
        requireProposer(rate, "withdraw");
        repo.delete(rate);
        repo.flush();
    }

    @Transactional
    public <T extends RateVersion> T approve(JpaRepository<T, Long> repo, long id, int expectedVersion, String note) {
        T rate = load(repo, id);
        requirePending(rate);
        requireVersion(rate, expectedVersion);
        requireDifferentChecker(rate);
        requireOpen(rate);
        rate.markReviewed(ApprovalStatus.APPROVED, CurrentUser.username(), clock.now(), blankToNull(note));
        return repo.saveAndFlush(rate);
    }

    @Transactional
    public <T extends RateVersion> T reject(JpaRepository<T, Long> repo, long id, int expectedVersion, String note) {
        if (note == null || note.strip().length() < 5) {
            throw ApiException.badRequest("A rejection needs a reason (at least 5 characters)");
        }
        T rate = load(repo, id);
        requirePending(rate);
        requireVersion(rate, expectedVersion);
        requireDifferentChecker(rate);
        rate.markReviewed(ApprovalStatus.REJECTED, CurrentUser.username(), clock.now(), note.strip());
        return repo.saveAndFlush(rate);
    }

    // ------------------------------------------------------------------ guards

    public <T extends RateVersion> T load(JpaRepository<T, Long> repo, long id) {
        return repo.findById(id).orElseThrow(() -> ApiException.notFound("Rate", id));
    }

    private static void requirePending(RateVersion rate) {
        if (rate.getApprovalStatus() != ApprovalStatus.PENDING) {
            throw ApiException.conflict("Rate " + rate.label() + " is " + rate.getApprovalStatus()
                    + " and can no longer change; propose a new version instead");
        }
    }

    private static void requireVersion(RateVersion rate, int expectedVersion) {
        if (rate.getRowVersion() != expectedVersion) {
            throw ApiException.conflict("Rate " + rate.label() + " was changed after you opened it (version "
                    + expectedVersion + " -> " + rate.getRowVersion() + "). Reload and review it again.");
        }
    }

    private static void requireProposer(RateVersion rate, String action) {
        if (!rate.getProposedBy().equals(CurrentUser.username())) {
            throw ApiException.forbidden("Only the maker who proposed this rate (" + rate.getProposedBy()
                    + ") can " + action + " it");
        }
    }

    private static void requireDifferentChecker(RateVersion rate) {
        if (rate.getProposedBy().equals(CurrentUser.username())) {
            throw ApiException.forbidden("Maker-Checker: you proposed this rate, so a different person must review it");
        }
    }

    private void requireOpen(RateVersion rate) {
        if (rate.getEffectiveFrom() == null) {
            throw ApiException.badRequest("effectiveFrom is required");
        }
        if (!locks.isOpen(rate.getEffectiveFrom())) {
            throw ApiException.conflict("effectiveFrom " + rate.getEffectiveFrom()
                    + " is inside a locked payroll period (" + locks.describeLock() + ")");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
