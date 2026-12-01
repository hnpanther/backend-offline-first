-- Why a reading breached, frozen with the reading and copied onto the alarm that shows it.
-- The rate limit itself needs no column: it is validation.rateOfChange, already allowed on a
-- class field, and now also on an asset's own band layer (RANGES_ONLY and FULL).

ALTER TABLE log_sheet_entries ADD COLUMN breach_causes jsonb;
ALTER TABLE log_sheet_entry_revisions ADD COLUMN breach_causes jsonb;

ALTER TABLE form_parameter_readings ADD COLUMN breach_cause varchar(40);
ALTER TABLE alarms ADD COLUMN last_breach_cause varchar(40);
ALTER TABLE alarm_events ADD COLUMN breach_cause varchar(40);

ALTER TABLE form_parameter_readings ADD CONSTRAINT ck_form_parameter_readings_breach_cause
    CHECK (breach_cause IS NULL OR breach_cause IN (
        'BAND_WARNING', 'BAND_DANGER', 'RATE', 'BAND_WARNING_AND_RATE', 'BAND_DANGER_AND_RATE'));

ALTER TABLE alarms ADD CONSTRAINT ck_alarms_last_breach_cause
    CHECK (last_breach_cause IS NULL OR last_breach_cause IN (
        'BAND_WARNING', 'BAND_DANGER', 'RATE', 'BAND_WARNING_AND_RATE', 'BAND_DANGER_AND_RATE'));

ALTER TABLE alarm_events ADD CONSTRAINT ck_alarm_events_breach_cause
    CHECK (breach_cause IS NULL OR breach_cause IN (
        'BAND_WARNING', 'BAND_DANGER', 'RATE', 'BAND_WARNING_AND_RATE', 'BAND_DANGER_AND_RATE'));
