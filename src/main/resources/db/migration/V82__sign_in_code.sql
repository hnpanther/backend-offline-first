-- =============================================================================
-- V82 — a one-time code after the password (2026-12-26, roadmap §73)
--
-- For the users an administrator ticks. The server makes the code and posts the whole text of the
-- message to one address registered at /otp-settings; what delivers it, by SMS or e-mail, is outside.
--
-- otp_settings is one row. header_value_enc is encrypted with APP_OUTBOUND_SECRETS_KEY, like the
-- credentials of V71. Codes and unfinished sign-ins are kept in memory only and are in no table.
--
-- A tick stays on a user while the setting is off: the password alone then signs them in, and the
-- code comes back with the setting.
-- =============================================================================

ALTER TABLE users
    ADD COLUMN email       VARCHAR(254),
    ADD COLUMN otp_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT ck_users_otp_needs_contact
        CHECK (NOT otp_enabled OR phone_number IS NOT NULL OR email IS NOT NULL);

CREATE UNIQUE INDEX ux_users_email_lower ON users (LOWER(email));

COMMENT ON COLUMN users.email IS 'V82: optional; blank or unique, case-insensitively.';
COMMENT ON COLUMN users.otp_enabled IS 'V82: a one-time code follows the password, while otp_settings.enabled.';

CREATE TABLE otp_settings (
    id                 SMALLINT PRIMARY KEY,
    enabled            BOOLEAN NOT NULL DEFAULT FALSE,
    url                VARCHAR(2000),
    header_name        VARCHAR(64),
    header_value_enc   TEXT,
    message            VARCHAR(500),
    updated_at         BIGINT,
    updated_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_otp_settings_one_row CHECK (id = 1),
    CONSTRAINT ck_otp_settings_complete CHECK (NOT enabled
        OR (url IS NOT NULL AND header_name IS NOT NULL AND header_value_enc IS NOT NULL AND message IS NOT NULL))
);

INSERT INTO otp_settings (id) VALUES (1);

COMMENT ON TABLE otp_settings IS
    'V82: where a one-time sign-in code is posted, its credential (encrypted) and the text of the message. One row.';

INSERT INTO permissions (code, name, category, http_method, endpoint_path) VALUES
('GET:/otp-settings', 'تنظیمات ورود با کد یک‌بارمصرف', 'admin', 'GET', '/otp-settings'),
('POST:/otp-settings', 'تغییر تنظیمات ورود با کد یک‌بارمصرف', 'admin', 'POST', '/otp-settings'),
('POST:/otp-settings/test', 'ارسال آزمایشی کد یک‌بارمصرف', 'admin', 'POST', '/otp-settings/test')
ON CONFLICT (code) DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r CROSS JOIN permissions p
 WHERE r.code = 'ADMIN' AND p.code IN ('GET:/otp-settings', 'POST:/otp-settings', 'POST:/otp-settings/test')
ON CONFLICT (role_id, permission_id) DO NOTHING;
