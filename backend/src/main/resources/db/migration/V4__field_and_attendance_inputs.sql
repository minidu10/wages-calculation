-- =====================================================================================
-- V4: Field & attendance inputs.
--   * Every mobile-synced row carries idempotency_key UUID UNIQUE so 4G retries never
--     double-save or double-pay.
--   * Raw attendance (fingerprint batches + normalised punches) cannot be deleted by the app
--     role; amended files supersede earlier batches instead.
--   * Seconds are INT from local midnight of work_date; night-shift values are normalised by
--     +86400, hence upper bounds of 172800.
-- =====================================================================================

-- ---------------------------------------------------------------- fingerprint ingestion
CREATE TABLE fingerprint_batches
(
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    place_id            BIGINT      NOT NULL REFERENCES places (id),
    work_date           DATE        NOT NULL,
    s3_key              TEXT        NOT NULL UNIQUE CHECK (length(s3_key) BETWEEN 1 AND 1024),
    sha256_hash         TEXT        NOT NULL UNIQUE CHECK (sha256_hash ~ '^[0-9a-f]{64}$'),
    original_filename   TEXT        NOT NULL CHECK (length(original_filename) BETWEEN 1 AND 255),
    parser_format       TEXT        NOT NULL CHECK (parser_format ~ '^[A-Z0-9_]{2,40}$'),
    status              TEXT        NOT NULL DEFAULT 'UPLOADED'
        CHECK (status IN ('UPLOADED', 'PARSED', 'FAILED', 'SUPERSEDED')),
    supersedes_batch_id BIGINT REFERENCES fingerprint_batches (id),
    row_count           INT CHECK (row_count >= 0),
    error_message       TEXT,
    uploaded_by         TEXT        NOT NULL,
    uploaded_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX fingerprint_batches_place_date_idx ON fingerprint_batches (place_id, work_date);
REVOKE DELETE ON fingerprint_batches FROM ${app_role};

CREATE TABLE normalized_punches
(
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    batch_id      BIGINT      NOT NULL REFERENCES fingerprint_batches (id),
    epf_no        TEXT        NOT NULL REFERENCES employees (epf_no),
    work_date     DATE        NOT NULL,
    place_id      BIGINT      NOT NULL REFERENCES places (id),
    clock_in_sec  INT CHECK (clock_in_sec BETWEEN 0 AND 86399),
    clock_out_sec INT CHECK (clock_out_sec BETWEEN 0 AND 172800),
    source_row_no INT CHECK (source_row_no > 0),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT normalized_punches_order_ck CHECK (
        clock_in_sec IS NULL OR clock_out_sec IS NULL OR clock_out_sec > clock_in_sec),
    CONSTRAINT normalized_punches_one_per_batch_uq UNIQUE (batch_id, epf_no, work_date)
);
CREATE INDEX normalized_punches_emp_date_idx ON normalized_punches (epf_no, work_date);
CREATE INDEX normalized_punches_place_date_idx ON normalized_punches (place_id, work_date);
REVOKE DELETE ON normalized_punches FROM ${app_role};

-- ---------------------------------------------------------------- daily section stop times
CREATE TABLE daily_section_timers
(
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    idempotency_key     UUID        NOT NULL UNIQUE,
    work_date           DATE        NOT NULL,
    place_id            BIGINT      NOT NULL REFERENCES places (id),
    section_timer_group TEXT        NOT NULL CHECK (section_timer_group ~ '^[A-Z_]{2,30}$'),
    start_sec           INT         NOT NULL CHECK (start_sec BETWEEN 0 AND 86399),
    stop_sec            INT         NOT NULL CHECK (stop_sec BETWEEN 0 AND 172800),
    entered_by          TEXT        NOT NULL,
    entered_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT daily_section_timers_window_ck CHECK (stop_sec > start_sec),
    CONSTRAINT daily_section_timers_uq UNIQUE (work_date, place_id, section_timer_group)
);
CREATE TRIGGER daily_section_timers_updated_at
    BEFORE UPDATE
    ON daily_section_timers
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------- job allocation & slices
CREATE TABLE job_allocations
(
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    idempotency_key UUID        NOT NULL UNIQUE,
    work_date       DATE        NOT NULL,
    place_id        BIGINT      NOT NULL REFERENCES places (id),
    epf_no          TEXT        NOT NULL REFERENCES employees (epf_no),
    allocated_by    TEXT        NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT job_allocations_uq UNIQUE (work_date, place_id, epf_no),
    CONSTRAINT job_allocations_id_place_uq UNIQUE (id, place_id)
);
CREATE INDEX job_allocations_emp_date_idx ON job_allocations (epf_no, work_date);
CREATE TRIGGER job_allocations_updated_at
    BEFORE UPDATE
    ON job_allocations
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

-- One worker-day may contain several time slices (mid-day job-code transfers with exact
-- handover seconds). Cross-place transfer handshake: Place A marks TRANSFER_OUT with
-- transfer_to_place_id = B; Place B accepts (ACCEPTED) and opens its own allocation.
CREATE TABLE allocation_slices
(
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    idempotency_key      UUID        NOT NULL UNIQUE,
    allocation_id        BIGINT      NOT NULL,
    place_id             BIGINT      NOT NULL REFERENCES places (id), -- denormalised for RLS
    job_code             TEXT        NOT NULL CHECK (job_code ~ '^[A-Z0-9_-]{2,30}$'),
    start_sec            INT         NOT NULL CHECK (start_sec BETWEEN 0 AND 172800),
    end_sec              INT CHECK (end_sec BETWEEN 0 AND 172800), -- NULL = still open
    transfer_status      TEXT        NOT NULL DEFAULT 'NONE'
        CHECK (transfer_status IN ('NONE', 'TRANSFER_OUT', 'ACCEPTED', 'REJECTED')),
    transfer_to_place_id BIGINT REFERENCES places (id),
    created_by           TEXT        NOT NULL,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- composite FK: a slice's place_id must equal its allocation's place_id (RLS integrity)
    CONSTRAINT allocation_slices_allocation_fk FOREIGN KEY (allocation_id, place_id)
        REFERENCES job_allocations (id, place_id),
    CONSTRAINT allocation_slices_window_ck CHECK (end_sec IS NULL OR end_sec > start_sec),
    CONSTRAINT allocation_slices_transfer_ck CHECK (
        (transfer_status = 'NONE' AND transfer_to_place_id IS NULL)
            OR (transfer_status <> 'NONE' AND transfer_to_place_id IS NOT NULL
            AND transfer_to_place_id <> place_id))
);
CREATE INDEX allocation_slices_allocation_idx ON allocation_slices (allocation_id, start_sec);
CREATE INDEX allocation_slices_transfer_idx ON allocation_slices (transfer_to_place_id)
    WHERE transfer_status = 'TRANSFER_OUT';
CREATE TRIGGER allocation_slices_updated_at
    BEFORE UPDATE
    ON allocation_slices
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------- transport trips (BGT)
CREATE TABLE transport_trips
(
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    idempotency_key   UUID        NOT NULL UNIQUE,
    trip_date         DATE        NOT NULL,
    place_id          BIGINT      NOT NULL REFERENCES places (id),
    vehicle_reg_no    TEXT        NOT NULL REFERENCES vehicles (reg_no),
    transport_rate_id BIGINT REFERENCES transport_rates (id),
    route_code        TEXT CHECK (route_code ~ '^[A-Z0-9_-]{1,30}$'),
    material          TEXT CHECK (material IN ('DRY', 'WET')),
    slip_no           TEXT        NOT NULL CHECK (length(slip_no) BETWEEN 1 AND 50), -- weighbridge / gate pass
    start_odometer_km INT         NOT NULL CHECK (start_odometer_km >= 0),
    end_odometer_km   INT         NOT NULL,
    qty_kg            INT CHECK (qty_kg > 0),
    qty_liters        INT CHECK (qty_liters > 0),
    unit_count        INT CHECK (unit_count > 0), -- loads / pallets / husks / bags
    start_sec         INT CHECK (start_sec BETWEEN 0 AND 86399),
    end_sec           INT CHECK (end_sec BETWEEN 0 AND 172800),
    waiting_sec       INT         NOT NULL DEFAULT 0 CHECK (waiting_sec >= 0),
    bata_morning      BOOLEAN     NOT NULL DEFAULT FALSE,
    bata_lunch        BOOLEAN     NOT NULL DEFAULT FALSE,
    bata_dinner       BOOLEAN     NOT NULL DEFAULT FALSE,
    bata_after_9pm    BOOLEAN     NOT NULL DEFAULT FALSE,
    recorded_by       TEXT        NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT transport_trips_odometer_ck CHECK (end_odometer_km >= start_odometer_km),
    CONSTRAINT transport_trips_window_ck CHECK (start_sec IS NULL OR end_sec IS NULL OR end_sec > start_sec),
    CONSTRAINT transport_trips_slip_uq UNIQUE (vehicle_reg_no, trip_date, slip_no)
);
CREATE INDEX transport_trips_date_idx ON transport_trips (trip_date, place_id);
CREATE TRIGGER transport_trips_updated_at
    BEFORE UPDATE
    ON transport_trips
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

CREATE TABLE trip_crew_members
(
    id        BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    trip_id   BIGINT NOT NULL REFERENCES transport_trips (id),
    epf_no    TEXT   NOT NULL REFERENCES employees (epf_no),
    crew_role TEXT   NOT NULL CHECK (crew_role IN ('DRIVER', 'HELPER_1', 'HELPER_2')),
    CONSTRAINT trip_crew_role_uq UNIQUE (trip_id, crew_role),
    CONSTRAINT trip_crew_member_uq UNIQUE (trip_id, epf_no)
);
CREATE INDEX trip_crew_members_emp_idx ON trip_crew_members (epf_no);

-- ---------------------------------------------------------------- extra work (BGA)
CREATE TABLE extra_work_logs
(
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    idempotency_key    UUID        NOT NULL UNIQUE,
    work_date          DATE        NOT NULL,
    place_id           BIGINT      NOT NULL REFERENCES places (id),
    extra_work_rate_id BIGINT REFERENCES extra_work_rates (id),
    task_code          TEXT        NOT NULL CHECK (task_code ~ '^BGA[0-9]{2,3}$'),
    quantity           BIGINT CHECK (quantity > 0), -- total pieces for PIECE_RATE tasks
    start_sec          INT CHECK (start_sec BETWEEN 0 AND 172800),
    end_sec            INT CHECK (end_sec BETWEEN 0 AND 172800),
    logged_by          TEXT        NOT NULL,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT extra_work_logs_window_ck CHECK (start_sec IS NULL OR end_sec IS NULL OR end_sec > start_sec),
    CONSTRAINT extra_work_logs_id_place_uq UNIQUE (id, place_id)
);
CREATE INDEX extra_work_logs_place_date_idx ON extra_work_logs (place_id, work_date);
CREATE TRIGGER extra_work_logs_updated_at
    BEFORE UPDATE
    ON extra_work_logs
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

CREATE TABLE extra_work_participants
(
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    extra_work_log_id BIGINT NOT NULL,
    place_id          BIGINT NOT NULL REFERENCES places (id), -- denormalised for RLS
    epf_no            TEXT   NOT NULL REFERENCES employees (epf_no),
    pieces            BIGINT CHECK (pieces > 0), -- individual count for PIECE_RATE tasks
    CONSTRAINT extra_work_participants_log_fk FOREIGN KEY (extra_work_log_id, place_id)
        REFERENCES extra_work_logs (id, place_id),
    CONSTRAINT extra_work_participants_uq UNIQUE (extra_work_log_id, epf_no)
);
CREATE INDEX extra_work_participants_emp_idx ON extra_work_participants (epf_no);
