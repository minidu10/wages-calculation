package com.wages.payroll.audit;

import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

/**
 * Application-level access to the append-only, hash-chained {@code audit_logs} table.
 * Sequence numbers, timestamps, actor and hashes are assigned by the database trigger;
 * the runtime DB role can only INSERT and SELECT.
 */
@Service
public class AuditLogService {

    private final JdbcClient jdbc;
    private final JsonMapper jsonMapper;

    public AuditLogService(JdbcClient jdbc, JsonMapper jsonMapper) {
        this.jdbc = jdbc;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Appends a business event (e.g. PAYROLL_RUN_STARTED, PERIOD_LOCKED) and returns its seq.
     * Must run under READ COMMITTED: the chain trigger reads the latest row after taking its lock.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public long append(String action, String entityType, String entityId, Map<String, ?> payload) {
        return jdbc.sql("""
                        INSERT INTO audit_logs (actor, action, entity_type, entity_id, payload)
                        VALUES ('', :action, :entityType, :entityId, CAST(:payload AS jsonb))
                        RETURNING seq
                        """)
                .param("action", action)
                .param("entityType", entityType)
                .param("entityId", entityId)
                .param("payload", jsonMapper.writeValueAsString(payload == null ? Map.of() : payload))
                .query(Long.class)
                .single();
    }

    @Transactional(readOnly = true)
    public AuditChainStatus verifyChain() {
        return jdbc.sql("SELECT is_valid, rows_checked, first_invalid_seq, reason FROM audit_verify_chain()")
                .query((rs, n) -> new AuditChainStatus(
                        rs.getBoolean("is_valid"),
                        rs.getLong("rows_checked"),
                        rs.getObject("first_invalid_seq", Long.class),
                        rs.getString("reason")))
                .single();
    }

    public record AuditChainStatus(boolean valid, long rowsChecked, Long firstInvalidSeq, String reason) {
    }
}
