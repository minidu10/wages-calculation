package com.wages.payroll.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.wages.payroll.support.AbstractIntegrationTest;

/**
 * Guards the non-negotiable precision invariants and the DB privilege model at schema level,
 * so a future migration that sneaks in a float column or an UPDATE grant fails the build.
 */
class SchemaInvariantsIntegrationTest extends AbstractIntegrationTest {

    @Test
    void allMigrationsApplied() {
        List<String> versions = ownerJdbc().queryForList(
                "SELECT version FROM payroll.flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank", String.class);
        assertThat(versions).containsExactly("1", "2", "3", "4", "5", "6", "7", "8");
    }

    @Test
    void noFloatingPointOrDecimalColumnsAnywhere() {
        List<String> offenders = ownerJdbc().queryForList("""
                SELECT table_name || '.' || column_name || ' : ' || data_type
                FROM information_schema.columns
                WHERE table_schema = 'payroll'
                  AND data_type IN ('real', 'double precision', 'numeric', 'money')
                """, String.class);
        assertThat(offenders).as("money must be BIGINT cents, durations INT seconds").isEmpty();
    }

    @Test
    void moneyColumnsAreBigintCentsAndDurationsAreIntSeconds() {
        List<Map<String, Object>> columns = ownerJdbc().queryForList("""
                SELECT table_name, column_name, data_type
                FROM information_schema.columns
                WHERE table_schema = 'payroll' AND table_name <> 'flyway_schema_history'
                  AND (column_name LIKE '%\\_cents' OR column_name LIKE '%\\_cents\\_num'
                       OR column_name LIKE '%\\_cents\\_den' OR column_name LIKE '%\\_sec')
                """);
        assertThat(columns).hasSizeGreaterThan(30);
        for (Map<String, Object> c : columns) {
            String name = (String) c.get("column_name");
            String expected = name.endsWith("_sec") ? "integer" : "bigint";
            assertThat(c.get("data_type"))
                    .as("%s.%s", c.get("table_name"), name)
                    .isEqualTo(expected);
        }
    }

    @Test
    void rowLevelSecurityEnabledOnPlaceScopedTables() {
        List<String> rlsTables = ownerJdbc().queryForList("""
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'payroll' AND c.relkind = 'r' AND c.relrowsecurity
                """, String.class);
        assertThat(rlsTables).contains("job_allocations", "daily_section_timers", "extra_work_logs",
                "daily_earnings_ledger", "allocation_slices", "extra_work_participants");
    }

    @Test
    void appRoleIsLeastPrivileged() {
        Map<String, Object> role = ownerJdbc().queryForMap(
                "SELECT rolsuper, rolbypassrls, rolcreaterole, rolcreatedb FROM pg_roles WHERE rolname = ?", APP_USER);
        assertThat(role).containsEntry("rolsuper", false).containsEntry("rolbypassrls", false)
                .containsEntry("rolcreaterole", false).containsEntry("rolcreatedb", false);

        Long ownedByApp = ownerJdbc().queryForObject("""
                SELECT count(*) FROM pg_tables WHERE schemaname = 'payroll' AND tableowner = ?""", Long.class, APP_USER);
        assertThat(ownedByApp).as("app role must own nothing (owners bypass RLS)").isZero();
    }

    @Test
    void auditLogsGrantIsInsertAndSelectOnly() {
        Map<String, Object> p = ownerJdbc().queryForMap("""
                SELECT has_table_privilege(?, 'payroll.audit_logs', 'SELECT')   AS sel,
                       has_table_privilege(?, 'payroll.audit_logs', 'INSERT')   AS ins,
                       has_table_privilege(?, 'payroll.audit_logs', 'UPDATE')   AS upd,
                       has_table_privilege(?, 'payroll.audit_logs', 'DELETE')   AS del,
                       has_table_privilege(?, 'payroll.audit_logs', 'TRUNCATE') AS trn
                """, APP_USER, APP_USER, APP_USER, APP_USER, APP_USER);
        assertThat(p).containsEntry("sel", true).containsEntry("ins", true)
                .containsEntry("upd", false).containsEntry("del", false).containsEntry("trn", false);
    }

    @Test
    void rawAttendanceAndPeriodsCannotBeDeletedByApp() {
        for (String table : List.of("fingerprint_batches", "normalized_punches", "payroll_periods")) {
            Boolean canDelete = ownerJdbc().queryForObject(
                    "SELECT has_table_privilege(?, 'payroll.' || ?, 'DELETE')", Boolean.class, APP_USER, table);
            assertThat(canDelete).as(table).isFalse();
        }
    }
}
