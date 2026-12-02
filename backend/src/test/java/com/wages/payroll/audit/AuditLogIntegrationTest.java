package com.wages.payroll.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Savepoint;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import com.wages.payroll.security.Role;
import com.wages.payroll.support.AbstractIntegrationTest;
import com.wages.payroll.support.Fixtures;

class AuditLogIntegrationTest extends AbstractIntegrationTest {

    private static final String ZERO_HASH = "0".repeat(64);

    @Autowired
    AuditLogService auditLogService;

    @Test
    void appendLinksEachRowToThePreviousHash() {
        long first = auditLogService.append("TEST_EVENT", "test", "1", Map.of("n", 1));
        long second = auditLogService.append("TEST_EVENT", "test", "2", Map.of("n", 2));

        assertThat(second).isEqualTo(first + 1);
        Map<String, Object> prev = ownerJdbc().queryForMap("SELECT row_hash FROM audit_logs WHERE seq = ?", first);
        Map<String, Object> next = ownerJdbc().queryForMap("SELECT prev_hash FROM audit_logs WHERE seq = ?", second);
        assertThat(next.get("prev_hash")).isEqualTo(prev.get("row_hash"));
        assertThat(ownerJdbc().queryForObject("SELECT prev_hash FROM audit_logs WHERE seq = 1", String.class))
                .isEqualTo(ZERO_HASH);
        assertThat(auditLogService.verifyChain().valid()).isTrue();
    }

    @Test
    void clientSuppliedChainFieldsAreOverwrittenByTrigger() {
        appJdbc().update("""
                INSERT INTO audit_logs (seq, occurred_at, actor, db_user, action, entity_type, payload, txid, prev_hash, row_hash)
                VALUES (999999, '1999-01-01', 'forged-actor', 'forged', 'FORGE', 'test', '{}', 1, ?, ?)""",
                "f".repeat(64), "e".repeat(64));

        Map<String, Object> row = ownerJdbc().queryForMap(
                "SELECT seq, actor, db_user, row_hash, occurred_at FROM audit_logs WHERE action = 'FORGE'");
        assertThat((Long) row.get("seq")).isLessThan(999999);
        assertThat(row.get("row_hash")).isNotEqualTo("e".repeat(64));
        assertThat(row.get("db_user")).isEqualTo(APP_USER);
        assertThat(row.get("actor")).as("no app user on this thread").isEqualTo("forged-actor");
        assertThat(auditLogService.verifyChain().valid()).isTrue();
    }

    @Test
    void appRoleCannotUpdateDeleteOrTruncate() {
        auditLogService.append("TEST_EVENT", "test", "x", Map.of());
        for (String sql : List.of("UPDATE audit_logs SET payload = '{}' WHERE seq = 1",
                "DELETE FROM audit_logs WHERE seq = 1", "TRUNCATE audit_logs")) {
            assertThatThrownBy(() -> appJdbc().execute(sql))
                    .as(sql).isInstanceOf(DataAccessException.class)
                    .rootCause().hasMessageContaining("permission denied");
        }
    }

    @Test
    void evenTheOwnerCannotMutateThroughTheTriggerGuard() {
        auditLogService.append("TEST_EVENT", "test", "y", Map.of());
        for (String sql : List.of("UPDATE audit_logs SET actor = 'x' WHERE seq = 1",
                "DELETE FROM audit_logs WHERE seq = 1", "TRUNCATE audit_logs")) {
            assertThatThrownBy(() -> ownerJdbc().execute(sql))
                    .as(sql).isInstanceOf(DataAccessException.class)
                    .rootCause().hasMessageContaining("append-only");
        }
    }

    @Test
    void verifierDetectsEditedAndDeletedRowsWhenTriggersAreBypassed() throws Exception {
        long a = auditLogService.append("PAYROLL_LOCKED", "payroll_periods", "41", Map.of("total_cents", 100000));
        long b = auditLogService.append("PAYROLL_LOCKED", "payroll_periods", "42", Map.of("total_cents", 200000));

        DriverManagerDataSource owner = (DriverManagerDataSource) ownerJdbc().getDataSource();
        try (Connection c = owner.getConnection()) {
            c.setAutoCommit(false);
            try (Statement st = c.createStatement()) {
                // A rogue DBA (schema owner) disables the guard trigger...
                st.execute("ALTER TABLE audit_logs DISABLE TRIGGER audit_logs_20_no_update_delete");

                // ...and rewrites an amount.
                Savepoint beforeEdit = c.setSavepoint();
                st.execute("UPDATE audit_logs SET payload = '{\"total_cents\": 1}' WHERE seq = " + b);
                assertVerification(st, false, b, "row_hash");
                c.rollback(beforeEdit);
                assertVerification(st, true, null, null);

                // ...or deletes a row from the middle of the chain.
                st.execute("DELETE FROM audit_logs WHERE seq = " + a);
                assertVerification(st, false, b, "sequence gap");
            } finally {
                c.rollback(); // leave the shared chain untouched for other tests
            }
        }
        assertThat(auditLogService.verifyChain().valid()).isTrue();
    }

    private static void assertVerification(Statement st, boolean valid, Long firstInvalidSeq, String reason)
            throws Exception {
        try (ResultSet rs = st.executeQuery("SELECT is_valid, first_invalid_seq, reason FROM audit_verify_chain()")) {
            rs.next();
            assertThat(rs.getBoolean("is_valid")).isEqualTo(valid);
            assertThat(rs.getObject("first_invalid_seq", Long.class)).isEqualTo(firstInvalidSeq);
            if (reason != null) {
                assertThat(rs.getString("reason")).contains(reason);
            }
        }
    }

    @Test
    void concurrentAppendsProduceAGaplessValidChain() throws Exception {
        long before = ownerJdbc().queryForObject("SELECT count(*) FROM audit_logs", Long.class);
        int threads = 8;
        int perThread = 25;
        List<Callable<Void>> tasks = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            int worker = t;
            tasks.add(() -> {
                for (int i = 0; i < perThread; i++) {
                    auditLogService.append("CONCURRENT", "test", worker + "-" + i, Map.of("i", i));
                }
                return null;
            });
        }
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (Future<Void> f : pool.invokeAll(tasks)) {
                f.get();
            }
        }

        long after = ownerJdbc().queryForObject("SELECT count(*) FROM audit_logs", Long.class);
        assertThat(after - before).isEqualTo((long) threads * perThread);
        long maxSeq = ownerJdbc().queryForObject("SELECT max(seq) FROM audit_logs", Long.class);
        assertThat(maxSeq).as("gapless").isEqualTo(after);
        AuditLogService.AuditChainStatus status = auditLogService.verifyChain();
        assertThat(status.valid()).isTrue();
        assertThat(status.rowsChecked()).isEqualTo(after);
    }

    @Test
    void rowChangesOnSensitiveTablesAreAuditedWithTheJwtUserAsActor() {
        authenticateAs("wages.maker.test", null, Role.WAGES_MAKER);
        String code = Fixtures.uniqueCode("AUD");
        appJdbc().update("INSERT INTO places (code, name, cost_mode) VALUES (?, 'Audited', 'ADDITIVE')", code);
        appJdbc().update("UPDATE places SET cost_mode = 'COST_INCLUSIVE' WHERE code = ?", code);

        List<Map<String, Object>> rows = ownerJdbc().queryForList("""
                SELECT action, actor, payload->'new'->>'cost_mode' AS new_mode, payload->'old'->>'cost_mode' AS old_mode
                FROM audit_logs WHERE entity_type = 'places' AND payload->'new'->>'code' = ? ORDER BY seq""", code);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("action", "ROW_INSERT").containsEntry("actor", "wages.maker.test");
        assertThat(rows.get(1)).containsEntry("action", "ROW_UPDATE")
                .containsEntry("old_mode", "ADDITIVE").containsEntry("new_mode", "COST_INCLUSIVE");
    }

    @Test
    void encryptedEmployeeFieldsAreRedactedInAuditPayload() {
        authenticateAs("hr.test", null, Role.MAIN_HR);
        long place = new Fixtures(ownerJdbc()).place("ADDITIVE");
        String epf = Fixtures.uniqueCode("E");
        appJdbc().update("""
                INSERT INTO employees (epf_no, full_name, home_place_id, pay_cycle, nic_encrypted)
                VALUES (?, 'Redaction Test', ?, 'MONTHLY', decode('deadbeef', 'hex'))""", epf, place);

        String nicInAudit = ownerJdbc().queryForObject("""
                SELECT payload->'new'->>'nic_encrypted' FROM audit_logs
                WHERE entity_type = 'employees' AND entity_id = ?""", String.class, epf);
        assertThat(nicInAudit).startsWith("[redacted:sha256:").doesNotContain("deadbeef");
    }
}
