-- =====================================================================================
-- V6: Row-Level Security, scoped by current_setting('app.current_place_id').
--   Head Office (app.place_scope = 'ALL')  -> all places.
--   PLACE_MANAGER (app.place_scope='PLACE') -> only app.current_place_id.
--   No context                              -> no rows (fail closed).
-- The table owner (Flyway) is exempt; the runtime role is not (NOBYPASSRLS, not owner).
-- Child tables carrying a denormalised place_id are protected too, and composite FKs (V4)
-- guarantee the child place_id equals the parent's.
-- =====================================================================================

-- job_allocations ---------------------------------------------------------------------
ALTER TABLE job_allocations ENABLE ROW LEVEL SECURITY;
CREATE POLICY job_allocations_place_scope ON job_allocations
    USING (rls_place_visible(place_id))
    WITH CHECK (rls_place_visible(place_id));

-- allocation_slices: the receiving place of a cross-place transfer must see and accept it.
ALTER TABLE allocation_slices ENABLE ROW LEVEL SECURITY;
CREATE POLICY allocation_slices_place_scope ON allocation_slices
    USING (rls_place_visible(place_id) OR rls_place_visible(transfer_to_place_id))
    WITH CHECK (rls_place_visible(place_id) OR rls_place_visible(transfer_to_place_id));

-- daily_section_timers ----------------------------------------------------------------
ALTER TABLE daily_section_timers ENABLE ROW LEVEL SECURITY;
CREATE POLICY daily_section_timers_place_scope ON daily_section_timers
    USING (rls_place_visible(place_id))
    WITH CHECK (rls_place_visible(place_id));

-- extra_work_logs / participants ------------------------------------------------------
ALTER TABLE extra_work_logs ENABLE ROW LEVEL SECURITY;
CREATE POLICY extra_work_logs_place_scope ON extra_work_logs
    USING (rls_place_visible(place_id))
    WITH CHECK (rls_place_visible(place_id));

ALTER TABLE extra_work_participants ENABLE ROW LEVEL SECURITY;
CREATE POLICY extra_work_participants_place_scope ON extra_work_participants
    USING (rls_place_visible(place_id))
    WITH CHECK (rls_place_visible(place_id));

-- daily_earnings_ledger: place managers may READ their place; only Head Office may write.
ALTER TABLE daily_earnings_ledger ENABLE ROW LEVEL SECURITY;
CREATE POLICY ledger_read_place_scope ON daily_earnings_ledger
    FOR SELECT
    USING (rls_place_visible(place_id));
CREATE POLICY ledger_insert_head_office ON daily_earnings_ledger
    FOR INSERT
    WITH CHECK (rls_is_head_office());
CREATE POLICY ledger_update_head_office ON daily_earnings_ledger
    FOR UPDATE
    USING (rls_is_head_office())
    WITH CHECK (rls_is_head_office());
CREATE POLICY ledger_delete_head_office ON daily_earnings_ledger
    FOR DELETE
    USING (rls_is_head_office());
