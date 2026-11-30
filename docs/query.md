# PostgreSQL administrator queries

These examples use PostgreSQL 16, `psql` and the schema through V38. See [schema.md](schema.md) for tables, timestamps and frozen form definitions and [reports.md](reports.md) for report clocks. Direct SQL bypasses application role and unit scoping. Use a read-only reporting account, restrict results to authorized units and protect CSVs containing personnel data.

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
       CASE WHEN trim(e.form_data->>:'field_key') ~ '^[+-]?([0-9]+([.][0-9]*)?|[.][0-9]+)([eE][+-]?[0-9]+)?$'
                 AND pg_input_is_valid(trim(e.form_data->>:'field_key'), 'numeric')
            THEN trim(e.form_data->>:'field_key')::numeric END AS number_value
FROM log_sheet_entries e JOIN log_sheets s ON s.id = e.log_sheet_id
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
WHERE binding_id IS NOT NULL AND lower(data_type)='number' AND number_value IS NOT NULL
GROUP BY binding_id, unit ORDER BY binding_id, unit;
```

The mean is the arithmetic mean of comparable samples, including zero. Inspect blank, nonnumeric or unidentified values in the detail output. Before combining legacy readings, verify the key, unit and measurement point against the snapshot and overrides for that sheet. A changed unit or recreated parameter can produce several groups for one key. Export the file on the administrator's workstation through psql.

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

## 4. Mark all open NFC fault reports as reviewed

For authorized maintenance, verify a restorable backup (for example `pg_dump -Fc`) and the active administrator's real ID. `REVIEWED` records review of the report. Physical tag repair is separate. Each block is independent and ends with ROLLBACK by default. To apply it, verify counts and samples within the transaction and replace the last statement with COMMIT. Recount from the beginning after a concurrency failure. Direct SQL bypasses Java auditing, so record time, actor, reason and affected count in the maintenance record.

```sql
\set actor_id 7
BEGIN ISOLATION LEVEL REPEATABLE READ;
SELECT id, username, active FROM users WHERE id=:'actor_id'::bigint;
SELECT count(*) AS open_reports FROM nfc_fault_reports WHERE status='OPEN';
WITH reviewed AS (
  UPDATE nfc_fault_reports n SET status='REVIEWED', reviewed_by_user_id=u.id,
         reviewed_at=floor(extract(epoch FROM statement_timestamp())*1000)::bigint
  FROM users u WHERE u.id=:'actor_id'::bigint AND u.active AND n.status='OPEN'
  RETURNING n.id
) SELECT count(*) AS reviewed_reports FROM reviewed;
ROLLBACK;
```

## 5. Close all live alarms and record each closure in history

Use this procedure after the responsible person has decided how to resolve the alarms. Check the distribution of states and the common cause first. As in `AlarmService.close`, closing an OPEN alarm acknowledges it and closing an ACKNOWLEDGED alarm preserves its acknowledgement. Record a CLOSED event per alarm as `AlarmLifecycle` does. With reason RESOLVED, the latest alarm reading time provides the baseline for new evidence. Evaluation stays enabled and qualifying new evidence can raise a fresh alarm. Preserve evaluation and webhook queues and closed history. [Alarm lifecycle](alarms.md)

```sql
\set actor_id 7
\set close_note 'Reviewed during scheduled maintenance'
BEGIN ISOLATION LEVEL REPEATABLE READ;
SELECT id, username, active FROM users WHERE id=:'actor_id'::bigint;
SELECT state, count(*) FROM alarms WHERE state IN ('OPEN','ACKNOWLEDGED') GROUP BY state;
WITH operator_input AS (
  SELECT id AS actor, floor(extract(epoch FROM statement_timestamp())*1000)::bigint AS ts,
         nullif(left(trim(:'close_note'), 980),'') AS note
  FROM users WHERE id=:'actor_id'::bigint AND active
), closed AS (
  UPDATE alarms a SET state='CLOSED', close_reason='RESOLVED',
    acknowledged_at=CASE WHEN a.state='OPEN' THEN p.ts ELSE a.acknowledged_at END,
    acknowledged_by_user_id=CASE WHEN a.state='OPEN' THEN p.actor ELSE a.acknowledged_by_user_id END,
    closed_by_user_id=p.actor, closed_at=p.ts, close_comment=p.note,
    updated_at=p.ts, version=a.version+1
  FROM operator_input p WHERE p.note IS NOT NULL AND a.state IN ('OPEN','ACKNOWLEDGED')
  RETURNING a.id,a.closed_at,a.closed_by_user_id,a.close_comment
), events AS (
  INSERT INTO alarm_events(alarm_id,event_type,occurred_at,actor_user_id,comment)
  SELECT id,'CLOSED',closed_at,closed_by_user_id,'تعیین تکلیف شد — ' || close_comment FROM closed
  RETURNING alarm_id
) SELECT count(*) AS closures_recorded FROM events;
ROLLBACK;
```

For each new example document the time source, eligible states, access scope and effect of retries. After a schema or workflow change run the example against disposable PostgreSQL data.
