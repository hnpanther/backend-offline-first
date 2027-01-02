-- =============================================================================
-- V90 — a request keeps what it was made with (2026-12-31, issues R-74 to R-77)
--
-- Until now a queued request read its destination's address, the rules for the answer and the time of
-- the record's last change when they were needed, so editing any of them changed a request already made.
--   destination        scheme, host and port the request was made for. A request never leaves for
--                      another one until an administrator sends it there on purpose.
--   answer_mapping,    how its answer is read. NULL: made before V90 by a button deleted since; the
--   answer_max_bytes   default rules apply, as they did.
--   content_digest     fingerprint of the round or the reading as it stood at the press. NULL: another
--                      kind of record, or a request made before V90, which is still compared by time.
-- =============================================================================
ALTER TABLE outbound_requests
    ADD COLUMN destination      VARCHAR(300),
    ADD COLUMN answer_mapping   JSONB,
    ADD COLUMN answer_max_bytes INTEGER,
    ADD COLUMN content_digest   VARCHAR(64);

-- An address changed before this migration left no trace, so today's is the best that is known.
UPDATE outbound_requests r
   SET destination = regexp_replace(regexp_replace(lower(substring(t.url from '^[A-Za-z]+://[^/?#]+')),
                                                   '^(https://.*):443$', '\1'), '^(http://.*):80$', '\1')
  FROM outbound_targets t
 WHERE t.id = r.target_id;

UPDATE outbound_requests r
   SET answer_mapping = a.answer_mapping, answer_max_bytes = a.answer_max_bytes
  FROM outbound_actions a
 WHERE a.id = r.action_id;

INSERT INTO permissions (code, name, category, http_method, endpoint_path) VALUES
('POST:/outbound-requests/{id}/readdress', 'سامانه‌های دیگر — فرستادن درخواست به نشانی جدید سامانه', 'admin', 'POST', '/outbound-requests/{id}/readdress')
ON CONFLICT (code) DO NOTHING;

-- Whoever may change where a system is may decide what happens to the requests made for the old address.
INSERT INTO role_permissions (role_id, permission_id)
SELECT DISTINCT held.role_id, p.id
  FROM permissions p
  JOIN role_permissions held ON held.permission_id = (SELECT id FROM permissions WHERE code = 'POST:/outbound-actions')
 WHERE p.code = 'POST:/outbound-requests/{id}/readdress'
ON CONFLICT (role_id, permission_id) DO NOTHING;
