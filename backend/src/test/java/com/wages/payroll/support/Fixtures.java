package com.wages.payroll.support;

import java.time.LocalDate;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Fixture rows with unique keys, so test classes can share one database without collisions.
 * Inserted through the owner connection (bypasses RLS) unless stated otherwise.
 */
public final class Fixtures {

    private static final AtomicLong DAY_OFFSET = new AtomicLong();
    private static final LocalDate BASE_DATE = LocalDate.of(2001, 1, 1);

    private final JdbcTemplate jdbc;

    public Fixtures(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static String uniqueCode(String prefix) {
        byte[] bytes = new byte[4];
        ThreadLocalRandom.current().nextBytes(bytes);
        return prefix + HexFormat.of().withUpperCase().formatHex(bytes);
    }

    /** A date no other fixture has used, so DAILY periods never overlap. */
    public static LocalDate uniqueDate() {
        return BASE_DATE.plusDays(DAY_OFFSET.incrementAndGet());
    }

    public long place(String costMode) {
        return jdbc.queryForObject(
                "INSERT INTO places (code, name, cost_mode) VALUES (?, ?, ?) RETURNING id", Long.class,
                uniqueCode("P"), "Test place", costMode);
    }

    public String employee(long homePlaceId) {
        String epfNo = uniqueCode("E");
        jdbc.update("INSERT INTO employees (epf_no, full_name, home_place_id, pay_cycle) VALUES (?, ?, ?, 'WEEKLY')",
                epfNo, "Worker " + epfNo, homePlaceId);
        return epfNo;
    }

    public long allocation(long placeId, String epfNo, LocalDate workDate) {
        return jdbc.queryForObject("""
                        INSERT INTO job_allocations (idempotency_key, work_date, place_id, epf_no, allocated_by)
                        VALUES (?, ?, ?, ?, 'fixture') RETURNING id""", Long.class,
                UUID.randomUUID(), workDate, placeId, epfNo);
    }

    public long openDailyPeriod(LocalDate date) {
        return jdbc.queryForObject("""
                        INSERT INTO payroll_periods (period_type, start_date, end_date)
                        VALUES ('DAILY', ?, ?) RETURNING id""", Long.class, date, date);
    }

    /** Ledger INSERT statement with a valid rate snapshot; params: period, date, epf, place, sourceRef. */
    public static final String LEDGER_INSERT = """
            INSERT INTO daily_earnings_ledger
              (period_id, work_date, epf_no, place_id, engine_type, source_ref_id, code,
               normal_sec, ot_sec, normal_cents, ot_cents, gross_cents,
               epf_base_cents, epf_emp_cents, epf_empr_cents, etf_empr_cents, net_cents,
               rate_snapshot_jsonb, calc_run_id)
            VALUES (?, ?, ?, ?, 'A_FACTORY', ?, 'LWAGP01',
                    28800, 0, 208000, 0, 208000,
                    150000, 12000, 18000, 4500, 196000,
                    '{"basic_cents":150000,"allowance_cents":58000,"ot_multiplier_num":3,
                      "ot_multiplier_den":2,"cost_mode":"ADDITIVE"}'::jsonb, gen_random_uuid())
            RETURNING id""";
}
