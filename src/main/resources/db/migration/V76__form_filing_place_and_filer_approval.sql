-- V76 (2026-12-20): where a form may be filed, and whether its filer may approve it.
--
-- tablet_filing_allowed: false means the form is filed from the panel only. The tablet's
-- catalogue still lists it (so a draft already on a device can be opened and read) but marks it,
-- and the server refuses a new filing of it from the mobile API with a validation error, which
-- the tablet keeps on the device as failed — never deleted. A draft the server already holds may
-- still be saved and submitted, so work started before the switch is not stranded.
--
-- approval_by_filer_allowed: true lets a supervisor who filed a REQUIRED filing (or last edited
-- it) approve it; false keeps V74's four-eyes rule. The approver must still be a supervisor of
-- the filing's unit or hold CAP:SUPERVISE_ANY_UNIT. Read at approval time from the form, not
-- frozen onto the filing: it answers «who may approve now».
ALTER TABLE form_definitions
    ADD COLUMN tablet_filing_allowed BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN approval_by_filer_allowed BOOLEAN NOT NULL DEFAULT TRUE;

COMMENT ON COLUMN form_definitions.tablet_filing_allowed IS
    'V76: false = filed from the panel only; the mobile API refuses a new filing of this form';
COMMENT ON COLUMN form_definitions.approval_by_filer_allowed IS
    'V76: true = whoever filed or last edited a REQUIRED filing may approve it (still a supervisor); false = four eyes';

-- A form already looked up by number (V74) is a permit: filed from the panel unless an
-- administrator says otherwise.
UPDATE form_definitions SET tablet_filing_allowed = FALSE WHERE verification_profile IS NOT NULL;
