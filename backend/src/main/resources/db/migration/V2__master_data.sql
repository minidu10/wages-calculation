-- =====================================================================================
-- V2: Master data — places, shift rules, holidays, employees (carder), vehicles.
-- Clock times are INT seconds from local midnight of the work date. A shift that crosses
-- midnight is stored normalised (end_sec = clock_sec + 86400), so end_sec may exceed 86399.
-- =====================================================================================

CREATE TABLE places
(
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code       TEXT        NOT NULL UNIQUE CHECK (code ~ '^[A-Z0-9_]{2,20}$'),
    name       TEXT        NOT NULL CHECK (length(name) BETWEEN 1 AND 200),
    cost_mode  TEXT        NOT NULL CHECK (cost_mode IN ('ADDITIVE', 'COST_INCLUSIVE')),
    active     BOOLEAN     NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TRIGGER places_updated_at
    BEFORE UPDATE
    ON places
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

CREATE TABLE shift_rules
(
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    place_id            BIGINT      NOT NULL REFERENCES places (id),
    shift_code          TEXT        NOT NULL CHECK (shift_code ~ '^[A-Z0-9_]{1,30}$'),
    start_sec           INT         NOT NULL CHECK (start_sec BETWEEN 0 AND 86399),
    end_sec             INT         NOT NULL,
    unpaid_break_sec    INT         NOT NULL DEFAULT 0 CHECK (unpaid_break_sec >= 0),
    auto_cut_buffer_sec INT         NOT NULL DEFAULT 1800 CHECK (auto_cut_buffer_sec BETWEEN 0 AND 14400),
    effective_from      DATE        NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT shift_rules_window_ck CHECK (end_sec > start_sec AND end_sec <= start_sec + 86400),
    CONSTRAINT shift_rules_break_ck CHECK (unpaid_break_sec < end_sec - start_sec),
    CONSTRAINT shift_rules_version_uq UNIQUE (place_id, shift_code, effective_from)
);
CREATE TRIGGER shift_rules_updated_at
    BEFORE UPDATE
    ON shift_rules
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

-- OT multiplier as an integer fraction (e.g. 2/1 for Poya/Sunday, 3/2 normal OT).
CREATE TABLE holidays
(
    holiday_date      DATE PRIMARY KEY,
    name              TEXT        NOT NULL CHECK (length(name) BETWEEN 1 AND 200),
    holiday_type      TEXT        NOT NULL CHECK (holiday_type IN ('POYA', 'PUBLIC', 'MERCANTILE', 'COMPANY')),
    ot_multiplier_num INT         NOT NULL DEFAULT 2 CHECK (ot_multiplier_num > 0),
    ot_multiplier_den INT         NOT NULL DEFAULT 1 CHECK (ot_multiplier_den > 0),
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Employee master ("carder"). NIC and bank account are AES-256-GCM ciphertext produced by the
-- application (never plaintext in the database).
CREATE TABLE employees
(
    epf_no                 TEXT PRIMARY KEY CHECK (epf_no ~ '^[A-Za-z0-9/-]{1,20}$'),
    full_name              TEXT        NOT NULL CHECK (length(full_name) BETWEEN 1 AND 200),
    home_place_id          BIGINT      NOT NULL REFERENCES places (id),
    pay_cycle              TEXT        NOT NULL CHECK (pay_cycle IN ('DAILY', 'WEEKLY', 'MONTHLY')),
    nic_encrypted          BYTEA,
    bank_account_encrypted BYTEA,
    bank_code              TEXT CHECK (bank_code ~ '^[0-9]{4}$'),
    bank_branch_code       TEXT CHECK (bank_branch_code ~ '^[0-9]{3}$'),
    active                 BOOLEAN     NOT NULL DEFAULT TRUE,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX employees_home_place_idx ON employees (home_place_id);
CREATE TRIGGER employees_updated_at
    BEFORE UPDATE
    ON employees
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

CREATE TABLE vehicles
(
    reg_no        TEXT PRIMARY KEY CHECK (reg_no ~ '^[A-Z0-9 -]{2,20}$'),
    vehicle_class TEXT        NOT NULL CHECK (vehicle_class IN ('LQ', 'LP', 'LN_LJ')),
    model_code    TEXT CHECK (model_code ~ '^[A-Z0-9]{1,10}$'), -- e.g. 2020, 3030, 6060, 4040
    dry_kg_cap    INT CHECK (dry_kg_cap > 0),
    wet_liter_cap INT CHECK (wet_liter_cap > 0),
    active        BOOLEAN     NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TRIGGER vehicles_updated_at
    BEFORE UPDATE
    ON vehicles
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();
