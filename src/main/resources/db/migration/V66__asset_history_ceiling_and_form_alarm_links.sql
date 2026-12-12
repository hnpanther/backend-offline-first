-- Two changes of the 2026-12-12 request, in one version because no installation has run either.

-- 1. Item 3: how far back the asset card's «سوابق بیشتر» ("more history") may reach on the
--    tablet, counted from the asset's newest accepted round, the card's own rounds included.
--    Until now the online history paged to the asset's first round ever.
--
--    The card's count (asset_card.recent_rounds, V57) stays the least an operator sees, offline
--    too; this is the most, online only. Bounded 0–100 and never below the card's count — the
--    service enforces both, and reads a missing or unreadable row as the default. A round older
--    than the ceiling is the reports' business, not the handheld's.
INSERT INTO app_settings (setting_key, value, updated_at) VALUES
('asset_card.history_max_rounds', '10', 0)
ON CONFLICT (setting_key) DO NOTHING;

-- 2. Items 8 and 9: an alarm's history names the form filing a reading came from, as it names
--    the round (log_sheet_id). V40 made a filing an alarm's evidence and pointed
--    alarms.form_submission_id at the newest one, but each event kept only log_sheet_id, so an
--    alarm raised and kept by form lines showed a history with no source at all, and a filing's
--    page could not list the alarms its readings touched.
--
--    Events written before V66 keep a null here: which filing each one came from was never
--    recorded, and guessing it from times and values could name the wrong filing.
ALTER TABLE alarm_events ADD COLUMN form_submission_id BIGINT
    REFERENCES form_submissions (id) ON DELETE SET NULL;

COMMENT ON COLUMN alarm_events.form_submission_id IS
    'The form filing whose reading this event is about (V66). At most one of log_sheet_id and '
    'form_submission_id is set; both are null for an event that is not about a reading.';

-- A filing's page lists the alarms tied to it, as a log sheet's page does through V61's two
-- indexes. Partial: most rows of both tables come from rounds.
CREATE INDEX IF NOT EXISTS idx_alarms_form_submission
    ON alarms (form_submission_id)
    WHERE form_submission_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_alarm_events_form_submission
    ON alarm_events (form_submission_id)
    WHERE form_submission_id IS NOT NULL;
