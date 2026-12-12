-- V67 — the 2026-12-13 request, in one version:
--   1. form readings in an asset's history, with the source selectable (index only);
--   2. a maintenance need raised from an alarm (roadmap §66 phase 1).

-- ── 1. Form readings in an asset's history ───────────────────────────────────────────────────
-- The history reads one asset's accepted form readings newest first, across every parameter.
-- idx_form_parameter_readings_asset_key (V40) leads on (asset_id, lower(field_key)), which serves
-- one parameter but makes «every parameter, newest first» a sort of all the asset's rows. This
-- index is the form twin of V47's idx_entries_accepted_history: one bounded scan per asset.
CREATE INDEX idx_form_parameter_readings_asset_history
    ON form_parameter_readings (asset_id, read_at DESC, form_submission_id DESC)
    WHERE active;

-- ── 2. A maintenance need raised from an alarm ───────────────────────────────────────────────
-- A need now has exactly one source: the filing that raised it (V58) or the alarm a person raised
-- it from. The source is a column, not inferred, because the two behave differently: a filing's
-- need follows its filing (a void withdraws it), an alarm's need is never withdrawn by the system.
ALTER TABLE asset_maintenance_needs ALTER COLUMN form_submission_id DROP NOT NULL;
ALTER TABLE asset_maintenance_needs ALTER COLUMN form_definition_id DROP NOT NULL;
ALTER TABLE asset_maintenance_needs
    ADD COLUMN alarm_id BIGINT REFERENCES alarms (id) ON DELETE RESTRICT;
ALTER TABLE asset_maintenance_needs
    ADD CONSTRAINT ck_maintenance_needs_one_source
        CHECK ((form_submission_id IS NOT NULL) <> (alarm_id IS NOT NULL));
ALTER TABLE asset_maintenance_needs
    ADD CONSTRAINT ck_maintenance_needs_filing_has_form
        CHECK ((form_submission_id IS NULL) = (form_definition_id IS NULL));

-- A double press, or two people at once, raise one need per (alarm, type).
CREATE UNIQUE INDEX ux_maintenance_needs_alarm_type
    ON asset_maintenance_needs (alarm_id, need_type_code)
    WHERE alarm_id IS NOT NULL;

COMMENT ON COLUMN asset_maintenance_needs.alarm_id IS
    'V67: the alarm a person raised this need from. Exactly one of form_submission_id and alarm_id is set. '
    'The system never withdraws a need raised from an alarm.';

-- The plant-wide list of need types an alarm's need is chosen from: the code of a reference list
-- (V22). Empty means free text, stored as both the code and the label.
INSERT INTO app_settings (setting_key, value, updated_at) VALUES
('maintenance.need_type_list', '', 0)
ON CONFLICT (setting_key) DO NOTHING;

INSERT INTO permissions (code, name, category, http_method, endpoint_path) VALUES
('POST:/alarms/{id}/maintenance-need', 'ثبت نیاز نگهداری از آلارم', 'operational', 'POST', '/alarms/{id}/maintenance-need')
ON CONFLICT (code) DO NOTHING;

-- Derived: whoever may move needs today (V58 gave them POST:/alarms/{id}/close) may raise one from
-- an alarm, so nothing changes for an existing role, and a site may later separate the two.
INSERT INTO role_permissions (role_id, permission_id)
SELECT rp.role_id, p.id
  FROM role_permissions rp
  JOIN permissions src ON src.id = rp.permission_id AND src.code = 'POST:/alarms/{id}/close'
 CROSS JOIN permissions p
 WHERE p.code = 'POST:/alarms/{id}/maintenance-need'
ON CONFLICT (role_id, permission_id) DO NOTHING;
