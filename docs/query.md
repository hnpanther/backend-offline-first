# راهنمای SQL مدیر پایگاه داده

نمونه‌ها برای PostgreSQL 16، کلاینت `psql` و schema تا V38 هستند. جدول‌ها، زمان‌ها و تعریف ثابت فرم در [schema.md](schema.md) و مبنای ساعت گزارش در [reports.md](reports.md) مستند شده‌اند. SQL مستقیم محدودهٔ واحد و نقش برنامه را اعمال نمی‌کند. گزارش را با حساب فقط‌خواندنی و برای واحدهای مجاز بگیرید. خروجی CSV ممکن است حاوی اطلاعات کارکنان باشد.

## انتخاب ورودی‌ها

در نشست psql مقادیر نمونه را جایگزین کنید. ساعت‌ها epoch میلی‌ثانیه‌اند. محدودهٔ زیر سه ماه تقویمی اخیر تا لحظهٔ تهیهٔ گزارش است. برای گزارش واحد، شرط `s.operational_unit_id = ...` را در پرس‌وجوی پایه اعمال کنید.

```sql
\set ON_ERROR_STOP on
\set asset_id 42
\set field_key temperature
\set user_id 7
SET TIME ZONE 'Asia/Tehran';
```

## ۱. فهرست تجهیزات و کلیدهایی که واقعاً برای تجهیز صادر شده‌اند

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

فهرست دوم تعریف زمان صدور را حتی برای پارامتر بی‌پاسخ نشان می‌دهد. سوابق قدیمی بدون دیکشنری V38 را در گزارش خام پایین می‌بینید. معرفی پارامترهای فعال کلاس به‌تنهایی استثناهای تجهیز و انتخاب قالب را پوشش نمی‌دهد.

## ۲. ریز قرائت، میانگین سه‌ماهه و خروجی CSV

نما در همان نشست psql و فقط برای تجهیز و کلید انتخابی است. مبنای زمانی مطابق نمودار فعلی، زمان تکمیل برگه و در نبود آن زمان ثبت نهایی است. هر ردیف پاسخ جاری یک تجهیز روی یک برگه است. گزارش‌های باطل و پیش‌نویس وارد محاسبه نمی‌شوند.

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

میانگین، متوسط حسابی نمونه‌هاست. صفر در شمارش می‌آید. مقدار خالی، غیرعددی یا فاقد هویت قابل مقایسه در ریزخروجی قابل بررسی است. برای ترکیب دادهٔ قدیمی، ابتدا کلید، واحد و نقطهٔ اندازه‌گیری را با snapshot و override همان برگه تطبیق دهید. تغییر واحد یا ایجاد مجدد پارامتر می‌تواند برای یک کلید چند گروه بسازد. در psql برای نوشتن فایل روی رایانهٔ مدیر اجرا کنید:

```psql
\copy (SELECT * FROM admin_asset_readings ORDER BY reading_time, entry_id) TO 'asset-readings.csv' WITH (FORMAT csv, HEADER true, ENCODING 'UTF8')
```

## ۳. چه کسی برگه را تکمیل کرد و چه کسی مقدار تجهیز را وارد کرد؟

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

پرس‌وجوی دوم آخرین نقشهٔ پاسخ منتسب به ثبت‌کنندهٔ **ردیف تجهیز** را می‌دهد. انتساب جداگانهٔ هر کلید به آخرین ویرایش‌کننده از این ستون قابل استنتاج نیست. پرس‌وجوی سوم نسخه‌های جایگزین‌شده را می‌دهد. پرسش‌های سطح برگه در `log_sheets.sheet_form_data` با `sheet_form_filled_by_user_id` نگهداری می‌شوند.

## ۴. بازبینی یکجای همهٔ خرابی‌های باز NFC

برای عملیات نگهداری مجاز، ابتدا پشتیبان قابل بازیابی (مثلاً با `pg_dump -Fc`) و شناسهٔ واقعی مدیر فعال را بررسی کنید. `REVIEWED` به معنی بررسی گزارش است و هیچ تگی را تعمیر نمی‌کند. هر بلوک زیر مستقل است و به‌صورت پیش‌فرض به ROLLBACK ختم می‌شود. برای اعمال، پس از کنترل تعداد و نمونه‌ها در همان تراکنش، دستور پایانی را با COMMIT جایگزین کنید. در خطای همزمانی از ابتدا شمارش کنید. SQL از ممیزی لایهٔ Java عبور می‌کند؛ زمان، مجری، دلیل و تعداد تغییر را در سوابق نگهداری ثبت کنید.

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

## ۵. بستن همهٔ آلارم‌های زنده، همراه با رویداد تاریخچه

این عملیات برای وقتی است که مسئول مربوطه واقعاً دربارهٔ آلارم‌ها تصمیم گرفته باشد. پیش از تغییر، توزیع وضعیت و علت مشترک را بررسی کنید. مطابق `AlarmService.close`، آلارم OPEN هنگام بستن تأیید دریافت نیز می‌گیرد و تأیید قبلی آلارم ACKNOWLEDGED حفظ می‌شود. `AlarmLifecycle` یک رویداد CLOSED برای هر مورد ثبت می‌کند. پس از بستن با دلیل RESOLVED، آخرین زمان قرائت آلارم مبنای تشخیص شواهد جدید است. بستن، قوانین ارزیابی را فعال نگه می‌دارد؛ رخداد جدید واجد شرایط می‌تواند آلارم تازه ایجاد کند. صف ارزیابی و تحویل webhook و سوابق بسته‌شده حفظ می‌شوند. [چرخهٔ آلارم](alarms.md)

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

برای افزودن دستور جدید، منبع زمان، وضعیت‌های مجاز، دامنهٔ دسترسی و اثر تکرار را کنار مثال بنویسید. پس از تغییر schema یا گردش کار، نمونه را روی PostgreSQL موقت با دادهٔ نمونه اجرا کنید.
