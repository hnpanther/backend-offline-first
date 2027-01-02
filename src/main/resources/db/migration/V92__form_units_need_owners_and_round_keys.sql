-- =============================================================================
-- V92 — forms that name a unit, owners of a maintenance need, a key per round (2027-01-02)
-- =============================================================================

-- 1. Counters nobody had used yet (issue R-85). The jump after a restored backup skipped a counter whose
-- last_value is NULL, so a backup taken before the first round gave out 1, 2, 3 again. One that cannot be
-- moved far enough now stops the start instead of being left out in silence.
CREATE OR REPLACE FUNCTION skip_ids_after_restore() RETURNS boolean
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    life text := public.database_life();
    seen text;
    jump bigint := 100000 + greatest(0, extract(epoch FROM clock_timestamp())::bigint - 1798761600);
    counter record;
BEGIN
    PERFORM pg_advisory_xact_lock(hashtext('skip_ids_after_restore'));
    SELECT value INTO seen FROM public.app_settings WHERE setting_key = 'sync.database_life';
    IF seen = life THEN
        RETURN false;
    END IF;
    INSERT INTO public.app_settings (setting_key, value, updated_at)
    VALUES ('sync.database_life', life, (extract(epoch FROM clock_timestamp()) * 1000)::bigint)
    ON CONFLICT (setting_key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at;
    IF seen IS NULL THEN
        RETURN false;
    END IF;
    FOR counter IN SELECT format('%I.%I', schemaname, sequencename)::regclass AS seq,
                          coalesce(last_value, start_value) AS reached, max_value
                     FROM pg_sequences WHERE schemaname = 'public' LOOP
        IF counter.max_value - counter.reached <= jump THEN
            RAISE EXCEPTION 'The counter % has no room to skip the ids lost with the restored backup', counter.seq;
        END IF;
        PERFORM setval(counter.seq, counter.reached + jump);
    END LOOP;
    RETURN true;
END;
$$;

-- 2. Each round's own key. An id can be given twice when a backup is put back (issue S-61); this one
--    cannot, so a tablet's work for the earlier round is never stored on the later one.
ALTER TABLE log_sheets ADD COLUMN round_key UUID NOT NULL DEFAULT gen_random_uuid();
COMMENT ON COLUMN log_sheets.round_key IS 'This round and no other; sent to the tablet and back with its work (V92).';

-- 3. Putting the active asset of a position in a retired one's row of a hand-picked list (issue R-88).
INSERT INTO permissions (code, name, category, http_method, endpoint_path) VALUES
('POST:/log-sheet-templates/{id}/assets/{assetId}/replace', 'قالب لاگ‌شیت — جایگزینی تجهیز غیرفعال در فهرست دستی', 'master-data', 'POST', '/log-sheet-templates/{id}/assets/{assetId}/replace')
ON CONFLICT (code) DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT DISTINCT held.role_id, p.id
  FROM permissions p
  JOIN role_permissions held ON held.permission_id = (SELECT id FROM permissions WHERE code = 'POST:/log-sheet-templates/{id}')
 WHERE p.code = 'POST:/log-sheet-templates/{id}/assets/{assetId}/replace'
ON CONFLICT (role_id, permission_id) DO NOTHING;

-- 4. The equipment's present state and history under a form's equipment field: whoever may fill the form.
INSERT INTO permissions (code, name, category, http_method, endpoint_path) VALUES
('GET:/api/forms/{id}/fields/{key}/assets/{assetId}/card', 'API — وضعیت تجهیز انتخاب‌شده در فرم', 'api', 'GET', '/api/forms/{id}/fields/{key}/assets/{assetId}/card'),
('GET:/api/forms/{id}/fields/{key}/assets/{assetId}/history', 'API — سوابق بیشتر تجهیز انتخاب‌شده در فرم', 'api', 'GET', '/api/forms/{id}/fields/{key}/assets/{assetId}/history'),
('GET:/forms/{id}/asset-card', 'فرم‌ها — وضعیت و سوابق تجهیز هنگام پر کردن فرم', 'log-sheet', 'GET', '/forms/{id}/asset-card')
ON CONFLICT (code) DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT DISTINCT held.role_id, p.id
  FROM (VALUES ('GET:/api/forms/{id}/fields/{key}/assets/{assetId}/card', 'GET:/api/forms/{id}'),
               ('GET:/api/forms/{id}/fields/{key}/assets/{assetId}/history', 'GET:/api/forms/{id}'),
               ('GET:/forms/{id}/asset-card', 'POST:/form-submissions/draft')) AS wanted(code, like_code)
  JOIN permissions p ON p.code = wanted.code
  JOIN permissions source ON source.code = wanted.like_code
  JOIN role_permissions held ON held.permission_id = source.id
ON CONFLICT (role_id, permission_id) DO NOTHING;

-- 5. A form field that names an operational unit, and the unit that follows a filing up. The unit its filer
--    chose may see the filing when the form says so; nobody can change a filing through it.
ALTER TABLE form_definitions ADD COLUMN follow_up_unit_field VARCHAR(255);
COMMENT ON COLUMN form_definitions.follow_up_unit_field IS 'Key of the unit field whose unit may see the filing as well; null when none does (V92).';
ALTER TABLE form_submissions ADD COLUMN follow_up_unit_id BIGINT REFERENCES operational_units (id) ON DELETE RESTRICT;
COMMENT ON COLUMN form_submissions.follow_up_unit_id IS 'The unit chosen to follow the filing up, set at final submit and cleared by a reopen (V92).';
CREATE INDEX idx_form_submissions_follow_up ON form_submissions (follow_up_unit_id, updated_at DESC, id DESC)
    WHERE follow_up_unit_id IS NOT NULL;
CREATE INDEX idx_form_submissions_form_follow_up ON form_submissions (form_definition_id, follow_up_unit_id)
    WHERE follow_up_unit_id IS NOT NULL;

-- 6. Whose work a maintenance need is. A need raised by one unit's form may belong to the units of the
--    equipment; its own unit then sees it and moves nothing. Every need from before keeps its one unit.
CREATE TABLE maintenance_need_units (
    need_id BIGINT     NOT NULL REFERENCES asset_maintenance_needs (id) ON DELETE CASCADE,
    unit_id BIGINT     NOT NULL REFERENCES operational_units (id) ON DELETE RESTRICT,
    role    VARCHAR(8) NOT NULL,
    PRIMARY KEY (need_id, unit_id),
    CONSTRAINT ck_maintenance_need_units_role CHECK (role IN ('OWNER', 'REPORTER'))
);
CREATE INDEX idx_maintenance_need_units_unit ON maintenance_need_units (unit_id, need_id);
COMMENT ON TABLE maintenance_need_units IS 'Who reaches a need: an OWNER moves it, a REPORTER only sees it (V92).';
COMMENT ON COLUMN asset_maintenance_needs.operational_unit_id IS 'The first owner in maintenance_need_units; access is judged there (V92).';
INSERT INTO maintenance_need_units (need_id, unit_id, role)
SELECT id, operational_unit_id, 'OWNER' FROM asset_maintenance_needs WHERE operational_unit_id IS NOT NULL;
ALTER TABLE asset_maintenance_needs ADD COLUMN close_note_shared BOOLEAN NOT NULL DEFAULT FALSE;
COMMENT ON COLUMN asset_maintenance_needs.close_note_shared IS 'The closer was told that the reporter reads the note; false for a note from before (V92).';

INSERT INTO permissions (code, name, category, http_method, endpoint_path) VALUES
('GET:/maintenance-needs/{id}/photos/{fileId}', 'نیازهای نگهداری — تصویر فرمی که نیاز از آن ثبت شده', 'operational', 'GET', '/maintenance-needs/{id}/photos/{fileId}')
ON CONFLICT (code) DO NOTHING;
INSERT INTO role_permissions (role_id, permission_id)
SELECT DISTINCT held.role_id, p.id
  FROM permissions p
  JOIN role_permissions held ON held.permission_id = (SELECT id FROM permissions WHERE code = 'GET:/maintenance-needs')
 WHERE p.code = 'GET:/maintenance-needs/{id}/photos/{fileId}'
ON CONFLICT (role_id, permission_id) DO NOTHING;

-- 7. Filings accepted with a code or tag nobody recognised. Found once here in the answers; afterwards the
--    server says it when a filing is submitted, reopened or its equipment named.
ALTER TABLE form_submissions ADD COLUMN awaiting_asset BOOLEAN NOT NULL DEFAULT FALSE;
COMMENT ON COLUMN form_submissions.awaiting_asset IS 'An equipment answer of this final filing still waits to be identified (V92).';
UPDATE form_submissions SET awaiting_asset = TRUE
 WHERE status <> 'DRAFT' AND jsonb_path_exists(form_data, '$.**.resolution ? (@ == "AWAITING_IDENTIFICATION")');
CREATE INDEX idx_form_submissions_awaiting_asset ON form_submissions (submitted_at DESC, id DESC) WHERE awaiting_asset;

ALTER TABLE form_submission_action_log DROP CONSTRAINT ck_form_submission_action_log_action;
ALTER TABLE form_submission_action_log ADD CONSTRAINT ck_form_submission_action_log_action
    CHECK (action IN ('APPROVE', 'UNAPPROVE', 'VOID', 'UNVOID', 'REOPEN', 'SUBMIT', 'EXTERNAL_REQUEST', 'IDENTIFY_ASSET'));

INSERT INTO permissions (code, name, category, http_method, endpoint_path) VALUES
('GET:/form-submissions/awaiting-assets', 'فرم‌های ثبت‌شده — فهرست منتظر شناسایی تجهیز', 'operational', 'GET', '/form-submissions/awaiting-assets'),
('POST:/form-submissions/{id}/identify-asset', 'فرم ثبت‌شده — مشخص کردن تجهیز ناشناخته', 'operational', 'POST', '/form-submissions/{id}/identify-asset')
ON CONFLICT (code) DO NOTHING;
INSERT INTO role_permissions (role_id, permission_id)
SELECT DISTINCT held.role_id, p.id
  FROM permissions p
  JOIN role_permissions held ON held.permission_id = (SELECT id FROM permissions WHERE code = 'POST:/form-submissions/{id}/approve')
 WHERE p.code IN ('GET:/form-submissions/awaiting-assets', 'POST:/form-submissions/{id}/identify-asset')
ON CONFLICT (role_id, permission_id) DO NOTHING;
