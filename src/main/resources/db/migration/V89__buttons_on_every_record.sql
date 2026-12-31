-- =============================================================================
-- V89 — buttons that ask another system, on every record (2026-12-31, roadmap §86)
--
-- V71 put «ارتباط با سامانه‌های دیگر» on a maintenance need only. The same engine now serves a form
-- filing, a round, one asset of a round and an asset. What is new:
--   1. outbound_actions: where a button is shown (panel, tablet, or both), which roles see it, which
--      form it belongs to and which of the record's answers it sends;
--   2. need_action_requests becomes outbound_requests: one outbox for every kind of record;
--   3. one history event for a filing and for a round;
--   4. a permission of its own for each endpoint.
-- Every button and request made before this migration keeps its meaning: a need button stays on the
-- panel only and visible to everybody who holds the permission it already asks for.
-- =============================================================================

-- ── 1. The button ───────────────────────────────────────────────────────────────────────────────
ALTER TABLE outbound_actions DROP CONSTRAINT ck_outbound_actions_subject;
ALTER TABLE outbound_actions
    ADD CONSTRAINT ck_outbound_actions_subject CHECK (subject IN
        ('MAINTENANCE_NEED', 'FORM_SUBMISSION', 'LOG_SHEET', 'LOG_SHEET_ASSET', 'ASSET')),
    ADD COLUMN form_definition_id BIGINT REFERENCES form_definitions (id) ON DELETE RESTRICT,
    ADD COLUMN on_panel    BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN on_tablet   BOOLEAN NOT NULL DEFAULT FALSE,
    -- TRUE: whoever holds the permission. FALSE: only the roles of outbound_action_roles.
    ADD COLUMN all_roles   BOOLEAN NOT NULL DEFAULT TRUE,
    -- Keys of the record's own answers that leave with a press; empty sends none of them.
    ADD COLUMN sent_fields JSONB   NOT NULL DEFAULT '[]'::jsonb,
    ADD CONSTRAINT ck_outbound_actions_form CHECK ((subject = 'FORM_SUBMISSION') = (form_definition_id IS NOT NULL)),
    ADD CONSTRAINT ck_outbound_actions_shown CHECK (on_panel OR on_tablet),
    -- The tablet has no page for a need or for an asset outside a round.
    ADD CONSTRAINT ck_outbound_actions_tablet CHECK (NOT on_tablet
        OR subject IN ('FORM_SUBMISSION', 'LOG_SHEET', 'LOG_SHEET_ASSET'));
CREATE INDEX idx_outbound_actions_form ON outbound_actions (form_definition_id) WHERE form_definition_id IS NOT NULL;

CREATE TABLE outbound_action_roles (
    action_id BIGINT NOT NULL REFERENCES outbound_actions (id) ON DELETE CASCADE,
    role_id   BIGINT NOT NULL REFERENCES roles (id) ON DELETE CASCADE,
    PRIMARY KEY (action_id, role_id)
);
CREATE INDEX idx_outbound_action_roles_role ON outbound_action_roles (role_id);
COMMENT ON TABLE outbound_action_roles IS
    'V89: the roles that see a button of outbound_actions whose all_roles is false. A role still needs the permission of the endpoint that presses it.';

-- ── 2. The outbox of every button ───────────────────────────────────────────────────────────────
ALTER TABLE need_action_requests RENAME TO outbound_requests;
ALTER TABLE outbound_requests RENAME CONSTRAINT ck_need_action_requests_state TO ck_outbound_requests_state;
ALTER TABLE outbound_requests RENAME CONSTRAINT ck_need_action_requests_body_shape TO ck_outbound_requests_body_shape;
ALTER INDEX idx_need_action_requests_due RENAME TO idx_outbound_requests_due;
ALTER INDEX idx_need_action_requests_state RENAME TO idx_outbound_requests_state;

ALTER TABLE outbound_requests
    ALTER COLUMN need_id DROP NOT NULL,
    ADD COLUMN subject             VARCHAR(30) NOT NULL DEFAULT 'MAINTENANCE_NEED',
    ADD COLUMN form_submission_id  BIGINT REFERENCES form_submissions (id) ON DELETE CASCADE,
    ADD COLUMN log_sheet_id        BIGINT REFERENCES log_sheets (id) ON DELETE CASCADE,
    ADD COLUMN log_sheet_entry_id  BIGINT REFERENCES log_sheet_entries (id) ON DELETE CASCADE,
    ADD COLUMN asset_id            BIGINT REFERENCES asset_entries (id) ON DELETE RESTRICT,
    ADD COLUMN previous_request_id UUID   REFERENCES outbound_requests (id) ON DELETE SET NULL,
    ADD COLUMN source              VARCHAR(10) NOT NULL DEFAULT 'WEB',
    -- The one record this request is about, whatever its kind: what every list and lock asks for.
    ADD COLUMN record_id BIGINT GENERATED ALWAYS AS
        (COALESCE(need_id, form_submission_id, log_sheet_entry_id, log_sheet_id, asset_id)) STORED,
    ADD CONSTRAINT ck_outbound_requests_source CHECK (source IN ('WEB', 'MOBILE')),
    -- One asset of a round names its round too, so the round's page finds it.
    ADD CONSTRAINT ck_outbound_requests_record CHECK (
        (need_id IS NOT NULL) = (subject = 'MAINTENANCE_NEED')
        AND (form_submission_id IS NOT NULL) = (subject = 'FORM_SUBMISSION')
        AND (log_sheet_id IS NOT NULL) = (subject IN ('LOG_SHEET', 'LOG_SHEET_ASSET'))
        AND (log_sheet_entry_id IS NOT NULL) = (subject = 'LOG_SHEET_ASSET')
        AND (asset_id IS NOT NULL) = (subject = 'ASSET'));
ALTER TABLE outbound_requests ALTER COLUMN subject DROP DEFAULT;

DROP INDEX ux_need_action_requests_open;
DROP INDEX idx_need_action_requests_need;
-- A button belongs to one kind of record and never changes it, so (button, record) is enough.
CREATE UNIQUE INDEX ux_outbound_requests_open ON outbound_requests (action_id, record_id)
    WHERE exclusive AND state IN ('QUEUED', 'SENT', 'ACCEPTED');
CREATE INDEX idx_outbound_requests_record ON outbound_requests (subject, record_id, requested_at DESC);
-- For the foreign keys, and for a round's page asking about all its assets at once.
CREATE INDEX idx_outbound_requests_need ON outbound_requests (need_id) WHERE need_id IS NOT NULL;
CREATE INDEX idx_outbound_requests_form ON outbound_requests (form_submission_id) WHERE form_submission_id IS NOT NULL;
CREATE INDEX idx_outbound_requests_sheet ON outbound_requests (log_sheet_id) WHERE log_sheet_id IS NOT NULL;
CREATE INDEX idx_outbound_requests_entry ON outbound_requests (log_sheet_entry_id) WHERE log_sheet_entry_id IS NOT NULL;
CREATE INDEX idx_outbound_requests_asset ON outbound_requests (asset_id) WHERE asset_id IS NOT NULL;
CREATE INDEX idx_outbound_requests_previous ON outbound_requests (previous_request_id) WHERE previous_request_id IS NOT NULL;
COMMENT ON TABLE outbound_requests IS
    'V71, V89: one press of a button of outbound_actions on one record, and its delivery. body is the exact text sent on every attempt; the id is X-Event-Id.';

-- ── 3. History ──────────────────────────────────────────────────────────────────────────────────
ALTER TABLE form_submission_action_log DROP CONSTRAINT ck_form_submission_action_log_action;
ALTER TABLE form_submission_action_log ADD CONSTRAINT ck_form_submission_action_log_action
    CHECK (action IN ('APPROVE', 'UNAPPROVE', 'VOID', 'UNVOID', 'REOPEN', 'SUBMIT', 'EXTERNAL_REQUEST'));

-- ── 4. Permissions ──────────────────────────────────────────────────────────────────────────────
INSERT INTO permissions (code, name, category, http_method, endpoint_path) VALUES
('POST:/form-submissions/{id}/actions/{actionId}', 'فرم ثبت‌شده — زدن دکمهٔ ارتباط با سامانهٔ دیگر', 'operational', 'POST', '/form-submissions/{id}/actions/{actionId}'),
('POST:/log-sheets/{id}/actions/{actionId}', 'لاگ شیت — زدن دکمهٔ ارتباط با سامانهٔ دیگر', 'operational', 'POST', '/log-sheets/{id}/actions/{actionId}'),
('GET:/log-sheets/{id}/entries/{entryId}/actions', 'لاگ شیت — دیدن دکمه‌ها و درخواست‌های یک تجهیز', 'operational', 'GET', '/log-sheets/{id}/entries/{entryId}/actions'),
('POST:/log-sheets/{id}/entries/{entryId}/actions/{actionId}', 'لاگ شیت — زدن دکمهٔ یک تجهیز', 'operational', 'POST', '/log-sheets/{id}/entries/{entryId}/actions/{actionId}'),
('POST:/asset-conditions/{assetId}/actions/{actionId}', 'وضعیت تجهیز — زدن دکمهٔ ارتباط با سامانهٔ دیگر', 'operational', 'POST', '/asset-conditions/{assetId}/actions/{actionId}'),
('GET:/api/form-submissions/{id}/actions', 'تبلت — دیدن دکمه‌ها و درخواست‌های فرم ثبت‌شده', 'api', 'GET', '/api/form-submissions/{id}/actions'),
('POST:/api/form-submissions/{id}/actions/{actionId}', 'تبلت — زدن دکمهٔ فرم ثبت‌شده', 'api', 'POST', '/api/form-submissions/{id}/actions/{actionId}'),
('GET:/api/log-sheets/{id}/actions', 'تبلت — دیدن دکمه‌ها و درخواست‌های لاگ شیت', 'api', 'GET', '/api/log-sheets/{id}/actions'),
('POST:/api/log-sheets/{id}/actions/{actionId}', 'تبلت — زدن دکمهٔ لاگ شیت', 'api', 'POST', '/api/log-sheets/{id}/actions/{actionId}'),
('GET:/api/log-sheets/{id}/assets/{assetId}/actions', 'تبلت — دیدن دکمه‌ها و درخواست‌های یک تجهیز لاگ شیت', 'api', 'GET', '/api/log-sheets/{id}/assets/{assetId}/actions'),
('POST:/api/log-sheets/{id}/assets/{assetId}/actions/{actionId}', 'تبلت — زدن دکمهٔ یک تجهیز لاگ شیت', 'api', 'POST', '/api/log-sheets/{id}/assets/{assetId}/actions/{actionId}')
ON CONFLICT (code) DO NOTHING;

-- ADMIN, SUPERVISOR and OPERATOR have them, and so does every role that can already do the work the
-- button is about, copies included. Which button each role sees is chosen on the button itself.
INSERT INTO role_permissions (role_id, permission_id)
SELECT DISTINCT r.id, p.id
  FROM permissions p
  JOIN roles r ON r.code IN ('ADMIN', 'SUPERVISOR', 'OPERATOR')
              OR EXISTS (SELECT 1 FROM role_permissions held JOIN permissions src ON src.id = held.permission_id
                          WHERE held.role_id = r.id AND src.code = CASE
                                WHEN p.code LIKE 'POST:/form-submissions/%' THEN 'POST:/form-submissions/submit'
                                WHEN p.code LIKE '%:/log-sheets/%' THEN 'POST:/log-sheets/{id}/complete'
                                WHEN p.code LIKE 'POST:/asset-conditions/%' THEN 'POST:/maintenance-needs/{id}/actions/{actionId}'
                                WHEN p.code LIKE '%:/api/form-submissions/%' THEN 'POST:/api/forms/submit'
                                ELSE 'POST:/api/log-sheets/batch' END)
 WHERE p.code IN ('POST:/form-submissions/{id}/actions/{actionId}',
                  'POST:/log-sheets/{id}/actions/{actionId}',
                  'GET:/log-sheets/{id}/entries/{entryId}/actions',
                  'POST:/log-sheets/{id}/entries/{entryId}/actions/{actionId}',
                  'POST:/asset-conditions/{assetId}/actions/{actionId}',
                  'GET:/api/form-submissions/{id}/actions',
                  'POST:/api/form-submissions/{id}/actions/{actionId}',
                  'GET:/api/log-sheets/{id}/actions',
                  'POST:/api/log-sheets/{id}/actions/{actionId}',
                  'GET:/api/log-sheets/{id}/assets/{assetId}/actions',
                  'POST:/api/log-sheets/{id}/assets/{assetId}/actions/{actionId}')
ON CONFLICT (role_id, permission_id) DO NOTHING;
