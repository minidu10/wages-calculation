package com.wages.payroll.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

import com.wages.payroll.security.Role;
import com.wages.payroll.support.AbstractIntegrationTest;
import com.wages.payroll.support.Fixtures;

/**
 * Exercises PostgreSQL RLS through the application's own DataSource, i.e. exactly the path a
 * request takes: JWT -> SecurityContext -> RlsContextDataSource -> session settings -> policies.
 */
class RowLevelSecurityIntegrationTest extends AbstractIntegrationTest {

    private final Fixtures owner = new Fixtures(ownerJdbc());

    private long placeA;
    private long placeB;
    private String workerA;
    private String workerB;
    private LocalDate day;
    private long allocA;
    private long allocB;

    @BeforeEach
    void setUp() {
        placeA = owner.place("ADDITIVE");
        placeB = owner.place("COST_INCLUSIVE");
        workerA = owner.employee(placeA);
        workerB = owner.employee(placeB);
        day = Fixtures.uniqueDate();
        allocA = owner.allocation(placeA, workerA, day);
        allocB = owner.allocation(placeB, workerB, day);
    }

    private List<Long> visibleAllocations() {
        return appJdbc().queryForList("SELECT id FROM job_allocations WHERE id IN (?, ?) ORDER BY id",
                Long.class, allocA, allocB);
    }

    @Test
    void placeManagerSeesOnlyTheirOwnPlace() {
        authenticateAs("pm.a", placeA, Role.PLACE_MANAGER);
        assertThat(visibleAllocations()).containsExactly(allocA);

        authenticateAs("pm.b", placeB, Role.PLACE_MANAGER);
        assertThat(visibleAllocations()).containsExactly(allocB);
    }

    @Test
    void headOfficeRolesSeeAllPlaces() {
        for (Role role : List.of(Role.MAIN_HR, Role.WAGES_MAKER, Role.FINANCE_APPROVER)) {
            authenticateAs("ho." + role, null, role);
            assertThat(visibleAllocations()).as(role.name()).containsExactly(allocA, allocB);
        }
    }

    @Test
    void failsClosedWithoutContextAndForSystemAdmin() {
        clearAuthentication();
        assertThat(visibleAllocations()).as("anonymous").isEmpty();

        authenticateAs("admin", null, Role.SYSTEM_ADMIN);
        assertThat(visibleAllocations()).as("SYSTEM_ADMIN has no payroll data access").isEmpty();

        authenticateAs("pm.noplace", null, Role.PLACE_MANAGER);
        assertThat(visibleAllocations()).as("place manager without place_id claim").isEmpty();
    }

    @Test
    void contextNeverLeaksBetweenPooledConnectionCheckouts() {
        authenticateAs("pm.a", placeA, Role.PLACE_MANAGER);
        assertThat(visibleAllocations()).containsExactly(allocA);
        authenticateAs("ho", null, Role.WAGES_MAKER);
        assertThat(visibleAllocations()).containsExactly(allocA, allocB);
        clearAuthentication();
        assertThat(visibleAllocations()).isEmpty();
        authenticateAs("pm.b", placeB, Role.PLACE_MANAGER);
        assertThat(visibleAllocations()).containsExactly(allocB);
    }

    @Test
    void placeManagerCannotWriteIntoAnotherPlace() {
        authenticateAs("pm.a", placeA, Role.PLACE_MANAGER);
        assertThatThrownBy(() -> appJdbc().update("""
                        INSERT INTO job_allocations (idempotency_key, work_date, place_id, epf_no, allocated_by)
                        VALUES (?, ?, ?, ?, 'pm.a')""", UUID.randomUUID(), Fixtures.uniqueDate(), placeB, workerB))
                .isInstanceOf(DataAccessException.class)
                .rootCause().hasMessageContaining("row-level security");

        // own place is fine
        int inserted = appJdbc().update("""
                INSERT INTO job_allocations (idempotency_key, work_date, place_id, epf_no, allocated_by)
                VALUES (?, ?, ?, ?, 'pm.a')""", UUID.randomUUID(), Fixtures.uniqueDate(), placeA, workerA);
        assertThat(inserted).isOne();
    }

    @Test
    void placeManagerCannotMoveARowToAnotherPlaceOrTouchForeignRows() {
        authenticateAs("pm.a", placeA, Role.PLACE_MANAGER);
        assertThatThrownBy(() -> appJdbc().update("UPDATE job_allocations SET place_id = ? WHERE id = ?", placeB, allocA))
                .isInstanceOf(DataAccessException.class)
                .rootCause().hasMessageContaining("row-level security");
        assertThat(appJdbc().update("DELETE FROM job_allocations WHERE id = ?", allocB))
                .as("invisible rows cannot be deleted").isZero();
    }

    @Test
    void sectionTimersAndExtraWorkAreScopedToo() {
        ownerJdbc().update("""
                INSERT INTO daily_section_timers (idempotency_key, work_date, place_id, section_timer_group, start_sec, stop_sec, entered_by)
                VALUES (?, ?, ?, 'MACHINE', 28800, 66600, 'x'), (?, ?, ?, 'MACHINE', 28800, 66600, 'x')""",
                UUID.randomUUID(), day, placeA, UUID.randomUUID(), day, placeB);
        long logA = ownerJdbc().queryForObject("""
                INSERT INTO extra_work_logs (idempotency_key, work_date, place_id, task_code, logged_by)
                VALUES (?, ?, ?, 'BGA02', 'x') RETURNING id""", Long.class, UUID.randomUUID(), day, placeA);
        long logB = ownerJdbc().queryForObject("""
                INSERT INTO extra_work_logs (idempotency_key, work_date, place_id, task_code, logged_by)
                VALUES (?, ?, ?, 'BGA02', 'x') RETURNING id""", Long.class, UUID.randomUUID(), day, placeB);
        ownerJdbc().update("INSERT INTO extra_work_participants (extra_work_log_id, place_id, epf_no) VALUES (?, ?, ?), (?, ?, ?)",
                logA, placeA, workerA, logB, placeB, workerB);

        authenticateAs("pm.a", placeA, Role.PLACE_MANAGER);
        assertThat(appJdbc().queryForList("SELECT place_id FROM daily_section_timers WHERE work_date = ?", Long.class, day))
                .containsExactly(placeA);
        assertThat(appJdbc().queryForList("SELECT id FROM extra_work_logs WHERE id IN (?, ?)", Long.class, logA, logB))
                .containsExactly(logA);
        assertThat(appJdbc().queryForList("SELECT epf_no FROM extra_work_participants WHERE extra_work_log_id IN (?, ?)",
                String.class, logA, logB)).containsExactly(workerA);
    }

    @Test
    void crossPlaceTransferIsVisibleToTheReceivingPlace() {
        long slice = ownerJdbc().queryForObject("""
                INSERT INTO allocation_slices (idempotency_key, allocation_id, place_id, job_code, start_sec, end_sec,
                                               transfer_status, transfer_to_place_id, created_by)
                VALUES (?, ?, ?, 'LWAGP01', 28800, 43200, 'TRANSFER_OUT', ?, 'pm.a') RETURNING id""",
                Long.class, UUID.randomUUID(), allocA, placeA, placeB);

        authenticateAs("pm.b", placeB, Role.PLACE_MANAGER);
        assertThat(appJdbc().update("UPDATE allocation_slices SET transfer_status = 'ACCEPTED' WHERE id = ?", slice))
                .as("receiving place accepts the handshake").isOne();

        long third = owner.place("ADDITIVE");
        authenticateAs("pm.c", third, Role.PLACE_MANAGER);
        assertThat(appJdbc().queryForList("SELECT id FROM allocation_slices WHERE id = ?", Long.class, slice)).isEmpty();
    }

    @Test
    void childPlaceIdMustMatchParentAllocation() {
        assertThatThrownBy(() -> ownerJdbc().update("""
                        INSERT INTO allocation_slices (idempotency_key, allocation_id, place_id, job_code, start_sec, created_by)
                        VALUES (?, ?, ?, 'LWAGP01', 28800, 'x')""", UUID.randomUUID(), allocA, placeB))
                .isInstanceOf(DataAccessException.class)
                .rootCause().hasMessageContaining("allocation_slices_allocation_fk");
    }

    @Test
    void placeManagerCanReadButNeverWriteTheLedger() {
        long period = owner.openDailyPeriod(Fixtures.uniqueDate());
        long rowA = ownerJdbc().queryForObject(Fixtures.LEDGER_INSERT, Long.class, period, day, workerA, placeA, allocA);
        long rowB = ownerJdbc().queryForObject(Fixtures.LEDGER_INSERT, Long.class, period, day, workerB, placeB, allocB);

        authenticateAs("pm.a", placeA, Role.PLACE_MANAGER);
        assertThat(appJdbc().queryForList("SELECT id FROM daily_earnings_ledger WHERE id IN (?, ?)", Long.class, rowA, rowB))
                .containsExactly(rowA);
        assertThatThrownBy(() -> appJdbc().queryForObject(Fixtures.LEDGER_INSERT, Long.class,
                period, day, workerA, placeA, allocA + 1_000_000))
                .isInstanceOf(DataAccessException.class)
                .rootCause().hasMessageContaining("row-level security");
        assertThat(appJdbc().update("UPDATE daily_earnings_ledger SET net_cents = 1 WHERE id = ?", rowA))
                .as("UPDATE policy is Head-Office only").isZero();
    }
}
