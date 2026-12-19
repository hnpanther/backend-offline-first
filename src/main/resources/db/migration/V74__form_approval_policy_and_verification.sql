-- V74: a form that must be approved, and a form whose approved filing is looked up by number
-- (roadmap §60, built 2026-12-19). The behaviour is docs/forms.md «Approval policy» and
-- «Looking up an approved filing by number»; the access rules are docs/security.md.
--
-- 1. form_definitions.approval_policy — what approval means for a form:
--      NONE      a submitted filing is final; nobody approves it and the panel offers no button.
--      OPTIONAL  the default and the behaviour of every form before V74: a submitted filing is
--                accepted at once, and an approval is a signature after it.
--      REQUIRED  a submitted filing waits for a supervisor of its unit, who may not be the one who
--                filed or last edited it. Until then it raises no maintenance need and its asset
--                readings are no alarm sample; approval is what makes it accepted.
--    form_submissions.approval_policy is the form's policy frozen at final submit, so changing the
--    form later never re-judges a filing already sent. NULL is a draft, and every filing submitted
--    before V74, which therefore keeps OPTIONAL — the upgrade changes nothing that was filed.
--
-- 2. form_definitions.verification_profile — null, or how an approved filing is looked up: whether
--    its number is the filing's id or a text field the filer typed, which datetime fields bound its
--    validity, which readers the tablet may use (typed, QR, barcode, NFC), which answers a verifier
--    is shown, what a verifier may record against it and which further units may look it up. It is
--    validated by FormVerificationProfile. A form with a profile must require approval: a number
--    that is valid before anyone approved it would be a permit nobody issued.
--
-- 3. form_submissions.verification_number / _key — the number as the filer wrote it and as it is
--    matched (Persian and Arabic digits made ASCII, letters upper-cased, spaces and the separators
--    - _ / . : removed), stamped at final submit. Unique within a form across every filing ever
--    submitted, voided ones included: a number is never reused, so an old printed permit can never
--    come to mean a new one. The lookup reads this index with the form ids the caller may verify.
--    verification_valid_from / _until are the window read from the filing's own answers at the same
--    moment (epoch ms, half-open: from inclusive, until exclusive), so editing the profile later
--    does not move a window that was approved.
--
-- 4. form_verification_checks — one row per lookup: who, when, how, and the verdict. The typed or
--    scanned text is never stored: an unknown number may be anything, including something personal.
--    A lookup that found a filing the caller may not see is OUT_OF_SCOPE here and NOT_FOUND to the
--    caller, so the audit shows the attempt without the answer telling anyone the number exists.
--
-- 5. form_verification_uses — what a verifier recorded against a valid filing («استفاده شد»,
--    «شروع کار»…), at server time, re-checked under the filing's row lock so a revoke and a use
--    cannot both win. (used_by_user_id, client_action_id) makes a retry after a lost answer return
--    the first row instead of a second one.

ALTER TABLE form_definitions
    ADD COLUMN approval_policy VARCHAR(16) NOT NULL DEFAULT 'OPTIONAL',
    ADD COLUMN verification_profile JSONB;

ALTER TABLE form_definitions
    ADD CONSTRAINT ck_form_definitions_approval_policy
        CHECK (approval_policy IN ('NONE', 'OPTIONAL', 'REQUIRED')),
    ADD CONSTRAINT ck_form_definitions_verification_requires_approval
        CHECK (verification_profile IS NULL OR approval_policy = 'REQUIRED');

ALTER TABLE form_submissions
    ADD COLUMN approval_policy VARCHAR(16),
    ADD COLUMN verification_number VARCHAR(64),
    ADD COLUMN verification_key VARCHAR(64),
    ADD COLUMN verification_valid_from BIGINT,
    ADD COLUMN verification_valid_until BIGINT;

ALTER TABLE form_submissions
    ADD CONSTRAINT ck_form_submissions_approval_policy
        CHECK (approval_policy IS NULL OR approval_policy IN ('NONE', 'OPTIONAL', 'REQUIRED')),
    ADD CONSTRAINT ck_form_submissions_verification_pair
        CHECK ((verification_number IS NULL) = (verification_key IS NULL)),
    ADD CONSTRAINT ck_form_submissions_verification_window
        CHECK (verification_valid_from IS NULL OR verification_valid_until IS NULL
               OR verification_valid_from < verification_valid_until);

-- One number per form, for ever. Also the lookup's path: (form ids the caller may verify, key).
CREATE UNIQUE INDEX ux_form_submissions_verification_key
    ON form_submissions (form_definition_id, verification_key)
    WHERE verification_key IS NOT NULL;

-- «در انتظار تأیید»: the filings a supervisor must still decide, by unit, oldest first.
CREATE INDEX idx_form_submissions_awaiting_approval
    ON form_submissions (subject_unit_id, submitted_at, id)
    WHERE status = 'SUBMITTED' AND approval_policy = 'REQUIRED';

CREATE TABLE form_verification_checks (
    id                 BIGSERIAL PRIMARY KEY,
    checked_at         BIGINT      NOT NULL,
    user_id            BIGINT      NOT NULL,
    method             VARCHAR(16) NOT NULL,
    verdict            VARCHAR(20) NOT NULL,
    form_definition_id BIGINT,
    form_submission_id BIGINT,
    CONSTRAINT fk_form_verification_checks_user FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT fk_form_verification_checks_form FOREIGN KEY (form_definition_id)
        REFERENCES form_definitions (id) ON DELETE RESTRICT,
    CONSTRAINT fk_form_verification_checks_submission FOREIGN KEY (form_submission_id)
        REFERENCES form_submissions (id) ON DELETE RESTRICT,
    CONSTRAINT ck_form_verification_checks_method
        CHECK (method IN ('TYPED', 'QR', 'BARCODE', 'NFC')),
    CONSTRAINT ck_form_verification_checks_verdict
        CHECK (verdict IN ('VALID', 'NOT_YET_VALID', 'EXPIRED', 'PENDING_APPROVAL', 'UNDER_REVISION',
                           'REVOKED', 'NOT_FOUND', 'OUT_OF_SCOPE', 'AMBIGUOUS'))
);

-- A filing's lookups on its page, and one person's lookups for an audit question.
CREATE INDEX idx_form_verification_checks_submission
    ON form_verification_checks (form_submission_id, checked_at)
    WHERE form_submission_id IS NOT NULL;
CREATE INDEX idx_form_verification_checks_user
    ON form_verification_checks (user_id, checked_at);

CREATE TABLE form_verification_uses (
    id                 BIGSERIAL PRIMARY KEY,
    form_submission_id BIGINT        NOT NULL,
    check_id           BIGINT,
    used_by_user_id    BIGINT        NOT NULL,
    used_by_name       VARCHAR(255)  NOT NULL,
    used_at            BIGINT        NOT NULL,
    action_label       VARCHAR(100)  NOT NULL,
    note               VARCHAR(1000),
    client_action_id   VARCHAR(100)  NOT NULL,
    CONSTRAINT fk_form_verification_uses_submission FOREIGN KEY (form_submission_id)
        REFERENCES form_submissions (id) ON DELETE RESTRICT,
    CONSTRAINT fk_form_verification_uses_check FOREIGN KEY (check_id)
        REFERENCES form_verification_checks (id) ON DELETE RESTRICT,
    CONSTRAINT fk_form_verification_uses_user FOREIGN KEY (used_by_user_id)
        REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT uq_form_verification_uses_client_action UNIQUE (used_by_user_id, client_action_id)
);

CREATE INDEX idx_form_verification_uses_submission
    ON form_verification_uses (form_submission_id, used_at, id);

INSERT INTO permissions (code, name, category, http_method, endpoint_path) VALUES
('POST:/api/form-verifications', 'استعلام فرم تأییدشده با شماره', 'operational', 'POST', '/api/form-verifications'),
('POST:/api/form-verifications/uses', 'ثبت استفاده از فرم تأییدشده', 'operational', 'POST', '/api/form-verifications/uses')
ON CONFLICT (code) DO NOTHING;

-- Derived: whoever may open the tablet's forms (GET:/api/forms) may look a number up and record a
-- use, so a safety operator needs no new role; a site may later separate the two. Who may see which
-- filing is not decided here but by scope (security.md «Looking up an approved filing»).
INSERT INTO role_permissions (role_id, permission_id)
SELECT rp.role_id, p.id
  FROM role_permissions rp
  JOIN permissions src ON src.id = rp.permission_id AND src.code = 'GET:/api/forms'
 CROSS JOIN permissions p
 WHERE p.code IN ('POST:/api/form-verifications', 'POST:/api/form-verifications/uses')
ON CONFLICT (role_id, permission_id) DO NOTHING;
