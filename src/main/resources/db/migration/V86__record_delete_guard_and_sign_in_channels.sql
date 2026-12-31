-- =============================================================================
-- V86 — records nothing deletes by accident, and what is asked at a sign-in, per door (2026-12-31)
--
-- 1. A round, and a filing that was handed in, are never deleted by the application: voiding keeps them
--    whole. But most foreign keys into them cascade, so one DELETE typed in psql, or written by later
--    code, took the readings, the revisions and the photographs' rows with it. The database now refuses,
--    unless the transaction says that it means it:
--        BEGIN; SET LOCAL app.record_purge = 'on'; DELETE …; COMMIT;
--    It stops an accident, not somebody who wants to. A draft filing is still deleted by its author.
-- 2. The one-time code was one switch for the panel and the tablet together. It becomes a choice of
--    door, and what is on today stays on for both (roadmap §80).
-- 3. The captcha of roadmap §77 has the same choice, in one setting. It starts at «neither», and
--    app.login.captcha.enabled has to allow it first.
-- =============================================================================

CREATE FUNCTION refuse_record_delete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF coalesce(current_setting('app.record_purge', true), '') = 'on' THEN
        IF TG_OP = 'DELETE' THEN
            RETURN OLD;
        END IF;
        RETURN NULL;
    END IF;
    IF TG_OP = 'TRUNCATE' THEN
        RAISE EXCEPTION 'Field records in % are not truncated.', TG_TABLE_NAME
            USING ERRCODE = 'restrict_violation',
                  HINT = 'Set app.record_purge to on with SET LOCAL in the same transaction if this is meant.';
    END IF;
    RAISE EXCEPTION 'Row % of % is a field record and is not deleted. Void it instead.', OLD.id, TG_TABLE_NAME
        USING ERRCODE = 'restrict_violation',
              HINT = 'Set app.record_purge to on with SET LOCAL in the same transaction if this is meant.';
END;
$$;

COMMENT ON FUNCTION refuse_record_delete() IS
    'V86: refuses a real delete of field records unless the transaction sets app.record_purge to on';

CREATE TRIGGER trg_log_sheets_keep BEFORE DELETE ON log_sheets
    FOR EACH ROW EXECUTE FUNCTION refuse_record_delete();
CREATE TRIGGER trg_log_sheets_keep_all BEFORE TRUNCATE ON log_sheets
    FOR EACH STATEMENT EXECUTE FUNCTION refuse_record_delete();
CREATE TRIGGER trg_form_submissions_keep BEFORE DELETE ON form_submissions
    FOR EACH ROW WHEN (OLD.status <> 'DRAFT') EXECUTE FUNCTION refuse_record_delete();
CREATE TRIGGER trg_form_submissions_keep_all BEFORE TRUNCATE ON form_submissions
    FOR EACH STATEMENT EXECUTE FUNCTION refuse_record_delete();

ALTER TABLE otp_settings ADD COLUMN scope VARCHAR(10) NOT NULL DEFAULT 'NONE';
UPDATE otp_settings SET scope = 'BOTH' WHERE enabled;
ALTER TABLE otp_settings
    DROP CONSTRAINT ck_otp_settings_complete,
    DROP COLUMN enabled,
    ADD CONSTRAINT ck_otp_settings_scope CHECK (scope IN ('NONE', 'PANEL', 'TABLET', 'BOTH')),
    ADD CONSTRAINT ck_otp_settings_complete CHECK (scope = 'NONE'
        OR (url IS NOT NULL AND header_name IS NOT NULL AND header_value_enc IS NOT NULL AND message IS NOT NULL));

COMMENT ON COLUMN otp_settings.scope IS 'V86: where the code is asked: NONE, PANEL, TABLET or BOTH.';
COMMENT ON COLUMN users.otp_enabled IS
    'V82: a one-time code follows the password, where otp_settings.scope asks for one.';

INSERT INTO app_settings (setting_key, value, updated_at) VALUES ('login.captcha_scope', 'NONE', 0)
ON CONFLICT (setting_key) DO NOTHING;

UPDATE permissions SET name = 'امنیت ورود (کپچا و کد یک‌بارمصرف)' WHERE code = 'GET:/otp-settings';
INSERT INTO permissions (code, name, category, http_method, endpoint_path) VALUES
('POST:/otp-settings/captcha', 'تغییر کپچای ورود', 'admin', 'POST', '/otp-settings/captcha')
ON CONFLICT (code) DO NOTHING;
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r CROSS JOIN permissions p
 WHERE r.code = 'ADMIN' AND p.code = 'POST:/otp-settings/captcha'
ON CONFLICT (role_id, permission_id) DO NOTHING;
