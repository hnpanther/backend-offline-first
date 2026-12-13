-- V68: the integration API publishes form filings (roadmap §68).
--
-- A key's access to form filings is its own dimension, beside the log-sheet scope of V20:
--
--   NONE      the default, and the value of every key issued before this migration — the upgrade
--             widens nothing. Every form endpoint answers 403 for such a key.
--   ALL       every form, including one defined after the key was issued.
--   SELECTED  only the forms listed in api_key_forms. SELECTED with no row reads nothing, never
--             everything: an empty list is one keystroke from «no restriction».
--
-- The list is a table rather than a column so each form granted or withdrawn is one audited row
-- (AGENTS.md #193). Both foreign keys cascade: deleting a key takes its list with it, and deleting
-- a form (only possible while nothing was filed on it) can only narrow what a key reads.

ALTER TABLE api_keys
    ADD COLUMN form_scope VARCHAR(10) NOT NULL DEFAULT 'NONE';

ALTER TABLE api_keys
    ADD CONSTRAINT ck_api_keys_form_scope CHECK (form_scope IN ('NONE', 'ALL', 'SELECTED'));

CREATE TABLE api_key_forms (
    api_key_id         BIGINT NOT NULL,
    form_definition_id BIGINT NOT NULL,
    CONSTRAINT pk_api_key_forms PRIMARY KEY (api_key_id, form_definition_id),
    CONSTRAINT fk_api_key_forms_key FOREIGN KEY (api_key_id)
        REFERENCES api_keys (id) ON DELETE CASCADE,
    CONSTRAINT fk_api_key_forms_form FOREIGN KEY (form_definition_id)
        REFERENCES form_definitions (id) ON DELETE CASCADE
);

-- The cascade from form_definitions reads this side.
CREATE INDEX idx_api_key_forms_form ON api_key_forms (form_definition_id);

-- The two shapes of GET /integration/v1/form-submissions windowed on submitted_at: every form, and
-- one or a few forms. Oldest first with the id as the tie-break, the order the API pages in. A
-- draft has no submitted_at and is never published, so it is left out of both. The updatedAt
-- window is served by V51's idx_form_submissions_updated and idx_form_submissions_form_updated.
CREATE INDEX idx_form_submissions_submitted
    ON form_submissions (submitted_at, id)
    WHERE submitted_at IS NOT NULL;

CREATE INDEX idx_form_submissions_form_submitted
    ON form_submissions (form_definition_id, submitted_at, id)
    WHERE submitted_at IS NOT NULL;
