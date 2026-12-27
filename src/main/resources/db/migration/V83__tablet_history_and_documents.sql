-- =============================================================================
-- V83 — who sees an asset's history and the reference documents on the tablet (2026-12-27)
--
-- Two switches for the whole site, and two capabilities a role holds. The tablet shows either one
-- only when the switch is on AND the user holds the capability. The panel is not affected.
--
-- Nothing changes on upgrade: both switches start on, and every role that can already read a round
-- or a form on the tablet gets both capabilities, the site's own copied roles included.
-- =============================================================================

INSERT INTO app_settings (setting_key, value, updated_at) VALUES
('tablet.asset_history_enabled', 'true', 0),
('tablet.documents_enabled', 'true', 0)
ON CONFLICT (setting_key) DO NOTHING;

INSERT INTO permissions (code, name, category, http_method, endpoint_path) VALUES
('CAP:TABLET_ASSET_HISTORY', 'مشاهده سابقه تجهیز در تبلت', 'capability', NULL, NULL),
('CAP:TABLET_DOCUMENTS', 'مشاهده مستندات در تبلت', 'capability', NULL, NULL)
ON CONFLICT (code) DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT DISTINCT rp.role_id, target.id
  FROM role_permissions rp
  JOIN permissions src ON src.id = rp.permission_id
  JOIN permissions target ON (src.code, target.code) IN (
       ('GET:/api/log-sheets/{id}/bundle', 'CAP:TABLET_ASSET_HISTORY'),
       ('GET:/api/log-sheets/inbox', 'CAP:TABLET_ASSET_HISTORY'),
       ('GET:/api/log-sheets/{id}/bundle', 'CAP:TABLET_DOCUMENTS'),
       ('GET:/api/log-sheets/inbox', 'CAP:TABLET_DOCUMENTS'),
       ('GET:/api/forms', 'CAP:TABLET_DOCUMENTS'))
ON CONFLICT (role_id, permission_id) DO NOTHING;
