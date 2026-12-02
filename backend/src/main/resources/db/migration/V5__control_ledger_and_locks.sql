-- =====================================================================================
-- V5: Control, unified ledger and period locks.
--   * LOCKED payroll periods are READ-ONLY FOREVER (trigger): no unlock, no edit, no delete.
--   * Ledger rows and wage adjustments cannot be inserted/updated/deleted in a LOCKED period.
--     Post-lock corrections are wage_adjustments rows in the next OPEN period.
--   * Every ledger row carries an immutable rate snapshot (required keys enforced by CHECK).
-- =====================================================================================

-- ---------------------------------------------------------------- review queue
CREATE TABLE review_exceptions
(
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    work_date         DATE        NOT NULL,
    epf_no            TEXT REFERENCES employees (epf_no),
    place_id          BIGINT REFERENCES places (id),
    exception_type    TEXT        NOT NULL CHECK (exception_type IN (
                                                                     'MISSING_PUNCH', 'NO_JOB_CODE',
                                                                     'POST_STOP_EXCESS', 'DOUBLE_BOOKED',
                                                                     'UNAPPROVED_OT', 'OVER_MAX_DAILY_SECONDS',
                                                                     'OTHER')),
    source_table      TEXT CHECK (source_table ~ '^[a-z_]{1,63}$'),
    source_ref_id     BIGINT,
    details           JSONB       NOT NULL DEFAULT '{}'::jsonb,
    status            TEXT        NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'RESOLVED', 'DISMISSED')),
    raised_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    resolved_by       TEXT,
    resolved_at       TIMESTAMPTZ,
    resolution_reason TEXT,
    -- Mandatory reason when closing an exception.
    CONSTRAINT review_exceptions_resolution_ck CHECK (
        (status = 'OPEN' AND resolved_by IS NULL AND resolved_at IS NULL)
            OR (status <> 'OPEN' AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL
            AND length(btrim(COALESCE(resolution_reason, ''))) >= 5))
);
CREATE INDEX review_exceptions_open_idx ON review_exceptions (work_date, place_id) WHERE status = 'OPEN';
CREATE INDEX review_exceptions_emp_idx ON review_exceptions (epf_no, work_date);

-- ---------------------------------------------------------------- payroll periods
CREATE TABLE payroll_periods
(
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    period_type TEXT        NOT NULL CHECK (period_type IN ('DAILY', 'WEEKLY', 'MONTHLY')),
    start_date  DATE        NOT NULL,
    end_date    DATE        NOT NULL,
    status      TEXT        NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'LOCKED')),
    locked_by   TEXT,
    locked_at   TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT payroll_periods_dates_ck CHECK (end_date >= start_date),
    CONSTRAINT payroll_periods_lock_ck CHECK (
        (status = 'OPEN' AND locked_by IS NULL AND locked_at IS NULL)
            OR (status = 'LOCKED' AND locked_by IS NOT NULL AND locked_at IS NOT NULL)),
    CONSTRAINT payroll_periods_no_overlap EXCLUDE USING gist (
        period_type WITH =, daterange(start_date, end_date, '[]') WITH &&)
);
REVOKE DELETE ON payroll_periods FROM ${app_role};

CREATE FUNCTION payroll_periods_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF OLD.status = 'LOCKED' THEN
        RAISE EXCEPTION 'payroll period % is LOCKED and read-only forever (% rejected)', OLD.id, TG_OP
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER payroll_periods_guard
    BEFORE UPDATE OR DELETE
    ON payroll_periods
    FOR EACH ROW
EXECUTE FUNCTION payroll_periods_guard();

-- Shared guard for rows that belong to a period. FOR SHARE on the period row blocks a
-- concurrent lock from committing underneath an in-flight write (and vice versa).
CREATE FUNCTION guard_period_is_open() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    v_status TEXT;
BEGIN
    IF TG_OP IN ('UPDATE', 'DELETE') THEN
        SELECT status INTO v_status FROM payroll_periods WHERE id = OLD.period_id FOR SHARE;
        IF v_status = 'LOCKED' THEN
            RAISE EXCEPTION '%: period % is LOCKED; record a wage_adjustment in an OPEN period instead',
                TG_TABLE_NAME, OLD.period_id USING ERRCODE = 'integrity_constraint_violation';
        END IF;
    END IF;
    IF TG_OP IN ('INSERT', 'UPDATE') THEN
        SELECT status INTO v_status FROM payroll_periods WHERE id = NEW.period_id FOR SHARE;
        IF v_status = 'LOCKED' THEN
            RAISE EXCEPTION '%: period % is LOCKED; record a wage_adjustment in an OPEN period instead',
                TG_TABLE_NAME, NEW.period_id USING ERRCODE = 'integrity_constraint_violation';
        END IF;
        RETURN NEW;
    END IF;
    RETURN OLD;
END
$$;

-- ---------------------------------------------------------------- unified daily earnings ledger
CREATE TABLE daily_earnings_ledger
(
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    period_id           BIGINT      NOT NULL REFERENCES payroll_periods (id),
    work_date           DATE        NOT NULL,
    epf_no              TEXT        NOT NULL REFERENCES employees (epf_no),
    place_id            BIGINT      NOT NULL REFERENCES places (id),
    engine_type         TEXT        NOT NULL CHECK (engine_type IN (
                                                                    'A_FACTORY', 'B_TRANSPORT', 'C_EXTRA_WORK',
                                                                    'D_MONTHLY')),
    source_ref_id       BIGINT      NOT NULL,
    code                TEXT        NOT NULL CHECK (code ~ '^[A-Z0-9_-]{2,30}$'),
    normal_sec          INT         NOT NULL DEFAULT 0 CHECK (normal_sec >= 0),
    ot_sec              INT         NOT NULL DEFAULT 0 CHECK (ot_sec >= 0),
    normal_cents        BIGINT      NOT NULL DEFAULT 0 CHECK (normal_cents >= 0),
    ot_cents            BIGINT      NOT NULL DEFAULT 0 CHECK (ot_cents >= 0),
    gross_cents         BIGINT      NOT NULL CHECK (gross_cents >= 0),
    epf_base_cents      BIGINT      NOT NULL DEFAULT 0 CHECK (epf_base_cents >= 0),
    epf_emp_cents       BIGINT      NOT NULL DEFAULT 0 CHECK (epf_emp_cents >= 0),
    epf_empr_cents      BIGINT      NOT NULL DEFAULT 0 CHECK (epf_empr_cents >= 0),
    etf_empr_cents      BIGINT      NOT NULL DEFAULT 0 CHECK (etf_empr_cents >= 0),
    net_cents           BIGINT      NOT NULL,
    rate_snapshot_jsonb JSONB       NOT NULL,
    calc_run_id         UUID        NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ledger_snapshot_ck CHECK (
        jsonb_typeof(rate_snapshot_jsonb) = 'object'
            AND rate_snapshot_jsonb ?& ARRAY ['basic_cents', 'allowance_cents', 'ot_multiplier_num',
            'ot_multiplier_den', 'cost_mode']),
    -- one ledger row per source item per worker per code => re-runs cannot double-pay
    CONSTRAINT ledger_source_uq UNIQUE (engine_type, source_ref_id, epf_no, code)
);
CREATE INDEX ledger_period_emp_idx ON daily_earnings_ledger (period_id, epf_no);
CREATE INDEX ledger_date_place_idx ON daily_earnings_ledger (work_date, place_id);
CREATE INDEX ledger_emp_date_idx ON daily_earnings_ledger (epf_no, work_date);
CREATE TRIGGER ledger_period_open
    BEFORE INSERT OR UPDATE OR DELETE
    ON daily_earnings_ledger
    FOR EACH ROW
EXECUTE FUNCTION guard_period_is_open();

-- ---------------------------------------------------------------- wage adjustments (maker-checker)
CREATE TABLE wage_adjustments
(
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    period_id          BIGINT      NOT NULL REFERENCES payroll_periods (id), -- must be OPEN
    epf_no             TEXT        NOT NULL REFERENCES employees (epf_no),
    adjustment_type    TEXT        NOT NULL CHECK (adjustment_type IN (
                                                                        'POST_LOCK_CORRECTION', 'MANUAL_BONUS',
                                                                        'OTHER')),
    amount_cents       BIGINT      NOT NULL CHECK (amount_cents <> 0), -- signed
    is_epf_eligible    BOOLEAN     NOT NULL DEFAULT FALSE,
    corrects_period_id BIGINT REFERENCES payroll_periods (id),
    corrects_ledger_id BIGINT REFERENCES daily_earnings_ledger (id),
    reason             TEXT        NOT NULL CHECK (length(btrim(reason)) >= 5),
    approval_status    TEXT        NOT NULL DEFAULT 'PENDING'
        CHECK (approval_status IN ('PENDING', 'APPROVED', 'REJECTED')),
    proposed_by        TEXT        NOT NULL,
    proposed_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    reviewed_by        TEXT,
    reviewed_at        TIMESTAMPTZ,
    CONSTRAINT wage_adjustments_four_eyes_ck CHECK (reviewed_by IS NULL OR reviewed_by <> proposed_by),
    CONSTRAINT wage_adjustments_review_ck CHECK (
        (approval_status = 'PENDING' AND reviewed_by IS NULL AND reviewed_at IS NULL)
            OR (approval_status <> 'PENDING' AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL)),
    CONSTRAINT wage_adjustments_not_same_period_ck CHECK (corrects_period_id IS NULL OR corrects_period_id <> period_id)
);
CREATE INDEX wage_adjustments_period_emp_idx ON wage_adjustments (period_id, epf_no);
CREATE TRIGGER wage_adjustments_period_open
    BEFORE INSERT OR UPDATE OR DELETE
    ON wage_adjustments
    FOR EACH ROW
EXECUTE FUNCTION guard_period_is_open();

-- ---------------------------------------------------------------- advances & loans
CREATE TABLE employee_deductions
(
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    epf_no            TEXT        NOT NULL REFERENCES employees (epf_no),
    deduction_type    TEXT        NOT NULL CHECK (deduction_type IN ('SALARY_ADVANCE', 'LOAN', 'OTHER')),
    principal_cents   BIGINT      NOT NULL CHECK (principal_cents > 0),
    installment_cents BIGINT      NOT NULL CHECK (installment_cents > 0),
    balance_cents     BIGINT      NOT NULL CHECK (balance_cents >= 0),
    start_date        DATE        NOT NULL,
    status            TEXT        NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'SETTLED', 'CANCELLED')),
    reason            TEXT        NOT NULL CHECK (length(btrim(reason)) >= 3),
    created_by        TEXT        NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT employee_deductions_amounts_ck CHECK (
        installment_cents <= principal_cents AND balance_cents <= principal_cents)
);
CREATE INDEX employee_deductions_emp_idx ON employee_deductions (epf_no) WHERE status = 'ACTIVE';
CREATE TRIGGER employee_deductions_updated_at
    BEFORE UPDATE
    ON employee_deductions
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();
