-- V75: stages recorded against an approved filing after a lookup (roadmap §60, forms.md «Stages
-- recorded after a lookup»).
--
-- A V74 lookup could record one labelled «use». A permit is walked through more than that: the work
-- starts (a time, a photograph of the site), a gas test is repeated, the work ends and the permit is
-- closed. Each stage is defined in the form's verification_profile (jsonb, no schema here) with its
-- own fields; what is recorded at it belongs to the use, never to the approved filing's answers.

-- 1. What a use recorded: the normalised values and a copy of the fields they answer, so a use reads
--    the same after the administrator renames or removes a field of the stage.
ALTER TABLE form_verification_uses
    ADD COLUMN stage_values JSONB,
    ADD COLUMN stage_fields JSONB;

-- 2. A closing stage closes the filing: later lookups answer CLOSED. Set once, under the filing's
--    row lock, by the use that closed it; never cleared (a closed permit is reissued, not reopened).
ALTER TABLE form_submissions
    ADD COLUMN verification_closed_at BIGINT,
    ADD COLUMN verification_closed_by_use_id BIGINT;

ALTER TABLE form_submissions
    ADD CONSTRAINT fk_form_submissions_verification_closed_by FOREIGN KEY (verification_closed_by_use_id)
        REFERENCES form_verification_uses (id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_form_submissions_verification_closed
        CHECK ((verification_closed_at IS NULL) = (verification_closed_by_use_id IS NULL));

ALTER TABLE form_verification_checks DROP CONSTRAINT ck_form_verification_checks_verdict;
ALTER TABLE form_verification_checks ADD CONSTRAINT ck_form_verification_checks_verdict
    CHECK (verdict IN ('VALID', 'NOT_YET_VALID', 'EXPIRED', 'PENDING_APPROVAL', 'UNDER_REVISION',
                       'REVOKED', 'CLOSED', 'NOT_FOUND', 'OUT_OF_SCOPE', 'AMBIGUOUS'));

-- 3. A photograph taken at a stage. It is uploaded before the use exists (so a required photograph
--    can be enforced when the use is recorded), owned by the lookup that offered the stage, and
--    claimed by the use that names it. It is not a filing's attachment: form_submission_id stays
--    null, so no reader, sweep or export of a filing's files sees it (AGENTS.md: a third owner).
ALTER TABLE attachments
    ADD COLUMN verification_check_id BIGINT,
    ADD COLUMN verification_use_id BIGINT,
    ADD COLUMN verification_stage VARCHAR(100);

ALTER TABLE attachments
    ADD CONSTRAINT fk_attachments_verification_check FOREIGN KEY (verification_check_id)
        REFERENCES form_verification_checks (id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_attachments_verification_use FOREIGN KEY (verification_use_id)
        REFERENCES form_verification_uses (id) ON DELETE RESTRICT;

ALTER TABLE attachments DROP CONSTRAINT ck_attachments_one_owner;
ALTER TABLE attachments ADD CONSTRAINT ck_attachments_one_owner
    CHECK (num_nonnulls(log_sheet_id, form_submission_id, verification_check_id) = 1);
ALTER TABLE attachments ADD CONSTRAINT ck_attachments_verification_shape
    CHECK ((verification_check_id IS NULL AND verification_use_id IS NULL AND verification_stage IS NULL)
        OR (verification_check_id IS NOT NULL AND verification_stage IS NOT NULL));

-- A use's photographs on the filing's page and the tablet.
CREATE INDEX idx_attachments_verification_use
    ON attachments (verification_use_id)
    WHERE verification_use_id IS NOT NULL;
-- The photographs one lookup holds before a use claims them (the per-field ceiling), and the
-- nightly removal of those never claimed (AttachmentSweepService, jobs.md).
CREATE INDEX idx_attachments_verification_unclaimed
    ON attachments (verification_check_id, uploaded_at)
    WHERE verification_check_id IS NOT NULL AND verification_use_id IS NULL;
