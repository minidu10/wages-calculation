-- =====================================================================================
-- V3: Versioned rates with Maker-Checker (4-eyes) approval.
--   * A rate version is proposed (PENDING) by a maker and APPROVED/REJECTED by a different
--     user (CHECK reviewed_by <> proposed_by).
--   * Reviewed versions are frozen: no UPDATE/DELETE (trigger). Changes = new version with a
--     later effective_from, so historical payslips can never be altered.
--   * Fractional per-unit rates are integer fractions of CENTS: cents/unit = num / den.
--     e.g. Rs 0.013 per bag = 1.3 cents = 13/10.
-- =====================================================================================

CREATE FUNCTION guard_reviewed_rate() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF OLD.approval_status <> 'PENDING' THEN
        RAISE EXCEPTION '% row % is % and immutable; propose a new version instead',
            TG_TABLE_NAME, OLD.id, OLD.approval_status
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END
$$;

-- ---------------------------------------------------------------- factory job codes (LWAGP)
CREATE TABLE job_rates
(
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    job_code            TEXT        NOT NULL CHECK (job_code ~ '^[A-Z0-9_-]{2,30}$'),
    place_id            BIGINT      NOT NULL REFERENCES places (id),
    section_timer_group TEXT        NOT NULL CHECK (section_timer_group ~ '^[A-Z_]{2,30}$'),
    description         TEXT CHECK (length(description) <= 300),
    basic_cents         BIGINT      NOT NULL CHECK (basic_cents >= 0),
    allowance_cents     BIGINT      NOT NULL CHECK (allowance_cents >= 0),
    full_daily_cents    BIGINT      NOT NULL CHECK (full_daily_cents > 0),
    cost_mode           TEXT        NOT NULL CHECK (cost_mode IN ('ADDITIVE', 'COST_INCLUSIVE')),
    ot_multiplier_num   INT         NOT NULL DEFAULT 3 CHECK (ot_multiplier_num > 0),
    ot_multiplier_den   INT         NOT NULL DEFAULT 2 CHECK (ot_multiplier_den > 0),
    is_epf_eligible     BOOLEAN     NOT NULL DEFAULT FALSE, -- allowance/OT counted for EPF/ETF
    effective_from      DATE        NOT NULL,
    approval_status     TEXT        NOT NULL DEFAULT 'PENDING'
        CHECK (approval_status IN ('PENDING', 'APPROVED', 'REJECTED')),
    proposed_by         TEXT        NOT NULL,
    proposed_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    reviewed_by         TEXT,
    reviewed_at         TIMESTAMPTZ,
    review_note         TEXT,
    CONSTRAINT job_rates_basic_le_full_ck CHECK (basic_cents <= full_daily_cents),
    CONSTRAINT job_rates_four_eyes_ck CHECK (reviewed_by IS NULL OR reviewed_by <> proposed_by),
    CONSTRAINT job_rates_review_ck CHECK (
        (approval_status = 'PENDING' AND reviewed_by IS NULL AND reviewed_at IS NULL)
            OR (approval_status <> 'PENDING' AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL))
);
CREATE UNIQUE INDEX job_rates_one_approved_uq
    ON job_rates (job_code, place_id, effective_from) WHERE approval_status = 'APPROVED';
CREATE UNIQUE INDEX job_rates_one_pending_uq
    ON job_rates (job_code, place_id, effective_from) WHERE approval_status = 'PENDING';
CREATE INDEX job_rates_lookup_idx ON job_rates (place_id, job_code, effective_from DESC);
CREATE TRIGGER job_rates_guard_reviewed
    BEFORE UPDATE OR DELETE
    ON job_rates
    FOR EACH ROW
EXECUTE FUNCTION guard_reviewed_rate();

-- ---------------------------------------------------------------- transport (BGT) rates
CREATE TABLE transport_rates
(
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    rate_code       TEXT        NOT NULL CHECK (rate_code ~ '^BGT[0-9]{2,3}$'),
    pay_structure   TEXT        NOT NULL CHECK (pay_structure IN (
                                                                  'WEIGHT_VOLUME', 'FIXED_ROUTE_DUTY', 'UNIT_LOAD',
                                                                  'WAITING_TIME', 'MEAL_BATA',
                                                                  'HELPER_FACTORY_FALLBACK', 'MONTHLY_FIXED')),
    description     TEXT CHECK (length(description) <= 300),
    place_id        BIGINT REFERENCES places (id),
    route_code      TEXT CHECK (route_code ~ '^[A-Z0-9_-]{1,30}$'),
    km_tier         TEXT CHECK (km_tier IN ('KM_0_99', 'KM_100_300', 'KM_300_PLUS')),
    material        TEXT CHECK (material IN ('DRY', 'WET')),
    vehicle_class   TEXT CHECK (vehicle_class IN ('LQ', 'LP', 'LN_LJ')),
    crew_role       TEXT CHECK (crew_role IN ('DRIVER', 'HELPER', 'CREW_POOL')),
    unit            TEXT        NOT NULL CHECK (unit IN (
                                                         'KG', 'LITER', 'TRIP', 'DUTY_8H', 'HOUR', 'TRACTOR_LOAD',
                                                         'PALLET', 'HUSK', 'BAG', 'BATA_MORNING', 'BATA_LUNCH',
                                                         'BATA_DINNER', 'BATA_AFTER_9PM', 'DAY', 'MONTH')),
    rate_cents_num  BIGINT      NOT NULL CHECK (rate_cents_num >= 0),
    rate_cents_den  BIGINT      NOT NULL DEFAULT 1 CHECK (rate_cents_den > 0),
    epf_no          TEXT REFERENCES employees (epf_no), -- employee-specific rate (e.g. BGT14 monthly base)
    is_epf_eligible BOOLEAN     NOT NULL DEFAULT FALSE,
    effective_from  DATE        NOT NULL,
    approval_status TEXT        NOT NULL DEFAULT 'PENDING'
        CHECK (approval_status IN ('PENDING', 'APPROVED', 'REJECTED')),
    proposed_by     TEXT        NOT NULL,
    proposed_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    reviewed_by     TEXT,
    reviewed_at     TIMESTAMPTZ,
    review_note     TEXT,
    CONSTRAINT transport_rates_four_eyes_ck CHECK (reviewed_by IS NULL OR reviewed_by <> proposed_by),
    CONSTRAINT transport_rates_review_ck CHECK (
        (approval_status = 'PENDING' AND reviewed_by IS NULL AND reviewed_at IS NULL)
            OR (approval_status <> 'PENDING' AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL))
);
CREATE UNIQUE INDEX transport_rates_one_approved_uq
    ON transport_rates (rate_code, COALESCE(place_id, 0), COALESCE(route_code, ''), COALESCE(km_tier, ''),
                        COALESCE(material, ''), COALESCE(vehicle_class, ''), COALESCE(crew_role, ''), unit,
                        COALESCE(epf_no, ''), effective_from)
    WHERE approval_status = 'APPROVED';
CREATE INDEX transport_rates_lookup_idx ON transport_rates (rate_code, effective_from DESC);
CREATE TRIGGER transport_rates_guard_reviewed
    BEFORE UPDATE OR DELETE
    ON transport_rates
    FOR EACH ROW
EXECUTE FUNCTION guard_reviewed_rate();

-- ---------------------------------------------------------------- extra work (BGA) rates
CREATE TABLE extra_work_rates
(
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    task_code       TEXT        NOT NULL CHECK (task_code ~ '^BGA[0-9]{2,3}$'),
    place_id        BIGINT REFERENCES places (id),
    pay_type        TEXT        NOT NULL CHECK (pay_type IN ('TEAM_POOL', 'PIECE_RATE')),
    description     TEXT CHECK (length(description) <= 300),
    pool_cents      BIGINT CHECK (pool_cents > 0),
    piece_unit      TEXT CHECK (piece_unit ~ '^[A-Z_]{2,30}$'),
    rate_cents_num  BIGINT CHECK (rate_cents_num >= 0),
    rate_cents_den  BIGINT CHECK (rate_cents_den > 0),
    is_epf_eligible BOOLEAN     NOT NULL DEFAULT FALSE,
    effective_from  DATE        NOT NULL,
    approval_status TEXT        NOT NULL DEFAULT 'PENDING'
        CHECK (approval_status IN ('PENDING', 'APPROVED', 'REJECTED')),
    proposed_by     TEXT        NOT NULL,
    proposed_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    reviewed_by     TEXT,
    reviewed_at     TIMESTAMPTZ,
    review_note     TEXT,
    CONSTRAINT extra_work_rates_shape_ck CHECK (
        (pay_type = 'TEAM_POOL' AND pool_cents IS NOT NULL AND rate_cents_num IS NULL AND rate_cents_den IS NULL)
            OR (pay_type = 'PIECE_RATE' AND pool_cents IS NULL AND piece_unit IS NOT NULL
            AND rate_cents_num IS NOT NULL AND rate_cents_den IS NOT NULL)),
    CONSTRAINT extra_work_rates_four_eyes_ck CHECK (reviewed_by IS NULL OR reviewed_by <> proposed_by),
    CONSTRAINT extra_work_rates_review_ck CHECK (
        (approval_status = 'PENDING' AND reviewed_by IS NULL AND reviewed_at IS NULL)
            OR (approval_status <> 'PENDING' AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL))
);
CREATE UNIQUE INDEX extra_work_rates_one_approved_uq
    ON extra_work_rates (task_code, COALESCE(place_id, 0), effective_from) WHERE approval_status = 'APPROVED';
CREATE TRIGGER extra_work_rates_guard_reviewed
    BEFORE UPDATE OR DELETE
    ON extra_work_rates
    FOR EACH ROW
EXECUTE FUNCTION guard_reviewed_rate();
