-- =============================================================================
-- V70 — two changes of one request (2026-12-13), one version
--
-- 1. A custom log sheet raised from an alarm («صدور لاگ‌شیت برای این تجهیز») records the alarm it
--    answers: log_sheets.source_alarm_id. NULL for every other round, including every round that
--    exists when this runs — an ordinary round never names an alarm. The alarm page lists the
--    rounds raised from it through the partial index; nothing else reads the column by value.
--    ON DELETE SET NULL: alarms are not deleted by the application, and if a hand repair ever
--    removes one, the round it caused stays a round.
--
-- 2. How many times an alarm webhook delivery is attempted before it is left FAILED becomes a
--    setting in «تنظیمات» (alarm.webhook.max_attempts). The row is seeded EMPTY, which means
--    «app.alarm.webhook.max-attempts» (10 unless the environment says otherwise), so the upgrade
--    changes no installation's behaviour until an administrator types a number. The delivery list
--    gains its own page, filtered by state and receiver: idx_alarm_webhook_deliveries_state_id
--    serves «newest first within a state» without sorting the whole log. The same count will
--    govern a maintenance need's external request when roadmap §66 phase 2 is built.
--
-- =============================================================================

-- 1. ---------------------------------------------------------------------------------------------
ALTER TABLE log_sheets
    ADD COLUMN source_alarm_id BIGINT REFERENCES alarms (id) ON DELETE SET NULL;

CREATE INDEX idx_log_sheets_source_alarm
    ON log_sheets (source_alarm_id, id)
    WHERE source_alarm_id IS NOT NULL;

COMMENT ON COLUMN log_sheets.source_alarm_id IS
    'V70: the alarm this custom round was raised from («صدور لاگ‌شیت برای این تجهیز»); NULL for every other round.';

-- 2. ---------------------------------------------------------------------------------------------
INSERT INTO app_settings (setting_key, value, updated_at) VALUES
('alarm.webhook.max_attempts', '', 0)
ON CONFLICT (setting_key) DO NOTHING;

CREATE INDEX idx_alarm_webhook_deliveries_state_id
    ON alarm_webhook_deliveries (state, id);
