package com.wages.payroll.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.wages.payroll.security.Role;
import com.wages.payroll.support.AbstractIntegrationTest;
import com.wages.payroll.support.Fixtures;

/** Locked periods are read-only forever; maker-checker and snapshot rules hold at DB level. */
class PayrollIntegrityIntegrationTest extends AbstractIntegrationTest {

    private final Fixtures owner = new Fixtures(ownerJdbc());

    private long place;
    private String worker;

    @BeforeEach
    void setUp() {
        place = owner.place("ADDITIVE");
        worker = owner.employee(place);
        authenticateAs("wages.maker", null, Role.WAGES_MAKER);
    }

    private long ledgerRow(JdbcTemplate jdbc, long period, LocalDate day, long sourceRef) {
        return jdbc.queryForObject(Fixtures.LEDGER_INSERT, Long.class, period, day, worker, place, sourceRef);
    }

    private void lock(long period) {
        appJdbc().update("UPDATE payroll_periods SET status = 'LOCKED', locked_by = 'wages.maker', locked_at = now() WHERE id = ?",
                period);
    }

    // ------------------------------------------------------------------ period locks

    @Test
    void ledgerIsWritableWhileOpenAndFrozenOnceLocked() {
        LocalDate day = Fixtures.uniqueDate();
        long period = owner.openDailyPeriod(day);
        long row = ledgerRow(appJdbc(), period, day, 1);
        assertThat(appJdbc().update("UPDATE daily_earnings_ledger SET net_cents = net_cents WHERE id = ?", row)).isOne();

        lock(period);

        assertThatThrownBy(() -> ledgerRow(appJdbc(), period, day, 2))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("LOCKED");
        assertThatThrownBy(() -> appJdbc().update("UPDATE daily_earnings_ledger SET net_cents = 1 WHERE id = ?", row))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("LOCKED");
        assertThatThrownBy(() -> appJdbc().update("DELETE FROM daily_earnings_ledger WHERE id = ?", row))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("LOCKED");
        // Not even the schema owner can rewrite a locked day.
        assertThatThrownBy(() -> ownerJdbc().update("UPDATE daily_earnings_ledger SET net_cents = 1 WHERE id = ?", row))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("LOCKED");
    }

    @Test
    void lockedPeriodCanNeverBeReopenedEditedOrDeleted() {
        long period = owner.openDailyPeriod(Fixtures.uniqueDate());
        lock(period);

        assertThatThrownBy(() -> appJdbc().update(
                "UPDATE payroll_periods SET status = 'OPEN', locked_by = NULL, locked_at = NULL WHERE id = ?", period))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("read-only forever");
        assertThatThrownBy(() -> appJdbc().update("DELETE FROM payroll_periods WHERE id = ?", period))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("permission denied");
        assertThatThrownBy(() -> ownerJdbc().update("DELETE FROM payroll_periods WHERE id = ?", period))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("read-only forever");
    }

    @Test
    void lockRequiresLockerAndTimestamp() {
        long period = owner.openDailyPeriod(Fixtures.uniqueDate());
        assertThatThrownBy(() -> appJdbc().update("UPDATE payroll_periods SET status = 'LOCKED' WHERE id = ?", period))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("payroll_periods_lock_ck");
    }

    @Test
    void periodsOfTheSameTypeCannotOverlap() {
        LocalDate day = Fixtures.uniqueDate();
        owner.openDailyPeriod(day);
        assertThatThrownBy(() -> owner.openDailyPeriod(day))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("payroll_periods_no_overlap");
    }

    @Test
    void postLockCorrectionsGoToAnOpenPeriodAsApprovedAdjustments() {
        long locked = owner.openDailyPeriod(Fixtures.uniqueDate());
        long open = owner.openDailyPeriod(Fixtures.uniqueDate());
        lock(locked);

        String insert = """
                INSERT INTO wage_adjustments (period_id, epf_no, adjustment_type, amount_cents, corrects_period_id, reason, proposed_by)
                VALUES (?, ?, 'POST_LOCK_CORRECTION', -1500, ?, 'Missed 30 min OT clawback', 'wages.maker') RETURNING id""";
        assertThatThrownBy(() -> appJdbc().queryForObject(insert, Long.class, locked, worker, open))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("LOCKED");

        long adj = appJdbc().queryForObject(insert, Long.class, open, worker, locked);

        // 4-eyes: the maker cannot approve their own adjustment...
        assertThatThrownBy(() -> appJdbc().update("""
                UPDATE wage_adjustments SET approval_status = 'APPROVED', reviewed_by = 'wages.maker', reviewed_at = now()
                WHERE id = ?""", adj))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("wage_adjustments_four_eyes_ck");
        // ...a different approver can.
        assertThat(appJdbc().update("""
                UPDATE wage_adjustments SET approval_status = 'APPROVED', reviewed_by = 'finance.approver', reviewed_at = now()
                WHERE id = ?""", adj)).isOne();
    }

    // ------------------------------------------------------------------ maker-checker rates

    @Test
    void rateApprovalRequiresASecondPersonAndApprovedRatesAreFrozen() {
        long rate = appJdbc().queryForObject("""
                INSERT INTO job_rates (job_code, place_id, section_timer_group, basic_cents, allowance_cents,
                                       full_daily_cents, cost_mode, effective_from, proposed_by)
                VALUES ('LWAGP01', ?, 'MACHINE', 150000, 58000, 208000, 'ADDITIVE', ?, 'wages.maker') RETURNING id""",
                Long.class, place, Fixtures.uniqueDate());

        assertThat(appJdbc().update("UPDATE job_rates SET allowance_cents = 60000, full_daily_cents = 210000 WHERE id = ?", rate))
                .as("PENDING proposals may still be revised").isOne();

        assertThatThrownBy(() -> appJdbc().update("""
                UPDATE job_rates SET approval_status = 'APPROVED', reviewed_by = 'wages.maker', reviewed_at = now() WHERE id = ?""",
                rate)).isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("job_rates_four_eyes_ck");

        appJdbc().update("""
                UPDATE job_rates SET approval_status = 'APPROVED', reviewed_by = 'finance.approver', reviewed_at = now() WHERE id = ?""",
                rate);

        assertThatThrownBy(() -> appJdbc().update("UPDATE job_rates SET basic_cents = 1 WHERE id = ?", rate))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("immutable");
        assertThatThrownBy(() -> appJdbc().update("DELETE FROM job_rates WHERE id = ?", rate))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("immutable");
    }

    // ------------------------------------------------------------------ ledger shape

    @Test
    void ledgerRowsMustCarryAFullRateSnapshot() {
        LocalDate day = Fixtures.uniqueDate();
        long period = owner.openDailyPeriod(day);
        String withoutCostMode = Fixtures.LEDGER_INSERT.replace(",\"cost_mode\":\"ADDITIVE\"", "");
        assertThatThrownBy(() -> appJdbc().queryForObject(withoutCostMode, Long.class, period, day, worker, place, 9L))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("ledger_snapshot_ck");
    }

    @Test
    void theSameSourceItemCannotBePaidTwice() {
        LocalDate day = Fixtures.uniqueDate();
        long period = owner.openDailyPeriod(day);
        ledgerRow(appJdbc(), period, day, 77);
        assertThatThrownBy(() -> ledgerRow(appJdbc(), period, day, 77))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("ledger_source_uq");
    }

    @Test
    void reviewExceptionsNeedAReasonToBeClosed() {
        long id = appJdbc().queryForObject("""
                INSERT INTO review_exceptions (work_date, epf_no, place_id, exception_type)
                VALUES (?, ?, ?, 'POST_STOP_EXCESS') RETURNING id""", Long.class, Fixtures.uniqueDate(), worker, place);
        assertThatThrownBy(() -> appJdbc().update("""
                UPDATE review_exceptions SET status = 'RESOLVED', resolved_by = 'hr', resolved_at = now() WHERE id = ?""", id))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("review_exceptions_resolution_ck");
        assertThat(appJdbc().update("""
                UPDATE review_exceptions SET status = 'RESOLVED', resolved_by = 'hr', resolved_at = now(),
                       resolution_reason = 'Manager confirmed bulk wash-up until 19:20' WHERE id = ?""", id)).isOne();
    }
}
