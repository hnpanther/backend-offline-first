# PostgreSQL administrator queries

**Two kinds of block.** Read-only questions: §1–§3, §9–§11, §13 and **[§14, twenty-one reports the panel
does not have](#14-reports-the-panel-does-not-have-read-only)**, each with filters. Bulk maintenance
that writes: §4–§8 and parts of §11–§12, each ending in `ROLLBACK` until you decide otherwise.

These examples use PostgreSQL 16 or newer and the schema through V84. §4–§9 were run against V69 on
2026-12-13, §10–§11 against V70 the same day, §12 against V71 on 2026-12-14, §13 against V74, V75 and
V76 on 2026-12-19 and 20, §14 against V76 and its 14.21 against V77 on 2026-12-22, each inside a transaction that was rolled
back. No migration since a block was run changes what that block reads or writes: V70 and V72–V73 add
columns, wider CHECKs and an index none of them uses differently, V71 only widens the need-event types
§6 writes, V74–V76 touch form filings, which only §13 and §14 read, V77 adds a table only §14.21 reads, V78 adds tables no block reads, and V79 adds the excuse and acceptance columns that 14.1, 14.2 and 14.16 now show
(run again against V79 on 2026-12-24). V80 adds a table no block reads and `asset_entries.search_text`, a generated column no block may write.
V81 adds a table no block reads. V82 adds `users.email` and `users.otp_enabled`: do not switch the tick on in SQL, where
nothing keeps one administrator without a code. V83 adds only settings and permission rows; no block reads them. V84 adds the
event type `ALARM_REPEATED` to §11's log, which prints whatever type a row holds, and lets `unit_supervisors.is_primary` be true
for several people of a unit; no block reads that column. V85 adds the table §13b reads. V86 changes no block, but two things for whoever
writes SQL by hand: **a `DELETE` on `log_sheets` or on a submitted filing is refused** unless the transaction says
`SET LOCAL app.record_purge = 'on'` ([schema.md](schema.md#record-delete-guard)); void in the panel instead. And `otp_settings.enabled` is now `scope`.
V87 adds the table §9b reads and one column no block uses. A rejected reading leaves `log_sheet_entries`, so every block here already counts it as not read. V88 changes permission rows only. V89 renames
`need_action_requests` to `outbound_requests` and lets a request belong to a form, a round, one of its assets or an asset: §12 and
report 14.10 read the new name. V90 adds four columns to `outbound_requests`. §12 changes none of them: a request it requeues after its
system moved to another server fails again with that reason, and is sent there from the panel («فرستادن به نشانی جدید»).

**A report that users should run themselves** belongs in «گزارش‌های سفارشی» ([sql-reports.md](sql-reports.md)), over views that
already hold the unit limit, rather than here.

See [schema.md](schema.md) for tables, timestamps and frozen form definitions and [reports.md](reports.md) for report clocks. Direct SQL bypasses application role and unit scoping. Use a read-only reporting account, restrict results to authorized units and protect CSVs containing personnel data.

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
   AND (f.unit_id IS NULL OR EXISTS (SELECT 1 FROM maintenance_need_units nu
                                            WHERE nu.need_id = n.id AND nu.unit_id = f.unit_id AND nu.role = 'OWNER'))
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
     AND (f.unit_id IS NULL OR EXISTS (SELECT 1 FROM maintenance_need_units nu
                                            WHERE nu.need_id = n.id AND nu.unit_id = f.unit_id AND nu.role = 'OWNER'))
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
  SELECT nu.unit_id, 'need ' || n.state || ' ' || n.priority, count(*)
    FROM asset_maintenance_needs n LEFT JOIN maintenance_need_units nu ON nu.need_id = n.id AND nu.role = 'OWNER'
   WHERE n.state IN ('OPEN','IN_PROGRESS') GROUP BY 1, 2
  UNION ALL
  SELECT subject_unit_id, 'form filing awaiting its equipment', count(*)
    FROM form_submissions WHERE awaiting_asset AND status IN ('SUBMITTED','APPROVED') GROUP BY 1, 2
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

## 9b. Readings a supervisor replaced, corrected or rejected (read only)

Tested 2026-12-31 against V87. One row per decision, newest first. `old_values` is what stood before; it is empty when the
asset had no reading. The reading that stands today is `log_sheet_entries.form_data`.

```sql
\set from_date ''
\set to_date ''
SELECT d.id, d.log_sheet_id, s.template_name, e.asset_name, d.kind,
       to_timestamp(d.decided_at / 1000.0) AT TIME ZONE 'Asia/Tehran' AS decided_at,
       by_user.full_name AS decided_by, d.reason,
       was_by.full_name AS old_reading_by, r.form_data AS old_values, e.form_data AS values_now
FROM log_sheet_reading_decisions d
JOIN log_sheets s ON s.id = d.log_sheet_id
JOIN log_sheet_entries e ON e.id = d.log_sheet_entry_id
JOIN users by_user ON by_user.id = d.decided_by_user_id
LEFT JOIN log_sheet_entry_revisions r ON r.id = d.removed_revision_id
LEFT JOIN users was_by ON was_by.id = r.recorded_by_user_id
WHERE (nullif(:'from_date','') IS NULL
       OR d.decided_at >= (extract(epoch FROM (nullif(:'from_date','')::date)::timestamptz) * 1000)::bigint)
  AND (nullif(:'to_date','') IS NULL
       OR d.decided_at < (extract(epoch FROM (nullif(:'to_date','')::date + 1)::timestamptz) * 1000)::bigint)
ORDER BY d.id DESC
LIMIT 500;
```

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
`OutboundRequestService.resend`, only a `FAILED` row whose target still exists is requeued, with
its attempts reset, only while its record is open (a live need, a submitted or approved form, a finished round, an active
asset), and only when no other open request of the same exclusive button holds the record
(the unique index `ux_outbound_requests_open` would refuse it anyway). The running application
sends it within `app.alarm.webhook.poll-ms` (15 s) with the same bytes and the same `X-Event-Id`, so
a target that already took it can deduplicate it. A `REJECTED` row is not requeued here: the target
refused it, and a person should read why first. The body is not selected: it may carry personnel
codes and the person's answers.

The panel writes one line on the record's history for each resend — `ACTION_RESENT` on a need, `EXTERNAL_REQUEST` on a
form or a round — and the block writes the same, attributed to `actor_id`, so the record's page still says what
happened. An asset outside a round has no history but its requests. An inactive or
unknown `actor_id` requeues nothing.

```sql
\set actor_id 7
\set target_id ''
SELECT coalesce(t.name, r.target_name) AS target, r.state, count(*) AS requests,
       max(r.attempts) AS max_attempts, to_timestamp(max(r.requested_at) / 1000.0) AS newest
FROM outbound_requests r
LEFT JOIN outbound_targets t ON t.id = r.target_id
GROUP BY 1, 2 ORDER BY 1, 2;

BEGIN ISOLATION LEVEL REPEATABLE READ;
SELECT id, username, active FROM users WHERE id=:'actor_id'::bigint;
SELECT r.id, r.subject, r.record_id, r.action_label, r.target_name, r.attempts, r.last_status_code, r.last_error
  FROM outbound_requests r JOIN outbound_targets t ON t.id = r.target_id
 WHERE r.state = 'FAILED' AND (nullif(:'target_id','') IS NULL OR r.target_id = nullif(:'target_id','')::bigint)
 ORDER BY r.requested_at, r.id;
WITH operator_input AS (
  SELECT u.id AS actor, floor(extract(epoch FROM statement_timestamp())*1000)::bigint AS ts
  FROM users u WHERE u.id=:'actor_id'::bigint AND u.active
), requeued AS (
  UPDATE outbound_requests r
     SET state='QUEUED', attempts=0, last_error=NULL, next_attempt_at=p.ts, updated_at=p.ts
    FROM operator_input p, outbound_targets t
   WHERE t.id = r.target_id AND r.state = 'FAILED'
     AND (nullif(:'target_id','') IS NULL OR r.target_id = nullif(:'target_id','')::bigint)
     AND CASE r.subject
           WHEN 'MAINTENANCE_NEED' THEN EXISTS (SELECT 1 FROM asset_maintenance_needs n
                                                 WHERE n.id = r.need_id AND n.state IN ('OPEN','IN_PROGRESS'))
           WHEN 'FORM_SUBMISSION' THEN EXISTS (SELECT 1 FROM form_submissions s
                                                WHERE s.id = r.form_submission_id AND s.status IN ('SUBMITTED','APPROVED'))
           WHEN 'ASSET' THEN EXISTS (SELECT 1 FROM asset_entries a WHERE a.id = r.asset_id AND a.active)
           ELSE EXISTS (SELECT 1 FROM log_sheets l WHERE l.id = r.log_sheet_id AND l.status IN ('SUBMITTED','APPROVED'))
         END
     AND NOT (r.exclusive AND EXISTS (
           SELECT 1 FROM outbound_requests o
            WHERE o.action_id = r.action_id AND o.record_id = r.record_id AND o.id <> r.id AND o.exclusive
              AND o.state IN ('QUEUED','SENT','ACCEPTED')))
  RETURNING r.id, r.need_id, r.form_submission_id, r.log_sheet_id, p.actor, p.ts,
            r.action_label || ' → ' || r.target_name || ' (درخواست ' || left(r.id::text, 8) || '، با SQL)' AS line
), needs AS (
  INSERT INTO asset_maintenance_need_events (need_id, event_type, state_before, state_after, note, actor_user_id, occurred_at)
  SELECT q.need_id, 'ACTION_RESENT', n.state, n.state, q.line, q.actor, q.ts
    FROM requeued q JOIN asset_maintenance_needs n ON n.id = q.need_id
  RETURNING 1
), forms AS (
  INSERT INTO form_submission_action_log (form_submission_id, action, source, actor_user_id, action_at, recorded_at, comment)
  SELECT q.form_submission_id, 'EXTERNAL_REQUEST', 'WEB', q.actor, q.ts, q.ts, 'دوباره در صف قرار گرفت: ' || q.line
    FROM requeued q WHERE q.form_submission_id IS NOT NULL
  RETURNING 1
), rounds AS (
  INSERT INTO log_sheet_action_log (log_sheet_id, action, source, actor_user_id, action_at, recorded_at, comment)
  SELECT q.log_sheet_id, 'EXTERNAL_REQUEST', 'WEB', q.actor, q.ts, q.ts, 'دوباره در صف قرار گرفت: ' || q.line
    FROM requeued q WHERE q.log_sheet_id IS NOT NULL
  RETURNING 1
) SELECT (SELECT count(*) FROM requeued) AS requeued,
         (SELECT count(*) FROM needs) + (SELECT count(*) FROM forms) + (SELECT count(*) FROM rounds) AS history_lines;
ROLLBACK;
```

Tested 2026-12-14 against V71 with the one live request (button «صدور درخواست کار», need 1302,
ACCEPTED as WO-501), forced to `FAILED` inside the transaction: 1 row requeued to `QUEUED` with its
attempts reset and 1 `ACTION_RESENT` event; with a second, `ACCEPTED` request of the same exclusive
button added on the same need inside the transaction, 0 requeued and 0 events. Both rolled back; the
request was still `ACCEPTED` afterwards.

A paused target's requeued rows wait, unattempted, until it is switched back on (only active targets
are claimed). Nothing here deletes a request, and nothing here touches the record's state: a request
never moves its record, by the panel or by SQL.

Closing needs with §6 does not withdraw their requests: a work order already accepted by the CMMS
is the CMMS's to cancel, and the request keeps its state. To list what is still open there for the
needs §6 closed, read `outbound_requests` where `state IN ('QUEUED','SENT','ACCEPTED')` joined to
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
       (SELECT string_agg(fl->>'label' || ': ' || (fl->>'severity'), ' | ' ORDER BY ord)
          FROM jsonb_array_elements(u.stage_fields) WITH ORDINALITY AS t(fl, ord)
         WHERE fl->>'severity' IN ('WARNING', 'DANGER')) AS out_of_limits,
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

Tested 2026-12-31 against V86 with the column `out_of_limits`: a gas test recorded in its danger band reads «LEL: DANGER», and a use
recorded before the limits existed reads empty.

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

## 13b. Drafts that were deleted, and the life of this database (read only)

Since V85 a deleted filing leaves one row: whose it was, its number, the tablet's key and the time. Its answers are gone. Only a draft can be
deleted, by its own author.

```sql
SELECT r.submission_id, u.username, coalesce(u.full_name, u.username) AS author, r.local_id,
       to_char(to_timestamp(r.removed_at / 1000.0) AT TIME ZONE 'Asia/Tehran', 'YYYY-MM-DD HH24:MI') AS removed_at
  FROM form_submission_removals r JOIN users u ON u.id = r.reporter_id
 ORDER BY r.removed_at DESC LIMIT 200;

-- Equal means the application has started since this database was restored, and has moved the ids.
SELECT database_life() = (SELECT value FROM app_settings WHERE setting_key = 'sync.database_life') AS ids_are_safe;
```

Tested 2026-12-31 on a new database at V85, the manual mark of `backup.md` included. V91 changed how far the ids move, not this check. After a restore the second query must answer `t`. If it answers `f`, the application has not been started on this database yet
([backup.md](backup.md#ids-after-restore)).

## 14. Reports the panel does not have (read only)

Questions a plant asks that no page answers ([reports.md](reports.md) lists the ones that have a
page). Every one reads only, and all of them share **one filter**, set once per session.

**How to use it.** Run the filter block below with your own values, then any report. Nothing here
uses a psql variable, so it works the same in psql, pgAdmin or DBeaver, as long as both blocks run in
the same connection. `NULL` means «no filter». Dates are plant dates (Asia/Tehran), both included. The
filter is a temporary table: it disappears with the connection, and a read-only account may create
it (it needs the `TEMP` privilege, which PostgreSQL grants by default).

```sql
SET TIME ZONE 'Asia/Tehran';
DROP TABLE IF EXISTS pg_temp.report_filter;
CREATE TEMP TABLE report_filter AS
WITH RECURSIVE input AS (
  SELECT current_date - 30    AS from_date,         -- first plant day, included: date '2026-11-01'
         current_date         AS to_date,           -- last plant day, included
         NULL::bigint         AS unit_id,           -- operational_units.id
         true                 AS with_child_units,  -- the units under it as well
         NULL::bigint         AS template_id,       -- log_sheet_templates.id
         NULL::bigint         AS form_id,           -- form_definitions.id
         NULL::bigint         AS class_id,          -- asset_classes.id
         NULL::bigint         AS asset_id,          -- asset_entries.id
         NULL::bigint         AS user_id,           -- users.id
         NULL::text           AS field_key          -- a parameter's key, e.g. 'Ampere'
), tree AS (
  SELECT unit_id AS id FROM input WHERE unit_id IS NOT NULL
  UNION
  SELECT u.id FROM operational_units u JOIN tree t ON u.parent_id = t.id, input i WHERE i.with_child_units
)
SELECT i.*,
       (extract(epoch FROM i.from_date::timestamptz) * 1000)::bigint     AS from_ms,
       (extract(epoch FROM (i.to_date + 1)::timestamptz) * 1000)::bigint AS until_ms,
       CASE WHEN i.unit_id IS NOT NULL THEN ARRAY(SELECT id FROM tree) END AS unit_ids
FROM input i;
SELECT from_date, to_date, unit_ids, template_id, form_id, class_id, asset_id, user_id, field_key
FROM report_filter;
```

To save a report as a file for Excel in psql, put these two lines before it and `\o` after it. The
first makes Excel read Persian correctly:

```text
\encoding UTF8
\pset format csv
\o report.csv
```

(In Excel use «Data → From Text/CSV» with UTF-8; a double-click does not.)

| Report | Question | Filters it uses |
|---|---|---|
| [14.1](#141-when-are-rounds-missed) | When are rounds missed? | from, to, unit, template |
| [14.2](#142-missed-rounds-that-hold-readings) | Missed rounds that hold readings | from, to, unit, template, person |
| [14.3](#143-one-line-per-operator) | One line per operator | from, to, unit, template, person |
| [14.4](#144-rounds-finished-too-fast-to-have-been-walked) | Rounds finished too fast to have been walked | from, to, unit, template, person |
| [14.5](#145-statistics-and-trend-of-a-parameter-across-assets) | Statistics and trend of a parameter across assets | from, to, unit, class, asset, parameter |
| [14.6](#146-the-assets-that-breach-most-often) | The assets that breach most often | from, to, unit, class, asset, parameter |
| [14.7](#147-readings-that-never-change) | Readings that never change | from, to, unit, class, asset, parameter |
| [14.8](#148-how-fast-are-alarms-answered) | How fast are alarms answered? | from, to, unit, class, asset, parameter |
| [14.9](#149-the-alarms-that-cause-most-of-the-work) | The alarms that cause most of the work | from, to, unit, class, parameter |
| [14.10](#1410-maintenance-needs-age-and-response) | Maintenance needs: age and response | from, to, unit, class, asset, form |
| [14.11](#1411-filings-per-form-unit-and-month) | Filings per form, unit and month | from, to, unit, form, person |
| [14.12](#1412-permits-that-expired-without-being-closed) | Permits that expired without being closed | from, to, unit, form |
| [14.13](#1413-what-the-photographs-weigh) | What the photographs weigh | from, to, unit |
| [14.14](#1414-how-late-do-rounds-arrive) | How late do rounds arrive? | from, to, unit, person |
| [14.15](#1415-tablets-with-work-not-yet-delivered-or-silent-for-a-week) | Tablets with work not yet delivered, or silent for a week | unit |
| [14.16](#1416-deliveries-that-did-not-count) | Deliveries that did not count | from, to, unit, template, person |
| [14.17](#1417-calls-of-the-integration-api) | Calls of the integration API | from, to |
| [14.18](#1418-who-changes-what-in-the-panel) | Who changes what in the panel | from, to, person |
| [14.19](#1419-accounts-roles-and-last-use) | Accounts, roles and last use | unit, person |
| [14.20](#1420-active-assets-no-round-has-carried) | Active assets no round has carried | from, unit, class |

**Clocks.** «Rounds» reports follow `created_at` (when the round was due to be walked), «Readings» and
14.3 the completion time with the submission time as fallback, alarms and needs the moment they were
raised, filings their submission.

**Cost.** Measured on 2026-12-22 with 22,000 rounds, 920,000 readings and 235,000 assets over eight
months: every report under a second except 14.3 (3 s), 14.7 (3 s), 14.20 (10 s) and 14.5 (7 s for one
class and one parameter, 19 s for everything). They run beside the application on the same server, so
start with a short period.

### 14.1 When are rounds missed?

Filters: from, to, unit, template.

Missed rounds by template, weekday and the hour they were raised. `/reports/compliance` says how many
a unit missed; this says whether it is always the 03:00 round on Fridays, which is a schedule or a
staffing question. `excused` is how many of the missed ones a supervisor approved a reason for (V79). Cancelled,
voided and open rounds are left out.

```sql
SELECT u.code AS unit, s.template_name,
       to_char(to_timestamp(s.created_at / 1000.0), 'ID') AS iso_weekday,  -- 1 Monday … 6 Saturday, 7 Sunday
       to_char(to_timestamp(s.created_at / 1000.0), 'HH24') AS raised_hour,
       count(*) AS rounds,
       count(*) FILTER (WHERE s.status IN ('SUBMITTED','APPROVED')) AS completed,
       count(*) FILTER (WHERE s.status = 'EXPIRED') AS missed,
       count(*) FILTER (WHERE s.status = 'EXPIRED' AND s.excuse_state = 'APPROVED') AS excused,
       round(100.0 * count(*) FILTER (WHERE s.status = 'EXPIRED') / count(*), 1) AS missed_percent
FROM report_filter f
JOIN log_sheets s ON s.created_at >= f.from_ms AND s.created_at < f.until_ms
LEFT JOIN operational_units u ON u.id = s.operational_unit_id
WHERE s.status IN ('SUBMITTED','APPROVED','EXPIRED')
  AND (f.unit_ids IS NULL OR s.operational_unit_id = ANY (f.unit_ids))
  AND (f.template_id IS NULL OR s.template_id = f.template_id)
GROUP BY u.code, s.template_name, iso_weekday, raised_hour
HAVING count(*) FILTER (WHERE s.status = 'EXPIRED') > 0
ORDER BY missed DESC, missed_percent DESC
LIMIT 100;
```

### 14.2 Missed rounds that hold readings

Filters: from, to, unit, template, person.

Rounds that expired although somebody had started them, with who saved the draft and how far they got.
The readings are on the round's page; an administrator can extend the deadline there.

```sql
SELECT s.id AS log_sheet_id, u.code AS unit, s.template_name, a.full_name AS assignee,
       to_timestamp(s.due_at / 1000.0) AS due, to_timestamp(s.draft_saved_at / 1000.0) AS last_draft,
       d.full_name AS draft_by, e.answered, e.assets, s.excuse_state
FROM report_filter f
JOIN log_sheets s ON s.created_at >= f.from_ms AND s.created_at < f.until_ms AND s.status = 'EXPIRED'
CROSS JOIN LATERAL (
  SELECT count(*) FILTER (WHERE x.max_severity IS NOT NULL) AS answered, count(*) AS assets
  FROM log_sheet_entries x WHERE x.log_sheet_id = s.id) e
LEFT JOIN operational_units u ON u.id = s.operational_unit_id
LEFT JOIN users a ON a.id = s.assignee_user_id
LEFT JOIN users d ON d.id = s.draft_saved_by_user_id
WHERE (f.unit_ids IS NULL OR s.operational_unit_id = ANY (f.unit_ids))
  AND (f.template_id IS NULL OR s.template_id = f.template_id)
  AND (f.user_id IS NULL OR f.user_id IN (s.assignee_user_id, s.draft_saved_by_user_id))
  AND e.answered > 0                          -- remove this line to list every missed round
ORDER BY s.due_at DESC, s.id DESC
LIMIT 200;
```

### 14.3 One line per operator

Filters: from, to, unit, template, person.

Rounds, days worked, readings, the share typed without scanning, readings outside their band and form
filings. `/reports/workforce` counts rounds only. Readings belong to whoever recorded them, rounds to
whoever completed them, so on a shared round the two differ. A form filing has no template: that
filter leaves the last column alone.

```sql
WITH rounds AS (
  SELECT s.completed_by_user_id AS user_id, count(*) AS rounds,
         count(*) FILTER (WHERE coalesce(s.completed_at, s.submitted_at) > s.due_at) AS late,
         count(DISTINCT (to_timestamp(coalesce(s.completed_at, s.submitted_at) / 1000.0))::date) AS days_worked
  FROM report_filter f JOIN log_sheets s
    ON coalesce(s.completed_at, s.submitted_at) >= f.from_ms AND coalesce(s.completed_at, s.submitted_at) < f.until_ms
  WHERE s.status IN ('SUBMITTED','APPROVED')
    AND (f.unit_ids IS NULL OR s.operational_unit_id = ANY (f.unit_ids))
    AND (f.template_id IS NULL OR s.template_id = f.template_id)
  GROUP BY 1
), readings AS (
  SELECT e.filled_by_user_id AS user_id, count(*) AS readings,
         count(*) FILTER (WHERE e.entry_source = 'PWA_MANUAL') AS typed_without_scan,
         count(*) FILTER (WHERE e.max_severity IN ('WARNING','DANGER')) AS with_breach
  FROM report_filter f
  JOIN log_sheets s
    ON coalesce(s.completed_at, s.submitted_at) >= f.from_ms AND coalesce(s.completed_at, s.submitted_at) < f.until_ms
  JOIN log_sheet_entries e ON e.log_sheet_id = s.id AND e.max_severity IS NOT NULL
  WHERE s.status IN ('SUBMITTED','APPROVED')
    AND (f.unit_ids IS NULL OR s.operational_unit_id = ANY (f.unit_ids))
    AND (f.template_id IS NULL OR s.template_id = f.template_id)
  GROUP BY 1
), filings AS (
  SELECT x.reported_by_user_id AS user_id, count(*) AS form_filings
  FROM report_filter f JOIN form_submissions x ON x.submitted_at >= f.from_ms AND x.submitted_at < f.until_ms
  WHERE x.status <> 'VOIDED'
    AND (f.unit_ids IS NULL OR x.reporter_unit_id = ANY (f.unit_ids))
  GROUP BY 1
)
SELECT p.id AS user_id, p.full_name, p.personnel_code, p.shift,
       coalesce(r.rounds, 0) AS rounds, coalesce(r.late, 0) AS late, r.days_worked,
       coalesce(g.readings, 0) AS readings,
       round(100.0 * g.typed_without_scan / nullif(g.readings, 0), 1) AS typed_percent,
       coalesce(g.with_breach, 0) AS with_breach, coalesce(x.form_filings, 0) AS form_filings
FROM users p
LEFT JOIN rounds r ON r.user_id = p.id
LEFT JOIN readings g ON g.user_id = p.id
LEFT JOIN filings x ON x.user_id = p.id
CROSS JOIN report_filter f
WHERE (f.user_id IS NULL OR p.id = f.user_id)
  AND (r.user_id IS NOT NULL OR g.user_id IS NOT NULL OR x.user_id IS NOT NULL)
ORDER BY rounds DESC, readings DESC;
```

### 14.4 Rounds finished too fast to have been walked

Filters: from, to, unit, template, person.

Seconds per answered asset, fastest first. The two limits (5 assets, 15 seconds) are in the query:
set them to what your plant's shortest honest round takes. It is a question to ask, not a proof: a
round whose readings were taken on paper and typed in afterwards looks the same.

```sql
SELECT s.id AS log_sheet_id, u.code AS unit, s.template_name, p.full_name AS completed_by, e.answered,
       round((s.completed_at - s.started_at) / 60000.0, 1) AS minutes,
       round((s.completed_at - s.started_at) / 1000.0 / e.answered, 1) AS seconds_per_asset,
       e.typed_without_scan, to_timestamp(s.completed_at / 1000.0) AS completed
FROM report_filter f
JOIN log_sheets s ON s.completed_at >= f.from_ms AND s.completed_at < f.until_ms
CROSS JOIN LATERAL (
  SELECT count(*) AS answered, count(*) FILTER (WHERE x.entry_source = 'PWA_MANUAL') AS typed_without_scan
  FROM log_sheet_entries x WHERE x.log_sheet_id = s.id AND x.max_severity IS NOT NULL) e
LEFT JOIN operational_units u ON u.id = s.operational_unit_id
LEFT JOIN users p ON p.id = s.completed_by_user_id
WHERE s.status IN ('SUBMITTED','APPROVED') AND s.completed_at >= s.started_at
  AND e.answered >= 5                                            -- short rounds prove nothing
  AND (s.completed_at - s.started_at) / 1000.0 / e.answered < 15  -- seconds per asset
  AND (f.unit_ids IS NULL OR s.operational_unit_id = ANY (f.unit_ids))
  AND (f.template_id IS NULL OR s.template_id = f.template_id)
  AND (f.user_id IS NULL OR s.completed_by_user_id = f.user_id)
ORDER BY seconds_per_asset, s.id DESC
LIMIT 200;
```

### 14.5 Statistics and trend of a parameter across assets

Filters: from, to, unit, class, asset, parameter.

Latest value, mean, range, deviation and the change per 30 days (a straight line fitted through the
readings), the fastest-moving first: the condition-monitoring list. The panel charts one asset at a
time. Set at least `class_id` or `field_key`; over everything it reads every answer of the period. The
mean of a parameter whose unit was changed mixes both units: compare `binding_id` in §2.

```sql
WITH samples AS (
  SELECT e.asset_id, k.key AS field_key, coalesce(s.completed_at, s.submitted_at) AS read_at,
         CASE WHEN pg_input_is_valid(btrim(v.answer), 'numeric') AND btrim(v.answer) !~* '^[+-]?(nan|inf)'
              THEN btrim(v.answer)::numeric END AS n
  FROM report_filter f
  JOIN asset_entries a ON (f.class_id IS NULL OR a.class_id = f.class_id) AND (f.asset_id IS NULL OR a.id = f.asset_id)
  JOIN log_sheet_entries e ON e.asset_id = a.id AND e.max_severity IS NOT NULL
  JOIN log_sheets s ON s.id = e.log_sheet_id AND s.status IN ('SUBMITTED','APPROVED')
   AND coalesce(s.completed_at, s.submitted_at) >= f.from_ms AND coalesce(s.completed_at, s.submitted_at) < f.until_ms
  CROSS JOIN LATERAL jsonb_each(e.form_data) k
  CROSS JOIN LATERAL (SELECT CASE WHEN jsonb_typeof(k.value) IN ('string','number') THEN k.value #>> '{}'
                                  WHEN k.value->>'type' = 'calculated' THEN k.value->>'value' END AS answer) v
  WHERE (f.unit_ids IS NULL OR s.operational_unit_id = ANY (f.unit_ids))
    AND (f.field_key IS NULL OR k.key = f.field_key)
)
SELECT a.asset_code, a.asset_name, m.field_key, count(*) AS samples,
       (array_agg(m.n ORDER BY m.read_at DESC))[1] AS latest,
       to_timestamp(max(m.read_at) / 1000.0) AS latest_at,
       round(avg(m.n), 3) AS mean, min(m.n) AS lowest, max(m.n) AS highest,
       round(stddev_samp(m.n), 3) AS deviation,
       round((regr_slope(m.n::float8, m.read_at / 86400000.0) * 30)::numeric, 3) AS change_per_30_days
FROM samples m JOIN asset_entries a ON a.id = m.asset_id
WHERE m.n IS NOT NULL
GROUP BY a.id, a.asset_code, a.asset_name, m.field_key
HAVING count(*) >= 3
ORDER BY abs(regr_slope(m.n::float8, m.read_at / 86400000.0) * 30) / nullif(abs(avg(m.n)), 0) DESC NULLS LAST
LIMIT 200;
```

### 14.6 The assets that breach most often

Filters: from, to, unit, class, asset, parameter.

`/reports/exceptions` lists every breach; this ranks the pairs of asset and parameter behind them and
says whether a maintenance need is open. `in_danger_readings` counts entries whose worst parameter was
in danger, which may be another parameter of the same entry.

```sql
SELECT a.asset_code, a.asset_name, a.criticality, b.field_key,
       count(*) AS breaches,
       count(*) FILTER (WHERE e.max_severity = 'DANGER') AS in_danger_readings,
       count(DISTINCT e.log_sheet_id) AS rounds,
       to_timestamp(min(coalesce(s.completed_at, s.submitted_at)) / 1000.0) AS first_breach,
       to_timestamp(max(coalesce(s.completed_at, s.submitted_at)) / 1000.0) AS last_breach,
       EXISTS (SELECT 1 FROM asset_maintenance_needs n
                WHERE n.asset_id = a.id AND n.state IN ('OPEN','IN_PROGRESS')) AS has_open_need
FROM report_filter f
JOIN log_sheets s
  ON coalesce(s.completed_at, s.submitted_at) >= f.from_ms AND coalesce(s.completed_at, s.submitted_at) < f.until_ms
JOIN log_sheet_entries e ON e.log_sheet_id = s.id AND e.max_severity IN ('WARNING','DANGER')
JOIN asset_entries a ON a.id = e.asset_id
CROSS JOIN LATERAL jsonb_array_elements_text(e.breached_fields) AS b(field_key)
WHERE s.status IN ('SUBMITTED','APPROVED')
  AND (f.unit_ids IS NULL OR s.operational_unit_id = ANY (f.unit_ids))
  AND (f.class_id IS NULL OR a.class_id = f.class_id)
  AND (f.asset_id IS NULL OR a.id = f.asset_id)
  AND (f.field_key IS NULL OR b.field_key = f.field_key)
GROUP BY a.id, b.field_key
ORDER BY breaches DESC, last_breach DESC
LIMIT 50;
```

### 14.7 Readings that never change

Filters: from, to, unit, class, asset, parameter.

A numeric parameter whose last 8 readings are identical: a stuck gauge, or a value copied from the
previous round. Several operators with the same value points at the gauge, one operator at the habit.
Zeros are skipped, because a stopped machine reads zero.

```sql
WITH samples AS (
  SELECT e.asset_id, k.key AS field_key, k.value #>> '{}' AS answer, e.filled_by_user_id,
         coalesce(s.completed_at, s.submitted_at) AS read_at,
         row_number() OVER (PARTITION BY e.asset_id, k.key
                            ORDER BY coalesce(s.completed_at, s.submitted_at) DESC, e.id DESC) AS back
  FROM report_filter f
  JOIN log_sheets s
    ON coalesce(s.completed_at, s.submitted_at) >= f.from_ms AND coalesce(s.completed_at, s.submitted_at) < f.until_ms
  JOIN log_sheet_entries e ON e.log_sheet_id = s.id AND e.max_severity IS NOT NULL
  CROSS JOIN LATERAL jsonb_each(e.form_data) k
  WHERE s.status IN ('SUBMITTED','APPROVED') AND jsonb_typeof(k.value) IN ('string','number')
    AND pg_input_is_valid(k.value #>> '{}', 'numeric')
    AND (f.unit_ids IS NULL OR s.operational_unit_id = ANY (f.unit_ids))
    AND (f.asset_id IS NULL OR e.asset_id = f.asset_id)
    AND (f.field_key IS NULL OR k.key = f.field_key)
)
SELECT a.asset_code, a.asset_name, m.field_key, min(m.answer) AS value,
       count(DISTINCT m.filled_by_user_id) AS operators, to_timestamp(min(m.read_at) / 1000.0) AS since
FROM samples m JOIN asset_entries a ON a.id = m.asset_id
CROSS JOIN report_filter f
WHERE m.back <= 8                                       -- the last 8 readings …
  AND (f.class_id IS NULL OR a.class_id = f.class_id)
GROUP BY a.id, m.field_key
HAVING count(*) = 8 AND count(DISTINCT m.answer) = 1    -- … all the same
   AND min(m.answer)::numeric <> 0                      -- a stopped machine reads 0
ORDER BY operators DESC, a.asset_code
LIMIT 200;
```

### 14.8 How fast are alarms answered?

Filters: from, to, unit, class, asset, parameter.

Minutes from the alarm being raised to its acknowledgement, and hours to its closing: the median and
the 90th percentile, per unit and priority. An alarm nobody acknowledged is in no median; it is counted
in `never_acknowledged`.

```sql
SELECT u.code AS unit, a.priority, count(*) AS alarms,
       count(*) FILTER (WHERE a.state <> 'CLOSED') AS still_live,
       count(*) FILTER (WHERE a.acknowledged_at IS NULL) AS never_acknowledged,
       round((percentile_cont(0.5) WITHIN GROUP (ORDER BY (a.acknowledged_at - a.created_at) / 60000.0))::numeric, 1) AS ack_minutes_median,
       round((percentile_cont(0.9) WITHIN GROUP (ORDER BY (a.acknowledged_at - a.created_at) / 60000.0))::numeric, 1) AS ack_minutes_p90,
       round((percentile_cont(0.5) WITHIN GROUP (ORDER BY (a.closed_at - a.created_at) / 3600000.0))::numeric, 1) AS close_hours_median,
       round((percentile_cont(0.9) WITHIN GROUP (ORDER BY (a.closed_at - a.created_at) / 3600000.0))::numeric, 1) AS close_hours_p90
FROM report_filter f
JOIN alarms a ON a.created_at >= f.from_ms AND a.created_at < f.until_ms
LEFT JOIN asset_entries x ON x.id = a.asset_id
LEFT JOIN operational_units u ON u.id = a.operational_unit_id
WHERE (f.unit_ids IS NULL OR a.operational_unit_id = ANY (f.unit_ids))
  AND (f.asset_id IS NULL OR a.asset_id = f.asset_id)
  AND (f.class_id IS NULL OR x.class_id = f.class_id)
  AND (f.field_key IS NULL OR a.field_key = f.field_key)
GROUP BY u.code, a.priority
ORDER BY u.code NULLS FIRST, a.priority;
```

### 14.9 The alarms that cause most of the work

Filters: from, to, unit, class, parameter.

The 20 asset and parameter pairs raising the most alarms, with the share of the total. A handful
usually makes up most of the list (the «bad actors» of ISA-18.2): a repair, or a threshold that is
wrong. `EVIDENCE_WITHDRAWN` as the commonest reason means corrected readings, not a machine.

```sql
SELECT a.asset_id, a.asset_name, a.field_label, count(*) AS alarms, sum(a.occurrence_count) AS readings_in_alarm,
       count(*) FILTER (WHERE a.close_reason IS NOT NULL) AS closed_with_reason,
       mode() WITHIN GROUP (ORDER BY a.close_reason) AS commonest_reason,
       to_timestamp(max(a.created_at) / 1000.0) AS last_raised,
       round(100.0 * count(*) / sum(count(*)) OVER (), 1) AS percent_of_all
FROM report_filter f
JOIN alarms a ON a.created_at >= f.from_ms AND a.created_at < f.until_ms
LEFT JOIN asset_entries x ON x.id = a.asset_id
WHERE (f.unit_ids IS NULL OR a.operational_unit_id = ANY (f.unit_ids))
  AND (f.class_id IS NULL OR x.class_id = f.class_id)
  AND (f.field_key IS NULL OR a.field_key = f.field_key)
GROUP BY a.asset_id, a.asset_name, a.field_label
ORDER BY alarms DESC, readings_in_alarm DESC
LIMIT 20;
```

### 14.10 Maintenance needs: age and response

Filters: from, to, unit, class, asset, form.

Per type and priority: how many are live, the age of the oldest, the median time to start and to
finish, and how many had a request sent to another system.

```sql
SELECT u.code AS unit, n.need_type_label, n.priority, count(*) AS needs,
       count(*) FILTER (WHERE n.state IN ('OPEN','IN_PROGRESS')) AS live,
       round(max((extract(epoch FROM now()) * 1000 - n.raised_at) / 86400000.0)
             FILTER (WHERE n.state IN ('OPEN','IN_PROGRESS')), 1) AS oldest_live_days,
       round((percentile_cont(0.5) WITHIN GROUP (ORDER BY (n.started_at - n.raised_at) / 3600000.0))::numeric, 1) AS start_hours_median,
       round((percentile_cont(0.5) WITHIN GROUP (ORDER BY (n.closed_at - n.raised_at) / 3600000.0)
              FILTER (WHERE n.state = 'DONE'))::numeric, 1) AS done_hours_median,
       count(*) FILTER (WHERE n.state = 'CANCELLED') AS cancelled,
       count(*) FILTER (WHERE EXISTS (SELECT 1 FROM outbound_requests q WHERE q.need_id = n.id)) AS sent_to_other_system
FROM report_filter f
JOIN asset_maintenance_needs n ON n.raised_at >= f.from_ms AND n.raised_at < f.until_ms
LEFT JOIN asset_entries x ON x.id = n.asset_id
LEFT JOIN operational_units u ON u.id = n.operational_unit_id
WHERE (f.unit_ids IS NULL OR EXISTS (SELECT 1 FROM maintenance_need_units nu
                                      WHERE nu.need_id = n.id AND nu.unit_id = ANY (f.unit_ids) AND nu.role = 'OWNER'))
  AND (f.asset_id IS NULL OR n.asset_id = f.asset_id)
  AND (f.class_id IS NULL OR x.class_id = f.class_id)
  AND (f.form_id IS NULL OR n.form_definition_id = f.form_id)
GROUP BY u.code, n.need_type_label, n.priority
ORDER BY live DESC, needs DESC;
```

### 14.11 Filings per form, unit and month

Filters: from, to, unit, form, person.

Volume, how many people filed, panel against tablet, verdicts and the median hours to an approval.

```sql
SELECT to_char(to_timestamp(x.submitted_at / 1000.0), 'YYYY-MM') AS month, d.code AS form_code, d.title,
       u.code AS subject_unit, count(*) AS filings, count(DISTINCT x.reported_by_user_id) AS people,
       count(*) FILTER (WHERE x.source = 'WEB') AS from_panel,
       count(*) FILTER (WHERE x.status = 'APPROVED') AS approved,
       count(*) FILTER (WHERE x.status = 'VOIDED') AS voided,
       count(*) FILTER (WHERE x.status = 'SUBMITTED' AND x.approval_policy = 'REQUIRED') AS awaiting_approval,
       round((percentile_cont(0.5) WITHIN GROUP (ORDER BY (x.approved_at - x.submitted_at) / 3600000.0))::numeric, 1) AS approve_hours_median
FROM report_filter f
JOIN form_submissions x ON x.submitted_at >= f.from_ms AND x.submitted_at < f.until_ms
JOIN form_definitions d ON d.id = x.form_definition_id
LEFT JOIN operational_units u ON u.id = x.subject_unit_id
WHERE (f.unit_ids IS NULL OR x.subject_unit_id = ANY (f.unit_ids))
  AND (f.form_id IS NULL OR x.form_definition_id = f.form_id)
  AND (f.user_id IS NULL OR x.reported_by_user_id = f.user_id)
GROUP BY month, d.id, u.code
ORDER BY month DESC, filings DESC;
```

### 14.12 Permits that expired without being closed

Filters: from, to, unit, form.

Approved numbers whose validity ended without a closing stage, and those that end within 24 hours,
with the last stage recorded. `to_date` is not used: the end is always «24 hours from now». A form
without a closing stage lists every permit it ever issued, so set `form_id` when only some forms
have one.

```sql
SELECT x.id AS submission_id, d.code AS form_code, x.verification_number, u.code AS unit, x.reported_by_name,
       to_timestamp(x.verification_valid_until / 1000.0) AS valid_until,
       CASE WHEN x.verification_valid_until <= extract(epoch FROM now()) * 1000 THEN 'EXPIRED, NOT CLOSED'
            ELSE 'EXPIRES SOON' END AS situation,
       l.uses, l.last_stage, to_timestamp(l.last_used_at / 1000.0) AS last_used
FROM report_filter f
JOIN form_submissions x ON x.status = 'APPROVED' AND x.verification_key IS NOT NULL AND x.verification_closed_at IS NULL
JOIN form_definitions d ON d.id = x.form_definition_id
LEFT JOIN operational_units u ON u.id = x.subject_unit_id
CROSS JOIN LATERAL (
  SELECT count(*) AS uses, max(z.used_at) AS last_used_at,
         (array_agg(z.action_label ORDER BY z.used_at DESC, z.id DESC))[1] AS last_stage
  FROM form_verification_uses z WHERE z.form_submission_id = x.id) l
WHERE x.verification_valid_until >= f.from_ms
  AND x.verification_valid_until < extract(epoch FROM now() + interval '24 hours') * 1000   -- «soon»
  AND (f.unit_ids IS NULL OR x.subject_unit_id = ANY (f.unit_ids))
  AND (f.form_id IS NULL OR x.form_definition_id = f.form_id)
ORDER BY x.verification_valid_until;
```

### 14.13 What the photographs weigh

Filters: from, to, unit.

Files by month, kind and the template or form they belong to: which form to reconsider when the disk
fills. It counts rows, not the disk; a file waiting for the sweep is in both.

```sql
SELECT to_char(to_timestamp(t.uploaded_at / 1000.0), 'YYYY-MM') AS month, t.kind,
       CASE WHEN t.form_submission_id IS NOT NULL THEN 'form ' || d.code
            WHEN t.verification_check_id IS NOT NULL THEN 'permit stage'
            ELSE 'round ' || coalesce(s.template_name, 'custom') END AS owner,
       count(*) AS files, pg_size_pretty(sum(t.size_bytes)) AS total, pg_size_pretty(round(avg(t.size_bytes))) AS average
FROM report_filter f
JOIN attachments t ON t.uploaded_at >= f.from_ms AND t.uploaded_at < f.until_ms
LEFT JOIN log_sheets s ON s.id = t.log_sheet_id
LEFT JOIN form_submissions x ON x.id = t.form_submission_id
LEFT JOIN form_definitions d ON d.id = x.form_definition_id
WHERE (f.unit_ids IS NULL OR coalesce(s.operational_unit_id, x.subject_unit_id) = ANY (f.unit_ids))
GROUP BY month, t.kind, owner
ORDER BY month DESC, sum(t.size_bytes) DESC;
```

### 14.14 How late do rounds arrive?

Filters: from, to, unit, person.

Time between finishing a round on the tablet and its arrival. A long median means poor coverage where
that person works, or a tablet that is not taken back to it. The last column counts tablets whose
clock was more than five minutes wrong.

```sql
SELECT p.full_name AS completed_by, u.code AS unit, count(*) AS rounds,
       round((percentile_cont(0.5) WITHIN GROUP (ORDER BY (s.synced_at - s.completed_at) / 60000.0))::numeric, 1) AS delay_minutes_median,
       round(max(s.synced_at - s.completed_at) / 3600000.0, 1) AS longest_delay_hours,
       count(*) FILTER (WHERE s.synced_at - s.completed_at > 8 * 3600000) AS later_than_8_hours,
       count(*) FILTER (WHERE abs(s.client_clock_offset_ms) > 300000) AS wrong_device_clock
FROM report_filter f
JOIN log_sheets s ON s.completed_at >= f.from_ms AND s.completed_at < f.until_ms AND s.synced_at IS NOT NULL
LEFT JOIN users p ON p.id = s.completed_by_user_id
LEFT JOIN operational_units u ON u.id = s.operational_unit_id
WHERE s.status IN ('SUBMITTED','APPROVED')
  AND (f.unit_ids IS NULL OR s.operational_unit_id = ANY (f.unit_ids))
  AND (f.user_id IS NULL OR s.completed_by_user_id = f.user_id)
GROUP BY p.id, p.full_name, u.code
ORDER BY later_than_8_hours DESC, delay_minutes_median DESC NULLS LAST;
```

### 14.15 Tablets with work not yet delivered, or silent for a week

Filters: unit.

The approved devices to look for: undelivered work as last reported by the tablet, or not seen for 7
days. The unit is the one in the tablet register, so a tablet that was never registered appears only
without a unit filter.

```sql
SELECT d.id AS device_id, d.label, d.status, i.tag AS inventory_tag, u.code AS unit, c.full_name AS custodian,
       z.username AS last_user, z.app_version, to_timestamp(d.last_seen_at / 1000.0) AS last_seen,
       round((extract(epoch FROM now()) * 1000 - d.last_seen_at) / 86400000.0, 1) AS days_silent,
       z.undelivered_count, to_timestamp(z.undelivered_oldest_at / 1000.0) AS oldest_undelivered
FROM report_filter f
CROSS JOIN devices d
LEFT JOIN LATERAL (SELECT * FROM api_sessions q WHERE q.device_id = d.id
                   ORDER BY q.last_seen_at DESC NULLS LAST, q.id DESC LIMIT 1) z ON true
LEFT JOIN mobile_inventory_enrolments m ON m.device_id = d.id AND m.unlinked_at IS NULL
LEFT JOIN mobile_inventory_items i ON i.id = m.inventory_id
LEFT JOIN operational_units u ON u.id = i.operational_unit_id
LEFT JOIN users c ON c.id = i.custodian_user_id
WHERE d.status = 'APPROVED'
  AND (f.unit_ids IS NULL OR i.operational_unit_id = ANY (f.unit_ids))
  AND (coalesce(z.undelivered_count, 0) > 0
       OR d.last_seen_at IS NULL OR d.last_seen_at < extract(epoch FROM now() - interval '7 days') * 1000)
ORDER BY z.undelivered_count DESC NULLS LAST, d.last_seen_at NULLS FIRST;
```

### 14.16 Deliveries that did not count

Filters: from, to, unit, template, person.

Rounds that arrived after somebody else had completed them, or too late. The answers are kept and are
on the round's page; this is the list of pages to open. `accepted` is set when a supervisor made one the main
submission (V79). The copies kept of what such an acceptance replaced (`origin = 'DISPLACED'`) are left out: they did count.

```sql
SELECT v.id AS void_id, v.log_sheet_id, s.template_name, s.status, u.code AS unit, p.full_name AS submitted_by,
       v.reason, v.late_progress, to_timestamp(v.completed_at / 1000.0) AS completed_on_tablet,
       to_timestamp(v.synced_at / 1000.0) AS arrived, to_timestamp(v.accepted_at / 1000.0) AS accepted,
       (SELECT count(*) FROM attachments t WHERE t.void_submission_id = v.id) AS files
FROM report_filter f
JOIN log_sheet_void_submissions v ON v.synced_at >= f.from_ms AND v.synced_at < f.until_ms
 AND v.origin = 'REFUSED'
JOIN log_sheets s ON s.id = v.log_sheet_id
LEFT JOIN operational_units u ON u.id = s.operational_unit_id
LEFT JOIN users p ON p.id = v.submitted_by_user_id
WHERE (f.unit_ids IS NULL OR s.operational_unit_id = ANY (f.unit_ids))
  AND (f.template_id IS NULL OR s.template_id = f.template_id)
  AND (f.user_id IS NULL OR v.submitted_by_user_id = f.user_id)
ORDER BY v.synced_at DESC, v.id DESC;
```

### 14.17 Calls of the integration API

Filters: from, to.

Per client and endpoint: volume, refusals and response time. A client with many refusals is usually
asking for something its key does not cover.

```sql
SELECT g.client_name, g.method, regexp_replace(g.path, '/([0-9a-f]{8}-[0-9a-f-]{27}|[0-9]+)(?=/|$)', '/{id}', 'g') AS endpoint, count(*) AS calls,
       count(*) FILTER (WHERE g.status_code >= 400) AS refused, count(*) FILTER (WHERE g.status_code = 429) AS too_many,
       round((percentile_cont(0.5) WITHIN GROUP (ORDER BY g.duration_ms))::numeric) AS ms_median,
       round((percentile_cont(0.95) WITHIN GROUP (ORDER BY g.duration_ms))::numeric) AS ms_p95,
       to_timestamp(max(g.requested_at) / 1000.0) AS last_call
FROM report_filter f
JOIN api_key_usage g ON g.requested_at >= f.from_ms AND g.requested_at < f.until_ms
GROUP BY g.client_name, g.method, endpoint
ORDER BY refused DESC, calls DESC;
```

### 14.18 Who changes what in the panel

Filters: from, to, person.

The audit page filters single changes; this is the summary: per person and kind of record. Set the
last condition to `API` for the tablets or `SERVER` for the jobs.

```sql
SELECT g.actor_username, g.entity_type, g.action, g.source, count(*) AS changes,
       to_timestamp(min(g.recorded_at) / 1000.0) AS first_change, to_timestamp(max(g.recorded_at) / 1000.0) AS last_change
FROM report_filter f
JOIN audit_log g ON g.recorded_at >= f.from_ms AND g.recorded_at < f.until_ms
WHERE (f.user_id IS NULL OR g.actor_user_id = f.user_id)
  AND g.source = 'WEB'                        -- people in the panel; API is the tablets, SERVER the jobs
GROUP BY g.actor_username, g.entity_type, g.action, g.source
ORDER BY changes DESC
LIMIT 200;
```

### 14.19 Accounts, roles and last use

Filters: unit, person.

The access review: every account with its roles, units, last use of the tablet and last change made in
the panel. Active accounts never used come first. The panel's sign-ins are not stored, so somebody who
only reads the panel looks unused here.

```sql
SELECT p.id AS user_id, p.username, p.full_name, p.personnel_code, p.active, p.auth_type,
       (SELECT string_agg(r.name, '، ' ORDER BY r.name) FROM user_roles j JOIN roles r ON r.id = j.role_id
         WHERE j.user_id = p.id) AS roles,
       (SELECT string_agg(u.code, ', ' ORDER BY u.code) FROM unit_supervisors j JOIN operational_units u ON u.id = j.unit_id
         WHERE j.user_id = p.id) AS supervises,
       (SELECT string_agg(u.code, ', ' ORDER BY u.code) FROM unit_operators j JOIN operational_units u ON u.id = j.unit_id
         WHERE j.user_id = p.id) AS operator_in,
       to_timestamp(z.tablet_seen / 1000.0) AS last_tablet_use, to_timestamp(w.changed / 1000.0) AS last_panel_change
FROM report_filter f
CROSS JOIN users p
LEFT JOIN LATERAL (SELECT max(q.last_seen_at) AS tablet_seen FROM api_sessions q WHERE q.user_id = p.id) z ON true
LEFT JOIN (SELECT actor_user_id, max(recorded_at) AS changed FROM audit_log WHERE source = 'WEB' GROUP BY 1) w
       ON w.actor_user_id = p.id
WHERE (f.user_id IS NULL OR p.id = f.user_id)
  AND (f.unit_ids IS NULL OR EXISTS (SELECT 1 FROM unit_supervisors j WHERE j.user_id = p.id AND j.unit_id = ANY (f.unit_ids))
       OR EXISTS (SELECT 1 FROM unit_operators j WHERE j.user_id = p.id AND j.unit_id = ANY (f.unit_ids)))
ORDER BY p.active DESC, greatest(z.tablet_seen, w.changed) NULLS FIRST, p.username;
```

### 14.20 Active assets no round has carried

Filters: from, unit, class.

Assets that no round has included since `from_date`. `/reports/data-quality` lists assets without a
*reading*; one listed here was never even asked for: no template covers it. The unit filter follows
the location tree, as in [hierarchy.md](hierarchy.md).

```sql
WITH RECURSIVE loc AS (                       -- the unit's places: the scope CTE of hierarchy.md
  SELECT lu.location_id AS id FROM location_units lu, report_filter f WHERE lu.unit_id = ANY (f.unit_ids)
  UNION
  SELECT l.id FROM locations l JOIN loc ON l.parent_id = loc.id
), sys AS (
  SELECT id FROM plant_systems WHERE location_id IN (SELECT id FROM loc)
), mf AS (
  SELECT id FROM main_functions WHERE location_id IN (SELECT id FROM loc) OR system_id IN (SELECT id FROM sys)
  UNION
  SELECT m.id FROM main_functions m JOIN mf ON m.parent_id = mf.id
)
SELECT a.id AS asset_id, a.asset_code, a.asset_name, c.name AS class, a.criticality, l.code AS location,
       to_timestamp(last.at / 1000.0) AS last_round_ever,
       coalesce(btrim(a.nfc_tag_id), '') = '' AS without_tag
FROM report_filter f
JOIN asset_entries a ON a.active AND (f.class_id IS NULL OR a.class_id = f.class_id)
LEFT JOIN asset_classes c ON c.id = a.class_id
LEFT JOIN sub_functions sf ON sf.id = a.sub_function_id
LEFT JOIN locations l ON l.id = sf.location_id
LEFT JOIN LATERAL (SELECT max(s.created_at) AS at FROM log_sheet_entries e JOIN log_sheets s ON s.id = e.log_sheet_id
                   WHERE e.asset_id = a.id) last ON true
WHERE coalesce(last.at, 0) < f.from_ms        -- no round raised since from_date carried it
  AND (f.unit_ids IS NULL OR sf.location_id IN (SELECT id FROM loc)
       OR sf.system_id IN (SELECT id FROM sys) OR sf.main_function_id IN (SELECT id FROM mf))
ORDER BY a.criticality NULLS LAST, last.at NULLS FIRST, a.asset_code
LIMIT 500;
```

### 14.21 Undelivered work deleted from tablets

Filters: dates, user.

What the age ceiling removed before it was delivered, per owner and tablet. The unit is not a filter: a
row outlives the round it names. The dates are the time of the deletion on the tablet; the report may
have arrived later.

```sql
SELECT p.owner_username, p.device_label, p.kind, count(*) AS items, sum(p.file_count) AS files,
       to_timestamp(min(p.last_activity_at) / 1000.0) AS oldest_work,
       to_timestamp(max(p.purged_at) / 1000.0) AS last_deleted,
       string_agg(DISTINCT p.log_sheet_id::text, ', ') AS log_sheets,
       string_agg(DISTINCT p.form_submission_id::text, ', ') AS form_submissions
FROM report_filter f
JOIN device_data_purges p ON p.purged_at >= f.from_ms AND p.purged_at < f.until_ms
WHERE f.user_id IS NULL OR p.owner_user_id = f.user_id
GROUP BY p.owner_username, p.device_label, p.kind
ORDER BY last_deleted DESC;
```

**Kept true by a test.** `QueryDocumentationTest` runs the filter block and all twenty-one reports, with
every filter empty and with every filter set, against a database built by the migrations. A renamed
column fails the build instead of a user's evening. Results were checked by hand on 2026-12-22 against
the V76 copy above.
