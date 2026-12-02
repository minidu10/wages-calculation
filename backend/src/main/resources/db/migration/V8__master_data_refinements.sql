-- =====================================================================================
-- V8: Master-data refinements driven by the real rate workbook + extra Maker-Checker guards.
--   * Transport KM bands differ per BGT code (0-99, 0-60, 1-150, 151-300, >300 ...):
--     replace the fixed km_tier enum with km_min / km_max (INT km, max NULL = open-ended).
--   * Rates can have named variants (e.g. BGA09 Main Office / Quality Office, BGA10 single /
--     double blower) and extra work can be paid per hour (BGA17-19).
--   * row_version supports optimistic locking: an approver approves the exact version seen.
--   * A rate can never be approved with an effective_from inside an already LOCKED period.
--   * Employees get an HMAC blind index of the NIC for duplicate detection without decrypting.
-- =====================================================================================

-- ---------------------------------------------------------------- transport_rates
DROP INDEX transport_rates_one_approved_uq;
ALTER TABLE transport_rates DROP COLUMN km_tier;
ALTER TABLE transport_rates
    ADD COLUMN km_min      INT CHECK (km_min >= 0),
    ADD COLUMN km_max      INT CHECK (km_max >= 0),
    ADD COLUMN variant     TEXT CHECK (length(variant) BETWEEN 1 AND 100),
    ADD COLUMN row_version INT NOT NULL DEFAULT 0,
    ADD CONSTRAINT transport_rates_km_band_ck CHECK (km_min IS NULL OR km_max IS NULL OR km_max >= km_min);

ALTER TABLE transport_rates DROP CONSTRAINT transport_rates_unit_check;
ALTER TABLE transport_rates
    ADD CONSTRAINT transport_rates_unit_check CHECK (unit IN (
        'KG', 'LITER', 'TRIP', 'DUTY_8H', 'HOUR', 'TRACTOR_LOAD', 'PALLET', 'HUSK', 'BAG', 'PIECE',
        'BATA_MORNING', 'BATA_LUNCH', 'BATA_DINNER', 'BATA_AFTER_9PM', 'DAY', 'MONTH'));

CREATE UNIQUE INDEX transport_rates_one_approved_uq
    ON transport_rates (rate_code, COALESCE(variant, ''), COALESCE(place_id, 0), COALESCE(route_code, ''),
                        COALESCE(km_min, -1), COALESCE(km_max, -1), COALESCE(material, ''),
                        COALESCE(vehicle_class, ''), COALESCE(crew_role, ''), unit, COALESCE(epf_no, ''),
                        effective_from)
    WHERE approval_status = 'APPROVED';

-- ---------------------------------------------------------------- extra_work_rates
DROP INDEX extra_work_rates_one_approved_uq;
ALTER TABLE extra_work_rates
    ADD COLUMN variant     TEXT CHECK (length(variant) BETWEEN 1 AND 100),
    ADD COLUMN row_version INT NOT NULL DEFAULT 0;

ALTER TABLE extra_work_rates DROP CONSTRAINT extra_work_rates_pay_type_check;
ALTER TABLE extra_work_rates
    ADD CONSTRAINT extra_work_rates_pay_type_check CHECK (pay_type IN ('TEAM_POOL', 'PIECE_RATE', 'HOURLY'));

ALTER TABLE extra_work_rates DROP CONSTRAINT extra_work_rates_shape_ck;
ALTER TABLE extra_work_rates
    ADD CONSTRAINT extra_work_rates_shape_ck CHECK (
        (pay_type = 'TEAM_POOL' AND pool_cents IS NOT NULL AND piece_unit IS NULL
            AND rate_cents_num IS NULL AND rate_cents_den IS NULL)
            OR (pay_type = 'PIECE_RATE' AND pool_cents IS NULL AND piece_unit IS NOT NULL
            AND rate_cents_num IS NOT NULL AND rate_cents_den IS NOT NULL)
            -- HOURLY: rate is cents per hour; engines pay (rate * seconds) / 3600, rounded last
            OR (pay_type = 'HOURLY' AND pool_cents IS NULL AND piece_unit IS NULL
            AND rate_cents_num IS NOT NULL AND rate_cents_den IS NOT NULL));

CREATE UNIQUE INDEX extra_work_rates_one_approved_uq
    ON extra_work_rates (task_code, COALESCE(variant, ''), COALESCE(place_id, 0), effective_from)
    WHERE approval_status = 'APPROVED';

-- ---------------------------------------------------------------- job_rates
ALTER TABLE job_rates
    ADD COLUMN row_version INT NOT NULL DEFAULT 0;

-- ---------------------------------------------------------------- approval guard
-- No rate may become effective inside a period that is already LOCKED (history is frozen).
CREATE FUNCTION guard_rate_effective_after_locks() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    v_locked_until DATE;
BEGIN
    IF NEW.approval_status = 'APPROVED' AND OLD.approval_status IS DISTINCT FROM 'APPROVED' THEN
        SELECT max(end_date) INTO v_locked_until FROM payroll_periods WHERE status = 'LOCKED';
        IF v_locked_until IS NOT NULL AND NEW.effective_from <= v_locked_until THEN
            RAISE EXCEPTION '% %: effective_from % falls inside a LOCKED payroll period (locked until %)',
                TG_TABLE_NAME, NEW.id, NEW.effective_from, v_locked_until
                USING ERRCODE = 'integrity_constraint_violation';
        END IF;
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER job_rates_effective_after_locks
    BEFORE UPDATE ON job_rates
    FOR EACH ROW EXECUTE FUNCTION guard_rate_effective_after_locks();
CREATE TRIGGER transport_rates_effective_after_locks
    BEFORE UPDATE ON transport_rates
    FOR EACH ROW EXECUTE FUNCTION guard_rate_effective_after_locks();
CREATE TRIGGER extra_work_rates_effective_after_locks
    BEFORE UPDATE ON extra_work_rates
    FOR EACH ROW EXECUTE FUNCTION guard_rate_effective_after_locks();

-- ---------------------------------------------------------------- employees
ALTER TABLE employees
    ADD COLUMN nic_blind_index BYTEA UNIQUE CHECK (octet_length(nic_blind_index) = 32),
    ADD COLUMN designation     TEXT CHECK (length(designation) BETWEEN 1 AND 100);

-- Keep the HMAC out of the audit trail as well.
DROP TRIGGER employees_audit ON employees;
CREATE TRIGGER employees_audit AFTER INSERT OR UPDATE OR DELETE ON employees
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('epf_no', 'nic_encrypted', 'bank_account_encrypted', 'nic_blind_index');
