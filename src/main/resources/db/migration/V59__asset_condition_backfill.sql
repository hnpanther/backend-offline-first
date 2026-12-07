-- V58 created asset_conditions empty, and a condition is recomputed only when one of its asset's
-- alarms or needs changes. An alarm that was already live at the upgrade therefore left its asset
-- reading «نرمال» (NORMAL) on the dashboard, the register and the tablet's card until that alarm
-- next moved — found on the 235,000-asset measurement database, where 15 of 17 assets with a live
-- alarm had no row.
--
-- This writes the suggestion for every asset that has a live alarm and no row yet. It is
-- AssetConditionService.suggest in SQL, and must stay equal to it:
--   * a live DANGER alarm → DANGER, reason «آلارم خطر باز: » + the parameter labels;
--   * otherwise a live WARNING alarm → WARNING, reason «آلارم هشدار باز: » + the labels;
--   * labels are field_label, else field_key, each once, in the order of their first alarm id,
--     joined with «، », and cut to 500 characters with «…» as the last one.
-- Needs cannot change the result here: a need raised since V58 refreshed its asset and wrote a
-- row, and DANGER/WARNING outrank the MONITORING a need suggests. An existing row is never
-- touched. AssetConditionBackfillIntegrationTest runs this file and then the Java refresh over the
-- same assets, and fails if the refresh would change anything.

WITH live AS (
    SELECT asset_id, severity, COALESCE(field_label, field_key) AS label, MIN(id) AS first_id
      FROM alarms
     WHERE state <> 'CLOSED'
       AND severity IN ('DANGER', 'WARNING')
       AND NOT EXISTS (SELECT 1 FROM asset_conditions c WHERE c.asset_id = alarms.asset_id)
     GROUP BY asset_id, severity, COALESCE(field_label, field_key)
),
per_asset AS (
    SELECT asset_id,
           string_agg(label, '، ' ORDER BY first_id) FILTER (WHERE severity = 'DANGER')  AS danger_labels,
           string_agg(label, '، ' ORDER BY first_id) FILTER (WHERE severity = 'WARNING') AS warning_labels
      FROM live
     GROUP BY asset_id
),
suggested AS (
    SELECT asset_id,
           CASE WHEN danger_labels IS NOT NULL THEN 'DANGER' ELSE 'WARNING' END AS state,
           CASE WHEN danger_labels IS NOT NULL THEN 'آلارم خطر باز: ' || danger_labels
                ELSE 'آلارم هشدار باز: ' || warning_labels END AS full_reason
      FROM per_asset
),
stamped AS (
    SELECT asset_id, state,
           CASE WHEN char_length(full_reason) <= 500 THEN full_reason
                ELSE left(full_reason, 499) || '…' END AS reason,
           (EXTRACT(EPOCH FROM clock_timestamp()) * 1000)::BIGINT AS at
      FROM suggested
),
inserted AS (
    INSERT INTO asset_conditions (asset_id, suggested_state, suggested_reason, suggested_at,
                                  effective_state, updated_at)
    SELECT asset_id, state, reason, at, state, at FROM stamped
    ON CONFLICT (asset_id) DO NOTHING
    RETURNING asset_id, suggested_state, suggested_reason, suggested_at
)
INSERT INTO asset_condition_events (asset_id, event_type, state_before, state_after, note, actor_user_id, occurred_at)
SELECT asset_id, 'SUGGESTED', NULL, suggested_state, suggested_reason, NULL, suggested_at
  FROM inserted;
