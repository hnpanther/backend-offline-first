-- =============================================================================
-- V88 — each action on an asset's reading has its own permission (2026-12-31, roadmap §83)
--
-- V87 gave «بررسی ثبت‌ها» one permission for the page and every decision on it, so a role had all of them
-- or none. Now the page and each decision are separate endpoints with separate permissions:
--   · opening the page, choosing a kept submission's reading, putting an earlier one back, rejecting:
--     granted to every role that held V87's permission, copies of roles included, so nobody loses anything;
--   · writing a corrected value: ADMIN only. Without it a value is changed by reopening the round.
--     Give it to another role on the roles page.
-- Every decision also needs the first one, because it is made on that page. The unit is still checked by
-- the service. No record is changed: corrections already made stay as they are.
-- =============================================================================

-- The V87 row becomes the page's permission, with its grants.
UPDATE permissions
   SET code = 'GET:/log-sheets/{id}/entries/{entryId}/readings', http_method = 'GET',
       name = 'لاگ شیت — دیدن صفحهٔ «بررسی ثبت‌ها» برای یک تجهیز'
 WHERE code = 'POST:/log-sheets/{id}/entries/{entryId}/readings';

INSERT INTO permissions (code, name, category, http_method, endpoint_path) VALUES
('POST:/log-sheets/{id}/entries/{entryId}/readings/take', 'لاگ شیت — انتخاب ثبتِ یک ارسال ابطال‌شده برای یک تجهیز', 'operational', 'POST', '/log-sheets/{id}/entries/{entryId}/readings/take'),
('POST:/log-sheets/{id}/entries/{entryId}/readings/restore', 'لاگ شیت — بازگرداندن ثبت پیشین یک تجهیز', 'operational', 'POST', '/log-sheets/{id}/entries/{entryId}/readings/restore'),
('POST:/log-sheets/{id}/entries/{entryId}/readings/reject', 'لاگ شیت — رد ثبت یک تجهیز', 'operational', 'POST', '/log-sheets/{id}/entries/{entryId}/readings/reject'),
('POST:/log-sheets/{id}/entries/{entryId}/readings/correct', 'لاگ شیت — اصلاح مقدار یک تجهیز بدون باز کردن لاگ شیت', 'operational', 'POST', '/log-sheets/{id}/entries/{entryId}/readings/correct')
ON CONFLICT (code) DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT rp.role_id, target.id
  FROM permissions src
  JOIN role_permissions rp ON rp.permission_id = src.id
  JOIN permissions target ON target.code IN (
       'POST:/log-sheets/{id}/entries/{entryId}/readings/take',
       'POST:/log-sheets/{id}/entries/{entryId}/readings/restore',
       'POST:/log-sheets/{id}/entries/{entryId}/readings/reject')
 WHERE src.code = 'GET:/log-sheets/{id}/entries/{entryId}/readings'
ON CONFLICT (role_id, permission_id) DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r CROSS JOIN permissions p
 WHERE r.code = 'ADMIN' AND p.code = 'POST:/log-sheets/{id}/entries/{entryId}/readings/correct'
ON CONFLICT (role_id, permission_id) DO NOTHING;
