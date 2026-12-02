package com.wages.payroll.rates;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.wages.payroll.masterdata.Enums.ApprovalStatus;
import com.wages.payroll.security.Authz;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Endpoints shared by the three rate resources. Subclasses bind the entity, request and response
 * types and supply the type-specific mapping and validation.
 *
 * @param <T> entity
 * @param <Q> create/revise request (must expose {@code rowVersion()} for revisions)
 * @param <R> response
 */
public abstract class RateControllerSupport<T extends RateVersion, Q extends RateControllerSupport.RateRequest, R> {

    /** Request bodies carry rowVersion so revisions are applied to the version the maker saw. */
    public interface RateRequest {
        LocalDate effectiveFrom();

        Integer rowVersion();
    }

    public record DecisionRequest(@NotNull Integer rowVersion, @Size(max = 500) String note) {
    }

    /** Maker-Checker metadata included in every rate response. */
    public record Review(ApprovalStatus status, String proposedBy, Instant proposedAt, String reviewedBy,
                         Instant reviewedAt, String reviewNote, int rowVersion) {
        public static Review of(RateVersion r) {
            return new Review(r.getApprovalStatus(), r.getProposedBy(), r.getProposedAt(), r.getReviewedBy(),
                    r.getReviewedAt(), r.getReviewNote(), r.getRowVersion());
        }
    }

    protected final RateWorkflow workflow;

    protected RateControllerSupport(RateWorkflow workflow) {
        this.workflow = workflow;
    }

    protected abstract JpaRepository<T, Long> repository();

    protected abstract T newEntity();

    /** Copy + validate request fields onto the entity (throw ApiException.badRequest on invalid input). */
    protected abstract void apply(T entity, Q request);

    protected abstract R toResponse(T entity);

    protected abstract List<T> search(ApprovalStatus status, String code, Long placeId);

    @GetMapping
    @PreAuthorize(Authz.HEAD_OFFICE)
    @Transactional(readOnly = true)
    public List<R> list(@RequestParam(required = false) ApprovalStatus status,
                        @RequestParam(required = false) String code,
                        @RequestParam(required = false) Long placeId) {
        return search(status, code == null || code.isBlank() ? null : code.strip().toUpperCase(), placeId)
                .stream().map(this::toResponse).toList();
    }

    @GetMapping("/{id}")
    @PreAuthorize(Authz.HEAD_OFFICE)
    @Transactional(readOnly = true)
    public R get(@PathVariable long id) {
        return toResponse(workflow.load(repository(), id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Authz.RATE_MAKER)
    public R propose(@Valid @RequestBody Q request) {
        T entity = newEntity();
        apply(entity, request);
        return toResponse(workflow.propose(repository(), entity));
    }

    @PutMapping("/{id}")
    @PreAuthorize(Authz.RATE_MAKER)
    public R revise(@PathVariable long id, @Valid @RequestBody Q request) {
        if (request.rowVersion() == null) {
            throw com.wages.payroll.api.error.ApiException.badRequest("rowVersion is required when revising");
        }
        return toResponse(workflow.revise(repository(), id, request.rowVersion(), e -> apply(e, request)));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Authz.RATE_MAKER)
    public void withdraw(@PathVariable long id, @RequestParam int rowVersion) {
        workflow.withdraw(repository(), id, rowVersion);
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize(Authz.RATE_CHECKER)
    public R approve(@PathVariable long id, @Valid @RequestBody DecisionRequest decision) {
        return toResponse(workflow.approve(repository(), id, decision.rowVersion(), decision.note()));
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize(Authz.RATE_CHECKER)
    public R reject(@PathVariable long id, @Valid @RequestBody DecisionRequest decision) {
        return toResponse(workflow.reject(repository(), id, decision.rowVersion(), decision.note()));
    }

    // ------------------------------------------------------------------ shared validation helpers

    /** Reduce a cents fraction (num/den) to lowest terms. */
    protected static long[] reduce(long num, long den) {
        long g = gcd(Math.abs(num), den);
        return g > 1 ? new long[]{num / g, den / g} : new long[]{num, den};
    }

    private static long gcd(long a, long b) {
        while (b != 0) {
            long t = a % b;
            a = b;
            b = t;
        }
        return a == 0 ? 1 : a;
    }
}
