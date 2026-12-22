# PostgreSQL administrator queries

These examples use PostgreSQL 16, `psql` and the schema through V76 (§13 was run against V74 and again against V75 on 2026-12-19, and against V76 on 2026-12-20; V74–V76 change no earlier block, none of which reads a form filing or a stage photograph; the bulk blocks in §4–§9 were run against a V69 database on 2026-12-13, §10–§11 against V70 the same day and §12 against V71 on 2026-12-14, each inside a transaction that was rolled back; V70 changes nothing §4–§9 read or write, and V71 only widens the need-event types §6 writes; V72 only widens the `body_shape` CHECKs of
`outbound_actions` and `need_action_requests`, which no block reads or writes — §12 never selects a
request's body, shape or answers (a choice answer in `need_action_requests.answers` is
`{"label", "value"}` since 2026-12-22 and a plain string before); V73 only adds `idx_log_sheets_created_at`, which changes no block's result —
the rounds-raised-from-an-alarm block still reads `idx_log_sheets_source_alarm` first, re-run on
2026-12-17 against V73). See [schema.md](schema.md) for tables, timestamps and frozen form definitions and [reports.md](reports.md) for report clocks. Direct SQL bypasses application role and unit scoping. Use a read-only reporting account, restrict results to authorized units and protect CSVs containing personnel data.

## Set the inputs

Replace the sample values in the psql session. Timestamps use epoch milliseconds. The interval covers the last three calendar months up to report time. For a unit report apply `s.operational_unit_id = ...` in the base query.

```sql
\set ON_ERROR_STOP on
\set asset_id 42
\set field_key temperature
\set user_id 7
SET TIME ZONE 'Asia/Tehran';
```

## 1. List assets and parameter keys actually issued for an asset

```sql
SELECT a.id, a.asset_code, a.asset_name, a.class_id, a.active, a.field_source
FROM asset_entries a WHERE a.id = :'asset_id'::bigint;

SELECT DISTINCT f->>'key' AS field_key, f->>'label' AS label,
       f->>'unit' AS unit, f->>'bindingId' AS binding_id
FROM log_sheet_entries e JOIN log_sheets s ON s.id = e.log_sheet_id
CROSS JOIN LATERAL jsonb_array_elements(
    (s.entry_schema->'definitions')->((s.entry_schema->'byAsset'->>e.asset_id::text)::int)
) AS fields(f)
WHERE e.asset_id = :'asset_id'::bigint AND s.entry_schema->>'version' = '1'
ORDER BY field_key, unit, binding_id;
```

The second query lists the issued definition even for unanswered parameters. The raw report below includes older records without a V38 dictionary. Current class parameters alone omit equipment exceptions and template selections.

## 2. Raw readings, three-month mean and CSV export

The session view selects one asset and field key. It follows the current chart clock, using completion time with final submission time as fallback. Each row is the current answer for one asset entry on one sheet. Exclude voided sheets and drafts from the calculation.

```sql
CREATE OR REPLACE TEMP VIEW admin_asset_readings AS
SELECT e.id AS entry_id, s.id AS sheet_id, e.asset_id, s.template_name,
       to_timestamp(coalesce(s.completed_at,s.submitted_at)/1000.0) AS reading_time,
       e.filled_by_user_id, :'field_key'::text AS field_key,
       e.form_data->>:'field_key' AS raw_value, f->>'bindingId' AS binding_id,
       f->>'unit' AS unit, f->>'dataType' AS data_type,
       CASE WHEN trim(v.answer) ~ '^[+-]?([0-9]+([.][0-9]*)?|[.][0-9]+)([eE][+-]?[0-9]+)?$'
                 AND pg_input_is_valid(trim(v.answer), 'numeric')
            THEN trim(v.answer)::numeric END AS number_value
FROM log_sheet_entries e JOIN log_sheets s ON s.id = e.log_sheet_id
-- A calculated parameter (roadmap §64) stores {"type":"calculated","value":"0.85","state":"OK"}:
-- its number is `value`; an UNAVAILABLE one has none and is no sample. Anything else is the text.
CROSS JOIN LATERAL (
    SELECT CASE WHEN e.form_data->:'field_key'->>'type' = 'calculated'
                THEN e.form_data->:'field_key'->>'value'
                ELSE e.form_data->>:'field_key' END AS answer
) v
LEFT JOIN LATERAL (
    SELECT fd AS f FROM jsonb_array_elements(
        (s.entry_schema->'definitions')->((s.entry_schema->'byAsset'->>e.asset_id::text)::int)
    ) AS defs(fd) WHERE fd->>'key' = :'field_key' AND s.entry_schema->>'version' = '1'
) issued ON true
WHERE e.asset_id = :'asset_id'::bigint AND e.form_data ? :'field_key'
  AND s.status IN ('SUBMITTED','APPROVED')
  AND coalesce(s.completed_at,s.submitted_at) >= extract(epoch FROM (now()-interval '3 months'))*1000
  AND coalesce(s.completed_at,s.submitted_at) < extract(epoch FROM now())*1000;

SELECT * FROM admin_asset_readings ORDER BY reading_time, entry_id;
SELECT binding_id, unit, count(number_value) AS samples, avg(number_value) AS mean_value,
       min(number_value) AS lowest, max(number_value) AS highest
FROM admin_asset_readings
WHERE binding_id IS NOT NULL AND lower(data_type) IN ('number','calculated') AND number_value IS NOT NULL
GROUP BY binding_id, unit ORDER BY binding_id, unit;
```

The mean is the arithmetic mean of comparable samples, including zero. A calculated parameter (roadmap §64) is read from its stamped `value` (run 2026-12-17 against V73: `15.45`, `0.85`); one that could not be computed has no `number_value` and is not a sample, and `raw_value` still shows the whole stored object. Inspect blank, nonnumeric or unidentified values in the detail output. Before combining legacy readings, verify the key, unit and measurement point against the snapshot and overrides for that sheet. A changed unit or recreated parameter can produce several groups for one key. Export the file on the administrator's workstation through psql.

```psql
\copy (SELECT * FROM admin_asset_readings ORDER BY reading_time, entry_id) TO 'asset-readings.csv' WITH (FORMAT csv, HEADER true, ENCODING 'UTF8')
```

## 3. Identify who completed the sheet and who recorded an asset entry

```sql
SELECT s.id, s.template_name, s.status, s.completed_at, s.submitted_at
FROM log_sheets s WHERE s.completed_by_user_id = :'user_id'::bigint
ORDER BY coalesce(s.completed_at,s.submitted_at) DESC NULLS LAST, s.id;

SELECT s.id AS sheet_id, s.status, e.asset_id, e.asset_name, e.entry_source,
       e.updated_at, v.key AS field_key, v.value AS answer
FROM log_sheet_entries e JOIN log_sheets s ON s.id=e.log_sheet_id
CROSS JOIN LATERAL jsonb_each(CASE WHEN jsonb_typeof(e.form_data)='object'
                                   THEN e.form_data ELSE '{}'::jsonb END) v
WHERE e.filled_by_user_id=:'user_id'::bigint
ORDER BY e.updated_at DESC NULLS LAST, e.id, v.key;

SELECT log_sheet_id, asset_id, recorded_at, superseded_at, form_data
FROM log_sheet_entry_revisions WHERE recorded_by_user_id=:'user_id'::bigint
ORDER BY recorded_at DESC NULLS LAST, id;
```

The second query returns the latest answer map attributed to the **asset entry's** recorder. That column cannot identify the last editor of each individual key. The third query returns superseded revisions. Sheet-level answers use `log_sheets.sheet_form_data` and `sheet_form_filled_by_user_id`.

## Bulk changes: the rules every block below follows

**Keep this file in step with the schema.** A change to a table or a workflow these blocks touch —
a column, a state, an event type, how a condition is suggested — updates this file in the same
change, and the block is run again against a disposable database ([AGENTS.md](../AGENTS.md) §7,
CLAUDE.md «The rule that keeps this useful»). A block that silently stops matching the application
is worse than none.

- **Back up first** (`pg_dump -Fc`, [backup.md](backup.md)) and know the real id of the
  administrator doing it: every block refuses to write when `actor_id` is not an active user.
- **Every block ends with `ROLLBACK`.** Read the counts it prints, check a sample inside the same
  transaction, and only then replace the last statement with `COMMIT`. After a serialization
  failure start again from the top.
- **Filters are psql variables, empty meaning "no filter"**: `from_date` and `to_date` are plant
  dates (`2026-11-01`), the range is **inclusive of both days** in Asia/Tehran and is read as a
  half-open interval of epoch milliseconds; `unit_id` and `asset_id` are ids. Each block prints what
  it is about to change before it changes it.
- **Direct SQL bypasses the application**: no audit log, no webhook, no unit scope. Record the time,
  actor, reason, filters and affected count in the maintenance record. Nothing here deletes a row.
- **After closing alarms or needs, run §8 in the same transaction.** The application recomputes an
  asset's condition (`asset_conditions`) whenever one of its alarms or needs changes; SQL does not,
  and without §8 the condition page, the asset register and the tablet's card keep saying خطر or
  تحت پایش about assets with nothing live on them.

## 4. Mark open NFC fault reports as reviewed

`REVIEWED` records that someone looked at the report; repairing the tag is separate. Filter by the
report's `created_at` and by its unit, or leave the filters empty for every open report.

```sql
\set actor_id 7
\set from_date ''
\set to_date ''
\set unit_id ''
BEGIN ISOLATION LEVEL REPEATABLE READ;
SELECT id, username, active FROM users WHERE id=:'actor_id'::bigint;
CREATE TEMP TABLE nfc_filter ON COMMIT DROP AS
SELECT (extract(epoch FROM nullif(:'from_date','')::date::timestamptz)*1000)::bigint AS from_ms,
       (extract(epoch FROM (nullif(:'to_date','')::date + 1)::timestamptz)*1000)::bigint AS to_ms,
       nullif(:'unit_id','')::bigint AS unit_id;
SELECT count(*) AS open_reports FROM nfc_fault_reports n, nfc_filter f
 WHERE n.status='OPEN' AND (f.from_ms IS NULL OR n.created_at >= f.from_ms) AND (f.to_ms IS NULL OR n.created_at < f.to_ms)
   AND (f.unit_id IS NULL OR n.operational_unit_id = f.unit_id);
WITH reviewed AS (
  UPDATE nfc_fault_reports n SET status='REVIEWED', reviewed_by_user_id=u.id,
         reviewed_at=floor(extract(epoch FROM statement_timestamp())*1000)::bigint
  FROM users u, nfc_filter f
  WHERE u.id=:'actor_id'::bigint AND u.active AND n.status='OPEN'
    AND (f.from_ms IS NULL OR n.created_at >= f.from_ms) AND (f.to_ms IS NULL OR n.created_at < f.to_ms)
    AND (f.unit_id IS NULL OR n.operational_unit_id = f.unit_id)
  RETURNING n.id
) SELECT count(*) AS reviewed_reports FROM reviewed;
ROLLBACK;
```

## 5. Close live alarms, all or by date range, unit or asset

Use this after the responsible person has decided how to resolve the alarms. Check the distribution
first. As in `AlarmService.close`, closing an `OPEN` alarm acknowledges it and closing an
`ACKNOWLEDGED` one keeps its acknowledgement; one `CLOSED` event per alarm is written as
`AlarmLifecycle` does. With reason `RESOLVED` the alarm's latest reading time is the baseline for new
evidence: evaluation stays on, and a qualifying new reading raises a fresh alarm. The date range is
on the alarm's `created_at` (when it was raised). Evaluation and webhook queues and closed history
are left alone; no webhook is sent for these closures. **Then run §8.** [Alarm lifecycle](alarms.md)

```sql
\set actor_id 7
\set close_note 'Reviewed during scheduled maintenance'
\set from_date ''
\set to_date ''
\set unit_id ''
\set asset_id ''
BEGIN ISOLATION LEVEL REPEATABLE READ;
SELECT id, username, active FROM users WHERE id=:'actor_id'::bigint;
CREATE TEMP TABLE alarm_filter ON COMMIT DROP AS
SELECT (extract(epoch FROM nullif(:'from_date','')::date::timestamptz)*1000)::bigint AS from_ms,
       (extract(epoch FROM (nullif(:'to_date','')::date + 1)::timestamptz)*1000)::bigint AS to_ms,
       nullif(:'unit_id','')::bigint AS unit_id, nullif(:'asset_id','')::bigint AS asset_id;
SELECT a.state, a.severity, count(*) FROM alarms a, alarm_filter f
 WHERE a.state IN ('OPEN','ACKNOWLEDGED')
   AND (f.from_ms IS NULL OR a.created_at >= f.from_ms) AND (f.to_ms IS NULL OR a.created_at < f.to_ms)
   AND (f.unit_id IS NULL OR a.operational_unit_id = f.unit_id) AND (f.asset_id IS NULL OR a.asset_id = f.asset_id)
 GROUP BY a.state, a.severity ORDER BY 1, 2;
WITH operator_input AS (
  SELECT u.id AS actor, floor(extract(epoch FROM statement_timestamp())*1000)::bigint AS ts,
         nullif(left(trim(:'close_note'), 980),'') AS note
  FROM users u WHERE u.id=:'actor_id'::bigint AND u.active
), closed AS (
  UPDATE alarms a SET state='CLOSED', close_reason='RESOLVED',
    acknowledged_at=CASE WHEN a.state='OPEN' THEN p.ts ELSE a.acknowledged_at END,
    acknowledged_by_user_id=CASE WHEN a.state='OPEN' THEN p.actor ELSE a.acknowledged_by_user_id END,
    closed_by_user_id=p.actor, closed_at=p.ts, close_comment=p.note,
    updated_at=p.ts, version=a.version+1
  FROM operator_input p, alarm_filter f
  WHERE p.note IS NOT NULL AND a.state IN ('OPEN','ACKNOWLEDGED')
    AND (f.from_ms IS NULL OR a.created_at >= f.from_ms) AND (f.to_ms IS NULL OR a.created_at < f.to_ms)
    AND (f.unit_id IS NULL OR a.operational_unit_id = f.unit_id) AND (f.asset_id IS NULL OR a.asset_id = f.asset_id)
  RETURNING a.id, a.closed_at, a.closed_by_user_id, a.close_comment
), events AS (
  INSERT INTO alarm_events(alarm_id, event_type, occurred_at, actor_user_id, comment)
  SELECT id, 'CLOSED', closed_at, closed_by_user_id, 'تعیین تکلیف شد — ' || close_comment FROM closed
  RETURNING alarm_id
) SELECT count(*) AS closures_recorded FROM events;
-- §8 here, before deciding between ROLLBACK and COMMIT.
ROLLBACK;
```

Tested 2026-12-13: 20 live alarms closed with 20 events; §8 then moved 17 asset conditions (16 to
`NORMAL`, one to `MONITORING` because of an urgent need). A range of `2026-11-11`–`2026-11-20`
matched an independent count of 18.

## 6. Close live maintenance needs, all or by date range, unit or state

The panel's «انجام شد» or «لغو» in bulk (`MaintenanceNeedService.transition`): `outcome` is `DONE`
or `CANCELLED` (anything else changes nothing), a note is required as it is in the panel, and each
need gets the event the panel writes (`DONE` or `CANCELLED`, with the state before). `only_state`
narrows to `OPEN` (nobody started) or `IN_PROGRESS`; the range is on `raised_at`; the unit is the
need's own unit. A need raised from an alarm is closed like any other; its alarm is not. **Then
run §8.**

```sql
\set actor_id 7
\set outcome 'CANCELLED'
\set close_note 'Closed in bulk after the maintenance review'
\set from_date ''
\set to_date ''
\set unit_id ''
\set only_state ''
BEGIN ISOLATION LEVEL REPEATABLE READ;
SELECT id, username, active FROM users WHERE id=:'actor_id'::bigint;
CREATE TEMP TABLE need_filter ON COMMIT DROP AS
SELECT (extract(epoch FROM nullif(:'from_date','')::date::timestamptz)*1000)::bigint AS from_ms,
       (extract(epoch FROM (nullif(:'to_date','')::date + 1)::timestamptz)*1000)::bigint AS to_ms,
       nullif(:'unit_id','')::bigint AS unit_id, nullif(:'only_state','') AS only_state,
       CASE WHEN :'outcome' IN ('DONE','CANCELLED') THEN :'outcome' END AS outcome;
SELECT n.state, n.priority, count(*) FROM asset_maintenance_needs n, need_filter f
 WHERE n.state IN ('OPEN','IN_PROGRESS') AND (f.only_state IS NULL OR n.state = f.only_state)
   AND (f.from_ms IS NULL OR n.raised_at >= f.from_ms) AND (f.to_ms IS NULL OR n.raised_at < f.to_ms)
   AND (f.unit_id IS NULL OR n.operational_unit_id = f.unit_id)
 GROUP BY n.state, n.priority ORDER BY 1, 2;
WITH operator_input AS (
  SELECT u.id AS actor, floor(extract(epoch FROM statement_timestamp())*1000)::bigint AS ts,
         nullif(left(trim(:'close_note'), 1000),'') AS note
  FROM users u WHERE u.id=:'actor_id'::bigint AND u.active
), closed AS (
  UPDATE asset_maintenance_needs n
     SET state=f.outcome, close_reason=f.outcome, close_note=p.note,
         closed_at=p.ts, closed_by_user_id=p.actor, updated_at=p.ts
    FROM operator_input p, need_filter f, asset_maintenance_needs before
   WHERE before.id = n.id AND p.note IS NOT NULL AND f.outcome IS NOT NULL
     AND n.state IN ('OPEN','IN_PROGRESS') AND (f.only_state IS NULL OR n.state = f.only_state)
     AND (f.from_ms IS NULL OR n.raised_at >= f.from_ms) AND (f.to_ms IS NULL OR n.raised_at < f.to_ms)
     AND (f.unit_id IS NULL OR n.operational_unit_id = f.unit_id)
  RETURNING n.id, before.state AS state_before, n.state, n.close_note, n.closed_by_user_id, n.closed_at
), events AS (
  INSERT INTO asset_maintenance_need_events (need_id, event_type, state_before, state_after, note, actor_user_id, occurred_at)
  SELECT id, state, state_before, state, close_note, closed_by_user_id, closed_at FROM closed
  RETURNING need_id
) SELECT count(*) AS needs_closed FROM events;
-- §8 here, before deciding between ROLLBACK and COMMIT.
ROLLBACK;
```

Tested 2026-12-13: 1,302 open needs cancelled with 1,302 events; §8 then returned 230 conditions
from `MONITORING` to `NORMAL`.

## 7. Reject pending asset status-change requests

Rejecting is the only bulk decision this file offers. **Approving moves the asset's status**
(`asset_entries.status`, a row of `asset_status_history`, and only for the asset's newest request —
`AssetStatusRequestService.decide`), which is a per-asset decision for the panel. A rejected request
changes nothing on the asset and can still be reopened in the panel. `source` is `LOG_SHEET` or
`MANUAL`; the range is on `requested_at`.

```sql
\set actor_id 7
\set decision_note 'Rejected in bulk: superseded by the plant survey'
\set from_date ''
\set to_date ''
\set source ''
BEGIN ISOLATION LEVEL REPEATABLE READ;
SELECT id, username, active FROM users WHERE id=:'actor_id'::bigint;
CREATE TEMP TABLE request_filter ON COMMIT DROP AS
SELECT (extract(epoch FROM nullif(:'from_date','')::date::timestamptz)*1000)::bigint AS from_ms,
       (extract(epoch FROM (nullif(:'to_date','')::date + 1)::timestamptz)*1000)::bigint AS to_ms,
       nullif(:'source','') AS source;
SELECT r.source, count(*) FROM asset_status_change_requests r, request_filter f
 WHERE r.status = 'PENDING' AND (f.source IS NULL OR r.source = f.source)
   AND (f.from_ms IS NULL OR r.requested_at >= f.from_ms) AND (f.to_ms IS NULL OR r.requested_at < f.to_ms)
 GROUP BY r.source ORDER BY 1;
WITH operator_input AS (
  SELECT u.id AS actor, floor(extract(epoch FROM statement_timestamp())*1000)::bigint AS ts,
         nullif(left(trim(:'decision_note'), 1000),'') AS note
  FROM users u WHERE u.id=:'actor_id'::bigint AND u.active
), rejected AS (
  UPDATE asset_status_change_requests r
     SET status='REJECTED', decided_by_user_id=p.actor, decided_at=p.ts, decision_note=p.note, updated_at=p.ts
    FROM operator_input p, request_filter f
   WHERE p.note IS NOT NULL AND r.status = 'PENDING' AND (f.source IS NULL OR r.source = f.source)
     AND (f.from_ms IS NULL OR r.requested_at >= f.from_ms) AND (f.to_ms IS NULL OR r.requested_at < f.to_ms)
  RETURNING r.id
) SELECT count(*) AS requests_rejected FROM rejected;
ROLLBACK;
```

## 8. Recompute every asset's suggested condition

`AssetConditionService.refresh` in SQL, and it must stay equal to it (`suggest`): a live `DANGER`
alarm → `DANGER` «آلارم خطر باز: …»; else a live `WARNING` alarm → `WARNING` «آلارم هشدار باز: …»; else a
live `HIGH` need → `MONITORING` «نیاز نگهداری با اولویت زیاد: …»; else `NORMAL` with no reason. Labels
are the parameter label (else its key), or the need type, each once, in the order the application
reads them, joined with «، » and cut to 500 characters with «…». An engineer's review is kept: the
effective state stays the reviewed one. A row is written only when the suggestion or its reason
changed, a new row only for an asset that is not `NORMAL`, and a `SUGGESTED` event only when the
state moved — the same rules as the Java. It is idempotent: on a consistent database it changes
nothing, which is how it was checked (247 rows, 0 changes, before §5 and §6 were run).

```sql
WITH live_alarm AS (
  SELECT asset_id, severity, COALESCE(field_label, field_key) AS label, min(id) AS first_id
  FROM alarms WHERE state <> 'CLOSED' AND severity IN ('DANGER','WARNING')
  GROUP BY asset_id, severity, COALESCE(field_label, field_key)
), by_alarm AS (
  SELECT asset_id,
         string_agg(label, '، ' ORDER BY first_id) FILTER (WHERE severity='DANGER')  AS danger,
         string_agg(label, '، ' ORDER BY first_id) FILTER (WHERE severity='WARNING') AS warning
  FROM live_alarm GROUP BY asset_id
), urgent_need AS (
  SELECT asset_id, need_type_label AS label, min(ARRAY[raised_at, id]) AS first_at
  FROM asset_maintenance_needs
  WHERE state IN ('OPEN','IN_PROGRESS') AND priority='HIGH'
  GROUP BY asset_id, need_type_label
), by_need AS (
  SELECT asset_id, string_agg(label, '، ' ORDER BY first_at) AS urgent FROM urgent_need GROUP BY asset_id
), candidate AS (
  SELECT asset_id FROM asset_conditions UNION SELECT asset_id FROM by_alarm UNION SELECT asset_id FROM by_need
), suggestion AS (
  SELECT c.asset_id,
         CASE WHEN a.danger IS NOT NULL THEN 'DANGER' WHEN a.warning IS NOT NULL THEN 'WARNING'
              WHEN n.urgent IS NOT NULL THEN 'MONITORING' ELSE 'NORMAL' END AS state,
         CASE WHEN a.danger IS NOT NULL THEN 'آلارم خطر باز: ' || a.danger
              WHEN a.warning IS NOT NULL THEN 'آلارم هشدار باز: ' || a.warning
              WHEN n.urgent IS NOT NULL THEN 'نیاز نگهداری با اولویت زیاد: ' || n.urgent END AS full_reason
  FROM candidate c LEFT JOIN by_alarm a USING (asset_id) LEFT JOIN by_need n USING (asset_id)
), stamped AS (
  SELECT asset_id, state,
         CASE WHEN full_reason IS NULL OR char_length(full_reason) <= 500 THEN full_reason
              ELSE left(full_reason, 499) || '…' END AS reason,
         floor(extract(epoch FROM statement_timestamp()) * 1000)::bigint AS ts
  FROM suggestion
), before AS (
  SELECT asset_id, suggested_state FROM asset_conditions
), updated AS (
  UPDATE asset_conditions c
     SET suggested_state = s.state, suggested_reason = s.reason, suggested_at = s.ts,
         effective_state = COALESCE(c.reviewed_state, s.state), updated_at = s.ts
    FROM stamped s, before b
   WHERE c.asset_id = s.asset_id AND b.asset_id = s.asset_id
     AND (c.suggested_state <> s.state OR c.suggested_reason IS DISTINCT FROM s.reason)
  RETURNING c.asset_id, b.suggested_state AS state_before, s.state, s.reason, s.ts
), inserted AS (
  INSERT INTO asset_conditions (asset_id, suggested_state, suggested_reason, suggested_at, effective_state, updated_at)
  SELECT s.asset_id, s.state, s.reason, s.ts, s.state, s.ts FROM stamped s
   WHERE s.state <> 'NORMAL' AND NOT EXISTS (SELECT 1 FROM before b WHERE b.asset_id = s.asset_id)
  ON CONFLICT (asset_id) DO NOTHING
  RETURNING asset_id, NULL::varchar AS state_before, suggested_state AS state, suggested_reason AS reason, suggested_at AS ts
), events AS (
  INSERT INTO asset_condition_events (asset_id, event_type, state_before, state_after, note, actor_user_id, occurred_at)
  SELECT asset_id, 'SUGGESTED', state_before, state, reason, NULL, ts
    FROM (SELECT * FROM updated UNION ALL SELECT * FROM inserted) moved
   WHERE state_before IS DISTINCT FROM state
  RETURNING asset_id
)
SELECT (SELECT count(*) FROM updated) AS rows_updated, (SELECT count(*) FROM inserted) AS rows_inserted,
       (SELECT count(*) FROM events) AS state_changes;
```

## 9. What is still open, per unit (read only)

The «کارهای مانده» and alarm tiles of the landing dashboard as one table, for every unit at once —
the starting point for deciding which of §4–§7 to run.

```sql
SELECT u.code AS unit, w.what, w.count
FROM (
  SELECT operational_unit_id AS unit_id, 'alarm ' || state || ' ' || severity AS what, count(*) AS count
    FROM alarms WHERE state IN ('OPEN','ACKNOWLEDGED') GROUP BY 1, 2
  UNION ALL
  SELECT operational_unit_id, 'need ' || state || ' ' || priority, count(*)
    FROM asset_maintenance_needs WHERE state IN ('OPEN','IN_PROGRESS') GROUP BY 1, 2
  UNION ALL
  SELECT operational_unit_id, 'log sheet SUBMITTED (awaiting approval)', count(*)
    FROM log_sheets WHERE status = 'SUBMITTED' GROUP BY 1, 2
  UNION ALL
  SELECT operational_unit_id, 'nfc fault OPEN', count(*)
    FROM nfc_fault_reports WHERE status = 'OPEN' GROUP BY 1, 2
) w
LEFT JOIN operational_units u ON u.id = w.unit_id
ORDER BY u.code NULLS FIRST, w.what;
SELECT 'pending status requests' AS what, count(*) FROM asset_status_change_requests WHERE status = 'PENDING';
```

Approving a backlog of submitted log sheets is deliberately not here: an approval writes the
sheet's action log and may be withdrawn only by an administrator (V8), and the panel's approval is
the record a supervisor is accountable for. Use the list filtered to «تکمیل‌شده».

## 10. Rounds raised from alarms (read only)

The custom rounds made with «صدور لاگ‌شیت برای این تجهیز» (V70), with the alarm they answer — what
the alarm page's card shows, for every alarm at once and without its viewer's unit scope. A round
made before V70, or made any other way, has no `source_alarm_id` and is not here.

```sql
\set from_date ''
\set to_date ''
SELECT ls.source_alarm_id AS alarm_id, a.state AS alarm_state, a.asset_name, a.field_label,
       ls.id AS log_sheet_id, ls.template_name, ls.status, u.code AS unit,
       to_timestamp(ls.created_at / 1000.0) AT TIME ZONE 'Asia/Tehran' AS raised_at
FROM log_sheets ls
JOIN alarms a ON a.id = ls.source_alarm_id
LEFT JOIN operational_units u ON u.id = ls.operational_unit_id
WHERE ls.source_alarm_id IS NOT NULL
  AND (nullif(:'from_date','') IS NULL
       OR ls.created_at >= (extract(epoch FROM (nullif(:'from_date','')::date)::timestamptz) * 1000)::bigint)
  AND (nullif(:'to_date','') IS NULL
       OR ls.created_at <  (extract(epoch FROM (nullif(:'to_date','')::date + 1)::timestamptz) * 1000)::bigint)
ORDER BY ls.source_alarm_id DESC, ls.id DESC;
```

It reads `idx_log_sheets_source_alarm`. The range is on the round's `created_at`, inclusive of both
plant dates like §5 (run with `SET timezone = 'Asia/Tehran'` so a date is a plant date).

Tested 2026-12-13 against V70 with a round linked to alarm 26: listed with and without a range of
that day.

## 11. Webhook deliveries: what failed, and sending it again

What «ارسال‌های وب‌هوک» shows, per receiver and state, and the same requeue as «ارسال دوبارهٔ همهٔ
ناموفق‌ها» (V70) for when the panel cannot be used — after a receiver's outage longer than the
attempts in force (`alarm.webhook.max_attempts`, empty = `app.alarm.webhook.max-attempts`). As in
`AlarmWebhookDispatcher.retry`, only a `FAILED` row whose receiver still exists is requeued, with its
attempts reset; the running application sends it within `app.alarm.webhook.poll-ms` (15 s), the
same bytes and `X-Event-Id` as before, so a receiver that already took it deduplicates it. A
`DELIVERED` row is never resent. The payload is not selected: it carries supervisors' phone numbers.

```sql
\set endpoint_id ''
SELECT coalesce(e.name, d.endpoint_name, '—') AS receiver, d.state, count(*) AS deliveries,
       max(d.attempts) AS max_attempts, to_timestamp(max(d.created_at) / 1000.0) AS newest
FROM alarm_webhook_deliveries d
LEFT JOIN alarm_webhook_endpoints e ON e.id = d.endpoint_id
GROUP BY 1, 2 ORDER BY 1, 2;
SELECT value AS attempts_setting FROM app_settings WHERE setting_key = 'alarm.webhook.max_attempts';

BEGIN;
SELECT d.id, d.endpoint_name, d.event_type, d.alarm_id, d.attempts, d.last_error
  FROM alarm_webhook_deliveries d JOIN alarm_webhook_endpoints e ON e.id = d.endpoint_id
 WHERE d.state = 'FAILED' AND (nullif(:'endpoint_id','') IS NULL OR d.endpoint_id = nullif(:'endpoint_id','')::bigint)
 ORDER BY d.id;
WITH requeued AS (
  UPDATE alarm_webhook_deliveries d
     SET state = 'PENDING', attempts = 0,
         next_attempt_at = floor(extract(epoch FROM statement_timestamp()) * 1000)::bigint
    FROM alarm_webhook_endpoints e
   WHERE e.id = d.endpoint_id AND d.state = 'FAILED'
     AND (nullif(:'endpoint_id','') IS NULL OR d.endpoint_id = nullif(:'endpoint_id','')::bigint)
  RETURNING d.id
) SELECT count(*) AS requeued FROM requeued;
ROLLBACK;
```

Tested 2026-12-13 against V70 with three rows: a failed one whose receiver exists (requeued, attempts
0), a failed one whose receiver was deleted (left `FAILED`) and a delivered one (untouched).

A paused receiver's requeued rows wait, unattempted, until it is switched back on (only active
receivers are claimed). To give up on rows instead, leave them `FAILED`: nothing ever deletes them.

For each new example document the time source, eligible states, access scope and effect of retries. After a schema or workflow change run the example against disposable PostgreSQL data.

## 12. Requests to other systems: what failed, and sending it again

What «درخواست‌های ارسالی» shows (V71), per target and state, and the same requeue as «ارسال دوبارهٔ
همهٔ ناموفق‌ها» for when the panel cannot be used — after a target's outage longer than the attempts
in force (`alarm.webhook.max_attempts`, shared with alarm receivers). As in
`NeedActionRequestService.resend`, only a `FAILED` row whose target still exists is requeued, with
its attempts reset, and only when no other open request of the same exclusive button holds the need
(the unique index `ux_need_action_requests_open` would refuse it anyway). The running application
sends it within `app.alarm.webhook.poll-ms` (15 s) with the same bytes and the same `X-Event-Id`, so
a target that already took it can deduplicate it. A `REJECTED` row is not requeued here: the target
refused it, and a person should read why first. The body is not selected: it may carry personnel
codes and the person's answers.

The panel writes an `ACTION_RESENT` event on the need's timeline for each resend; the block writes
the same event, attributed to `actor_id`, so the need's page still says what happened. An inactive or
unknown `actor_id` requeues nothing.

```sql
\set actor_id 7
\set target_id ''
SELECT coalesce(t.name, r.target_name) AS target, r.state, count(*) AS requests,
       max(r.attempts) AS max_attempts, to_timestamp(max(r.requested_at) / 1000.0) AS newest
FROM need_action_requests r
LEFT JOIN outbound_targets t ON t.id = r.target_id
GROUP BY 1, 2 ORDER BY 1, 2;

BEGIN ISOLATION LEVEL REPEATABLE READ;
SELECT id, username, active FROM users WHERE id=:'actor_id'::bigint;
SELECT r.id, r.need_id, r.action_label, r.target_name, r.attempts, r.last_status_code, r.last_error
  FROM need_action_requests r JOIN outbound_targets t ON t.id = r.target_id
 WHERE r.state = 'FAILED' AND (nullif(:'target_id','') IS NULL OR r.target_id = nullif(:'target_id','')::bigint)
 ORDER BY r.requested_at, r.id;
WITH operator_input AS (
  SELECT u.id AS actor, floor(extract(epoch FROM statement_timestamp())*1000)::bigint AS ts
  FROM users u WHERE u.id=:'actor_id'::bigint AND u.active
), requeued AS (
  UPDATE need_action_requests r
     SET state='QUEUED', attempts=0, last_error=NULL, next_attempt_at=p.ts, updated_at=p.ts
    FROM operator_input p, outbound_targets t
   WHERE t.id = r.target_id AND r.state = 'FAILED'
     AND (nullif(:'target_id','') IS NULL OR r.target_id = nullif(:'target_id','')::bigint)
     AND NOT (r.exclusive AND EXISTS (
           SELECT 1 FROM need_action_requests o
            WHERE o.action_id = r.action_id AND o.need_id = r.need_id AND o.id <> r.id AND o.exclusive
              AND o.state IN ('QUEUED','SENT','ACCEPTED')))
  RETURNING r.id, r.need_id, r.action_label, r.target_name, p.actor, p.ts
), events AS (
  INSERT INTO asset_maintenance_need_events (need_id, event_type, state_before, state_after, note, actor_user_id, occurred_at)
  SELECT q.need_id, 'ACTION_RESENT', n.state, n.state,
         q.action_label || ' → ' || q.target_name || ' (درخواست ' || left(q.id::text, 8) || '، با SQL)',
         q.actor, q.ts
    FROM requeued q JOIN asset_maintenance_needs n ON n.id = q.need_id
  RETURNING need_id
) SELECT (SELECT count(*) FROM requeued) AS requeued, (SELECT count(*) FROM events) AS timeline_events;
ROLLBACK;
```

Tested 2026-12-14 against V71 with the one live request (button «صدور درخواست کار», need 1302,
ACCEPTED as WO-501), forced to `FAILED` inside the transaction: 1 row requeued to `QUEUED` with its
attempts reset and 1 `ACTION_RESENT` event; with a second, `ACCEPTED` request of the same exclusive
button added on the same need inside the transaction, 0 requeued and 0 events. Both rolled back; the
request was still `ACCEPTED` afterwards.

A paused target's requeued rows wait, unattempted, until it is switched back on (only active targets
are claimed). Nothing here deletes a request, and nothing here touches the need's state: a request
never moves a need, by the panel or by SQL.

Closing needs with §6 does not withdraw their requests: a work order already accepted by the CMMS
is the CMMS's to cancel, and the request keeps its state. To list what is still open there for the
needs §6 closed, read `need_action_requests` where `state IN ('QUEUED','SENT','ACCEPTED')` joined to
the closed needs.

## 13. Forms waiting for approval, and one number's lookups and uses (read only)

What «در انتظار تأیید» lists (V74), per form and unit, and for one looked-up number what the
tablet would answer now, how often it was looked up and the uses recorded on it with each stage's
values and photographs (V75) — for an
investigation («who checked this permit, and when did the work start?») when the panel cannot be
used. `verdict_now` repeats `FormVerificationService.verdictOf` and must stay equal to it. The
window is half-open (from inclusive, until exclusive) and judged on the database clock here, the
server's in the application. The typed or scanned text of a lookup is never stored, so a lookup is
known only by the filing it matched; a lookup of an unknown number has `form_submission_id` null.

Set `form_code` and `number` first (`\set form_code 'HW-01'`, `\set number 'HW-1403/0012'`). The
`regexp_replace` folds separators and case only; for a number typed with Persian digits, set
`number` with ASCII digits.

```sql
BEGIN;
-- What is waiting for approval, per form and unit, oldest first.
SELECT d.code AS form_code, s.subject_unit_id AS unit_id, count(*) AS awaiting,
       to_timestamp(min(s.submitted_at) / 1000.0) AS oldest_submitted
  FROM form_submissions s JOIN form_definitions d ON d.id = s.form_definition_id
 WHERE s.status = 'SUBMITTED' AND s.approval_policy = 'REQUIRED'
 GROUP BY d.code, s.subject_unit_id
 ORDER BY oldest_submitted;

-- One number: the filing, its verdict now as FormVerificationService.verdictOf judges it, its
-- lookups and its uses. The number is folded as VerificationNumbers.key folds it — for a number
-- with no Persian or Arabic digit, letters and digits only, upper-cased.
WITH input AS (SELECT :'form_code'::text AS form_code,
                      upper(regexp_replace(:'number', '[\s\-_/.:]', '', 'g')) AS number_key),
     filing AS (
  SELECT s.* FROM form_submissions s JOIN form_definitions d ON d.id = s.form_definition_id, input i
   WHERE lower(d.code) = lower(i.form_code) AND s.verification_key = i.number_key)
SELECT f.id, f.verification_number, f.status, f.approval_policy,
       CASE WHEN f.status = 'VOIDED' THEN 'REVOKED'
            WHEN f.status = 'DRAFT' THEN 'UNDER_REVISION'
            WHEN f.status <> 'APPROVED' THEN 'PENDING_APPROVAL'
            WHEN f.verification_closed_at IS NOT NULL THEN 'CLOSED'          -- V75: a closing stage
            WHEN f.verification_valid_from IS NOT NULL
                 AND extract(epoch FROM now()) * 1000 < f.verification_valid_from THEN 'NOT_YET_VALID'
            WHEN f.verification_valid_until IS NOT NULL
                 AND extract(epoch FROM now()) * 1000 >= f.verification_valid_until THEN 'EXPIRED'
            ELSE 'VALID' END AS verdict_now,
       to_timestamp(f.verification_valid_from / 1000.0) AS valid_from,
       to_timestamp(f.verification_valid_until / 1000.0) AS valid_until,
       to_timestamp(f.verification_closed_at / 1000.0) AS closed_at,
       (SELECT count(*) FROM form_verification_checks c WHERE c.form_submission_id = f.id) AS lookups,
       (SELECT string_agg(c.verdict || '×' || c.n, ', ' ORDER BY c.verdict)
          FROM (SELECT verdict, count(*) n FROM form_verification_checks
                 WHERE form_submission_id = f.id GROUP BY verdict) c) AS lookups_by_verdict
  FROM filing f;

-- Its uses: the stage, its values by field label (as the stage stood when it was recorded, from
-- stage_fields — never today's card) and how many photographs it claimed.
SELECT u.used_at, to_timestamp(u.used_at / 1000.0) AS used_at_time, u.used_by_name, u.action_label, u.note,
       (SELECT string_agg(fl->>'label' || ': ' || coalesce(u.stage_values->>(fl->>'key'), '—'), ' | ' ORDER BY ord)
          FROM jsonb_array_elements(u.stage_fields) WITH ORDINALITY AS t(fl, ord)
         WHERE fl->>'type' <> 'image') AS stage_values,
       (SELECT count(*) FROM attachments a WHERE a.verification_use_id = u.id) AS photos
  FROM form_verification_uses u
  JOIN form_submissions s ON s.id = u.form_submission_id
  JOIN form_definitions d ON d.id = s.form_definition_id
 WHERE lower(d.code) = lower(:'form_code')
   AND s.verification_key = upper(regexp_replace(:'number', '[\s\-_/.:]', '', 'g'))
 ORDER BY u.used_at DESC, u.id DESC
 LIMIT 50;
ROLLBACK;
```

Tested again 2026-12-20 against V76 (which adds two `form_definitions` booleans §13 does not read):
the same answers as below for filing 147108. A stage value of the types added that day — a
reference-list choice, an asset — prints as its stored JSON (`{code, label, state}`,
`AssetValues.resolved`), and a file field (photograph, video, sound, signature) as the list of its
attachment ids; the last column counts the claimed files of every kind. Rolled back.

Tested again 2026-12-19 against V75 with the stages' live permit (filing 147108, «HW-7003»):
`verdict_now` `CLOSED` with `closed_at`, `CLOSED`×16 and `VALID`×2 lookups (the timing run looked
it up after it closed), three uses — «شروع کار» (the start time in epoch ms, «وضعیت محل: عادی», one
photograph), «تست گاز مجدد» («LEL %: 2.5»)
and «پایان کار» («محل تمیز و ایمن شد: true»). A datetime value is shown as epoch ms here; wrap it in
`to_timestamp(… / 1000.0)` when reading one field. Rolled back.

Tested 2026-12-19 against V74 with the live check's permit (filing 147105, number «HW-…/۱۲»,
approved, one use «شروع کار», then voided): `verdict_now` `REVOKED`, 28 lookups
(`PENDING_APPROVAL`×1, `REVOKED`×1, `VALID`×26), one use at server time; the first block, with the
filing set back to `SUBMITTED` inside the transaction, listed it as one awaiting in unit 1, read
from `idx_form_submissions_awaiting_approval` (an index-only scan). Rolled back; the filing was
still `VOIDED` afterwards.

Nothing here approves, voids or records anything: approval, revocation and a use each go through
the application, which applies the four-eyes rule, the reason and the row lock (forms.md
«Approval policy»).

