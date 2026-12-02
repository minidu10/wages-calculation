-- =====================================================================================
-- V7: Automatic row-change auditing into the hash-chained audit_logs.
-- Nobody — including WAGES_MAKER — can alter attendance, job codes, rates or locks without
-- a tamper-evident trail. Actor = app.current_user (set per connection by the backend).
-- High-volume tables (normalised punches, ledger) are audited on UPDATE/DELETE only; their
-- inserts are traced through batch / calc-run audit events written by the application.
-- =====================================================================================

-- Master data
CREATE TRIGGER places_audit AFTER INSERT OR UPDATE OR DELETE ON places
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
CREATE TRIGGER shift_rules_audit AFTER INSERT OR UPDATE OR DELETE ON shift_rules
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
CREATE TRIGGER holidays_audit AFTER INSERT OR UPDATE OR DELETE ON holidays
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('holiday_date');
CREATE TRIGGER employees_audit AFTER INSERT OR UPDATE OR DELETE ON employees
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('epf_no', 'nic_encrypted', 'bank_account_encrypted');
CREATE TRIGGER vehicles_audit AFTER INSERT OR UPDATE OR DELETE ON vehicles
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('reg_no');

-- Versioned rates
CREATE TRIGGER job_rates_audit AFTER INSERT OR UPDATE OR DELETE ON job_rates
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
CREATE TRIGGER transport_rates_audit AFTER INSERT OR UPDATE OR DELETE ON transport_rates
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
CREATE TRIGGER extra_work_rates_audit AFTER INSERT OR UPDATE OR DELETE ON extra_work_rates
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');

-- Field & attendance inputs
CREATE TRIGGER fingerprint_batches_audit AFTER INSERT OR UPDATE OR DELETE ON fingerprint_batches
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
CREATE TRIGGER normalized_punches_audit AFTER UPDATE OR DELETE ON normalized_punches
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
CREATE TRIGGER daily_section_timers_audit AFTER INSERT OR UPDATE OR DELETE ON daily_section_timers
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
CREATE TRIGGER job_allocations_audit AFTER INSERT OR UPDATE OR DELETE ON job_allocations
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
CREATE TRIGGER allocation_slices_audit AFTER INSERT OR UPDATE OR DELETE ON allocation_slices
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
CREATE TRIGGER transport_trips_audit AFTER INSERT OR UPDATE OR DELETE ON transport_trips
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
CREATE TRIGGER trip_crew_members_audit AFTER INSERT OR UPDATE OR DELETE ON trip_crew_members
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
CREATE TRIGGER extra_work_logs_audit AFTER INSERT OR UPDATE OR DELETE ON extra_work_logs
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
CREATE TRIGGER extra_work_participants_audit AFTER INSERT OR UPDATE OR DELETE ON extra_work_participants
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');

-- Control & ledger
CREATE TRIGGER review_exceptions_audit AFTER INSERT OR UPDATE OR DELETE ON review_exceptions
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
CREATE TRIGGER payroll_periods_audit AFTER INSERT OR UPDATE OR DELETE ON payroll_periods
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
CREATE TRIGGER daily_earnings_ledger_audit AFTER UPDATE OR DELETE ON daily_earnings_ledger
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
CREATE TRIGGER wage_adjustments_audit AFTER INSERT OR UPDATE OR DELETE ON wage_adjustments
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
CREATE TRIGGER employee_deductions_audit AFTER INSERT OR UPDATE OR DELETE ON employee_deductions
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('id');
