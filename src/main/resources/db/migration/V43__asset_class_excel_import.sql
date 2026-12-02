-- =============================================================================
-- V43 — Excel import of asset classes, by name alone
--
-- WHAT. A catalogue of equipment kinds is loaded before the assets that name them.
-- The sheet has one column, `name`, and each row creates a top-level class. Parent
-- classes stay a decision made on the class form, where the one-level rule is visible.
--
-- WHO. Both authorities are derived from POST:/asset-classes, so a role that may
-- already create a class — including one duplicated from ADMIN or HIGH_USER — may
-- import names and download the template. A hard-coded role list would leave the copy
-- able to type a class and unable to load the sheet.
-- =============================================================================

INSERT INTO permissions (code, name, category, http_method, endpoint_path) VALUES
('POST:/asset-classes/import', 'ورود کلاس دارایی از اکسل', 'master-data', 'POST', '/asset-classes/import'),
('GET:/asset-classes/import-template', 'دانلود قالب ورود کلاس دارایی', 'master-data', 'GET', '/asset-classes/import-template');

INSERT INTO role_permissions (role_id, permission_id)
SELECT rp.role_id, p.id
FROM role_permissions rp
JOIN permissions seed ON seed.id = rp.permission_id AND seed.code = 'POST:/asset-classes'
CROSS JOIN permissions p
WHERE p.code IN ('POST:/asset-classes/import', 'GET:/asset-classes/import-template')
ON CONFLICT (role_id, permission_id) DO NOTHING;
