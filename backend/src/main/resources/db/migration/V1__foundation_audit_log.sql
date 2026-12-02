-- =====================================================================================
-- V1: Foundation — privileges model, RLS helper functions, append-only hash-chained audit log.
--
-- Runs as the schema OWNER (Flyway). The runtime role `${app_role}` is NOT an owner, so:
--   * Row-Level Security policies apply to it (it is created NOBYPASSRLS).
--   * It receives only the privileges granted here.
--
-- Precision invariants for every table in this schema (enforced by SchemaInvariantsIT):
--   * money          -> BIGINT cents        (never REAL / DOUBLE PRECISION / NUMERIC)
--   * durations/time -> INT whole seconds
-- =====================================================================================

CREATE EXTENSION IF NOT EXISTS btree_gist;  -- trusted extension: EXCLUDE constraints on date ranges

GRANT USAGE ON SCHEMA payroll TO ${app_role};

-- Every table/sequence the owner creates in later migrations gets plain DML for the app role.
-- Tables that must be stricter (audit_logs, raw attendance, periods) REVOKE explicitly.
ALTER DEFAULT PRIVILEGES IN SCHEMA payroll
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO ${app_role};
ALTER DEFAULT PRIVILEGES IN SCHEMA payroll
    GRANT USAGE, SELECT ON SEQUENCES TO ${app_role};

-- -------------------------------------------------------------------------------------
-- Session context (set per connection checkout by the backend's RlsContextDataSource):
--   app.place_scope      'ALL'   -> Head Office roles: every place visible
--                        'PLACE' -> field manager: only app.current_place_id
--                        ''/unset-> nothing visible (fail closed)
--   app.current_place_id the JWT place_id claim
--   app.current_user     JWT preferred_username, recorded as audit actor
-- -------------------------------------------------------------------------------------
CREATE FUNCTION rls_place_visible(p_place_id BIGINT) RETURNS BOOLEAN
    LANGUAGE sql STABLE PARALLEL SAFE AS
$$
SELECT CASE current_setting('app.place_scope', true)
           WHEN 'ALL' THEN TRUE
           WHEN 'PLACE' THEN p_place_id IS NOT NULL
               AND p_place_id = NULLIF(current_setting('app.current_place_id', true), '')::BIGINT
           ELSE FALSE
       END
$$;

CREATE FUNCTION rls_is_head_office() RETURNS BOOLEAN
    LANGUAGE sql STABLE PARALLEL SAFE AS
$$
SELECT current_setting('app.place_scope', true) IS NOT DISTINCT FROM 'ALL'
$$;

CREATE FUNCTION set_updated_at() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    NEW.updated_at := now();
    RETURN NEW;
END
$$;

-- =====================================================================================
-- AUDIT LOG: append-only, SHA-256 hash chain.
--   row_hash = sha256( canonical JSON array of [seq, occurred_at, actor, db_user, action,
--                      entity_type, entity_id, payload, txid, prev_hash] )
--   prev_hash of seq 1 is 64 zeros (genesis).
-- seq/occurred_at/prev_hash/row_hash/txid/db_user are ALWAYS computed by the trigger;
-- client-supplied values are overwritten.
-- =====================================================================================
CREATE TABLE audit_logs
(
    seq         BIGINT PRIMARY KEY,
    occurred_at TIMESTAMPTZ NOT NULL,
    actor       TEXT        NOT NULL,
    db_user     TEXT        NOT NULL,
    action      TEXT        NOT NULL CHECK (length(action) BETWEEN 1 AND 100),
    entity_type TEXT        NOT NULL CHECK (length(entity_type) BETWEEN 1 AND 100),
    entity_id   TEXT,
    payload     JSONB       NOT NULL DEFAULT '{}'::jsonb,
    txid        BIGINT      NOT NULL,
    prev_hash   TEXT        NOT NULL CHECK (prev_hash ~ '^[0-9a-f]{64}$'),
    row_hash    TEXT        NOT NULL UNIQUE CHECK (row_hash ~ '^[0-9a-f]{64}$')
);

CREATE INDEX audit_logs_entity_idx ON audit_logs (entity_type, entity_id);
CREATE INDEX audit_logs_occurred_at_idx ON audit_logs (occurred_at);

-- App role: INSERT + SELECT only. No UPDATE, DELETE, TRUNCATE, REFERENCES or TRIGGER.
REVOKE ALL ON audit_logs FROM ${app_role};
GRANT SELECT, INSERT ON audit_logs TO ${app_role};

CREATE FUNCTION audit_compute_hash(p_seq BIGINT, p_occurred_at TIMESTAMPTZ, p_actor TEXT, p_db_user TEXT,
                                   p_action TEXT, p_entity_type TEXT, p_entity_id TEXT, p_payload JSONB,
                                   p_txid BIGINT, p_prev_hash TEXT) RETURNS TEXT
    LANGUAGE sql STABLE AS
$$
SELECT encode(sha256(convert_to(jsonb_build_array(
                                        p_seq,
                                        to_char(p_occurred_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
                                        p_actor, p_db_user, p_action, p_entity_type, p_entity_id,
                                        p_payload, p_txid, p_prev_hash)::text, 'UTF8')), 'hex')
$$;

CREATE FUNCTION audit_logs_chain() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    v_last_seq  BIGINT;
    v_last_hash TEXT;
BEGIN
    -- Serialise appends until COMMIT so the chain is strictly linear and gapless.
    -- (Advisory locks need no table privilege, unlike LOCK TABLE.)
    PERFORM pg_advisory_xact_lock(724300001);

    -- New statement => fresh READ COMMITTED snapshot that sees the previous holder's commit.
    SELECT seq, row_hash INTO v_last_seq, v_last_hash FROM audit_logs ORDER BY seq DESC LIMIT 1;

    NEW.seq         := COALESCE(v_last_seq, 0) + 1;
    NEW.prev_hash   := COALESCE(v_last_hash, repeat('0', 64));
    NEW.occurred_at := clock_timestamp();
    NEW.txid        := pg_current_xact_id()::text::BIGINT;
    NEW.db_user     := session_user;
    NEW.actor       := COALESCE(NULLIF(current_setting('app.current_user', true), ''),
                                NULLIF(NEW.actor, ''),
                                'db:' || session_user);
    NEW.payload     := COALESCE(NEW.payload, '{}'::jsonb);
    NEW.row_hash    := audit_compute_hash(NEW.seq, NEW.occurred_at, NEW.actor, NEW.db_user, NEW.action,
                                          NEW.entity_type, NEW.entity_id, NEW.payload, NEW.txid, NEW.prev_hash);
    RETURN NEW;
END
$$;

CREATE TRIGGER audit_logs_10_chain
    BEFORE INSERT
    ON audit_logs
    FOR EACH ROW
EXECUTE FUNCTION audit_logs_chain();

-- Second line of defence (also stops the owner unless triggers are deliberately disabled,
-- which the chain verifier would then expose).
CREATE FUNCTION audit_logs_block_mutation() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'audit_logs is append-only: % is not allowed', TG_OP
        USING ERRCODE = 'insufficient_privilege';
END
$$;

CREATE TRIGGER audit_logs_20_no_update_delete
    BEFORE UPDATE OR DELETE
    ON audit_logs
    FOR EACH ROW
EXECUTE FUNCTION audit_logs_block_mutation();

CREATE TRIGGER audit_logs_30_no_truncate
    BEFORE TRUNCATE
    ON audit_logs
    FOR EACH STATEMENT
EXECUTE FUNCTION audit_logs_block_mutation();

-- Recompute the whole chain. Detects edited rows, re-linked rows and deleted head/middle rows.
-- (Truncation of the newest rows needs an external anchor of the latest row_hash — Phase 6.)
CREATE FUNCTION audit_verify_chain()
    RETURNS TABLE
            (
                is_valid          BOOLEAN,
                rows_checked      BIGINT,
                first_invalid_seq BIGINT,
                reason            TEXT
            )
    LANGUAGE plpgsql STABLE AS
$$
DECLARE
    r          audit_logs%ROWTYPE;
    v_prev     TEXT   := repeat('0', 64);
    v_expected BIGINT := 1;
    v_checked  BIGINT := 0;
BEGIN
    FOR r IN SELECT * FROM audit_logs ORDER BY seq
        LOOP
            IF r.seq <> v_expected THEN
                RETURN QUERY SELECT FALSE, v_checked, r.seq, format('sequence gap: expected %s', v_expected);
                RETURN;
            END IF;
            IF r.prev_hash <> v_prev THEN
                RETURN QUERY SELECT FALSE, v_checked, r.seq, 'prev_hash does not match previous row_hash';
                RETURN;
            END IF;
            IF r.row_hash <> audit_compute_hash(r.seq, r.occurred_at, r.actor, r.db_user, r.action, r.entity_type,
                                                r.entity_id, r.payload, r.txid, r.prev_hash) THEN
                RETURN QUERY SELECT FALSE, v_checked, r.seq, 'row_hash does not match row contents';
                RETURN;
            END IF;
            v_prev := r.row_hash;
            v_expected := v_expected + 1;
            v_checked := v_checked + 1;
        END LOOP;
    RETURN QUERY SELECT TRUE, v_checked, NULL::BIGINT, NULL::TEXT;
END
$$;

-- Generic row-change auditing, attached to sensitive tables in V7.
-- TG_ARGV[0] = primary-key column name; TG_ARGV[1..] = columns to redact (ciphertext etc.).
CREATE FUNCTION audit_row_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    v_old    JSONB;
    v_new    JSONB;
    v_pk_col TEXT := COALESCE(TG_ARGV[0], 'id');
    i        INT;
BEGIN
    IF TG_OP IN ('UPDATE', 'DELETE') THEN
        v_old := to_jsonb(OLD);
    END IF;
    IF TG_OP IN ('INSERT', 'UPDATE') THEN
        v_new := to_jsonb(NEW);
    END IF;

    IF TG_NARGS > 1 THEN
        FOR i IN 1 .. TG_NARGS - 1
            LOOP
                IF v_old ? TG_ARGV[i] AND v_old ->> TG_ARGV[i] IS NOT NULL THEN
                    v_old := jsonb_set(v_old, ARRAY [TG_ARGV[i]], to_jsonb('[redacted:sha256:' || left(encode(sha256(convert_to(v_old ->> TG_ARGV[i], 'UTF8')), 'hex'), 16) || ']'));
                END IF;
                IF v_new ? TG_ARGV[i] AND v_new ->> TG_ARGV[i] IS NOT NULL THEN
                    v_new := jsonb_set(v_new, ARRAY [TG_ARGV[i]], to_jsonb('[redacted:sha256:' || left(encode(sha256(convert_to(v_new ->> TG_ARGV[i], 'UTF8')), 'hex'), 16) || ']'));
                END IF;
            END LOOP;
    END IF;

    IF TG_OP = 'UPDATE' AND v_old = v_new THEN
        RETURN NULL; -- no-op update: nothing to record
    END IF;

    INSERT INTO audit_logs (actor, action, entity_type, entity_id, payload)
    VALUES (NULL, 'ROW_' || TG_OP, TG_TABLE_NAME, COALESCE(v_new, v_old) ->> v_pk_col,
            CASE TG_OP
                WHEN 'INSERT' THEN jsonb_build_object('new', v_new)
                WHEN 'DELETE' THEN jsonb_build_object('old', v_old)
                ELSE jsonb_build_object('old', v_old, 'new', v_new)
            END);
    RETURN NULL;
END
$$;
