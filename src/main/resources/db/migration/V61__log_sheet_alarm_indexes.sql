-- A log-sheet page lists the alarms tied to that round. Both lookups are by log_sheet_id,
-- which most rows leave null, so the indexes are partial.

CREATE INDEX IF NOT EXISTS idx_alarms_log_sheet
    ON alarms (log_sheet_id)
    WHERE log_sheet_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_alarm_events_log_sheet
    ON alarm_events (log_sheet_id)
    WHERE log_sheet_id IS NOT NULL;
