package com.wages.payroll.common;

import java.time.LocalDate;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * History boundary: dates up to the end of the latest LOCKED payroll period are frozen.
 * Versioned master data (shift rules, holidays, rates) may only be created/changed after it.
 */
@Component
public class PeriodLocks {

    private final JdbcClient jdbc;

    public PeriodLocks(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<LocalDate> lockedUntil() {
        return jdbc.sql("SELECT max(end_date) FROM payroll_periods WHERE status = 'LOCKED'")
                .query(LocalDate.class)
                .optional();
    }

    public boolean isOpen(LocalDate date) {
        return lockedUntil().map(date::isAfter).orElse(true);
    }

    public String describeLock() {
        return lockedUntil().map(d -> "payroll is locked up to " + d).orElse("no period is locked");
    }
}
