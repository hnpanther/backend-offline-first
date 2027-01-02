-- The fixed part of the schema «report» (docs/sql-reports.md): the scope of a running report and the
-- functions that turn a stored answer into one value. Run by ReportSchemaService, never by Flyway.
-- Nothing here is granted to PUBLIC; the service grants what the report role needs.

-- ------------------------------------------------------------------ scope of the running report
-- The three functions run with their owner's rights, because the report role cannot read the table.
-- The caller holds a random token; without a live row for it a report sees nothing at all.
CREATE OR REPLACE FUNCTION report.scope_ready() RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT 1 FROM public.custom_report_scopes s
                    WHERE s.token_hash = sha256(convert_to(coalesce(current_setting('app.report_token', true), ''), 'UTF8'))
                      AND s.expires_at > extract(epoch FROM clock_timestamp()) * 1000)
$$;

CREATE OR REPLACE FUNCTION report.scope_all() RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT coalesce((SELECT s.all_units FROM public.custom_report_scopes s
                      WHERE s.token_hash = sha256(convert_to(coalesce(current_setting('app.report_token', true), ''), 'UTF8'))
                        AND s.expires_at > extract(epoch FROM clock_timestamp()) * 1000), false)
$$;

CREATE OR REPLACE FUNCTION report.scope_units() RETURNS bigint[]
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT coalesce((SELECT s.unit_ids FROM public.custom_report_scopes s
                      WHERE s.token_hash = sha256(convert_to(coalesce(current_setting('app.report_token', true), ''), 'UTF8'))
                        AND s.expires_at > extract(epoch FROM clock_timestamp()) * 1000), '{}'::bigint[])
$$;

-- ------------------------------------------------------------------ the plant's calendar
-- The same integer arithmetic as util/JalaliConverter; ReportFunctionsIntegrationTest compares them
-- day by day. Tehran is written out, so the session's time zone cannot move a day.
CREATE OR REPLACE FUNCTION report.jalali_day(d date) RETURNS text
LANGUAGE plpgsql IMMUTABLE STRICT PARALLEL SAFE SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    days int := d - DATE '1600-01-01' - 79;
    jy int := 979;
    jm int;
    jd int;
BEGIN
    IF days < 0 THEN
        RETURN NULL;
    END IF;
    jy := jy + 33 * (days / 12053);
    days := days % 12053;
    jy := jy + 4 * (days / 1461);
    days := days % 1461;
    IF days > 365 THEN
        jy := jy + (days - 1) / 365;
        days := (days - 1) % 365;
    END IF;
    IF days < 186 THEN
        jm := 1 + days / 31;
        jd := 1 + days % 31;
    ELSE
        jm := 7 + (days - 186) / 30;
        jd := 1 + (days - 186) % 30;
    END IF;
    RETURN lpad(jy::text, 4, '0') || '/' || lpad(jm::text, 2, '0') || '/' || lpad(jd::text, 2, '0');
END
$$;

CREATE OR REPLACE FUNCTION report.jalali_date(t timestamptz) RETURNS text
LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$ SELECT report.jalali_day((t AT TIME ZONE 'Asia/Tehran')::date) $$;

CREATE OR REPLACE FUNCTION report.jalali_month(t timestamptz) RETURNS text
LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$ SELECT left(report.jalali_day((t AT TIME ZONE 'Asia/Tehran')::date), 7) $$;

CREATE OR REPLACE FUNCTION report.jalali_year(t timestamptz) RETURNS text
LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$ SELECT left(report.jalali_day((t AT TIME ZONE 'Asia/Tehran')::date), 4) $$;

CREATE OR REPLACE FUNCTION report.jalali_datetime(t timestamptz) RETURNS text
LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$
    SELECT report.jalali_day((t AT TIME ZONE 'Asia/Tehran')::date) || ' ' || to_char(t AT TIME ZONE 'Asia/Tehran', 'HH24:MI') $$;

CREATE OR REPLACE FUNCTION report.at(ms bigint) RETURNS timestamptz
LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$ SELECT to_timestamp(ms / 1000.0) $$;

-- ------------------------------------------------------------------ one stored answer, one value
-- Each reads the answer by its own shape, never by today's definition: a question whose type was
-- changed keeps its old answers readable, and one that does not fit is NULL, never an error.
CREATE OR REPLACE FUNCTION report.answer_number(j jsonb) RETURNS numeric
LANGUAGE plpgsql IMMUTABLE PARALLEL SAFE SET search_path = pg_catalog, pg_temp AS $$
DECLARE v text;
BEGIN
    IF j IS NULL THEN RETURN NULL; END IF;
    v := CASE jsonb_typeof(j)
        WHEN 'number' THEN j #>> '{}'
        WHEN 'string' THEN translate(btrim(j #>> '{}'), '۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩٫−', '01234567890123456789.-')
        WHEN 'object' THEN CASE WHEN j ->> 'type' = 'calculated' AND j ->> 'state' = 'OK' THEN btrim(j ->> 'value') END END;
    IF length(v) <= 60 AND v ~ '^[+-]?([0-9]+([.][0-9]*)?|[.][0-9]+)([eE][+-]?[0-9]{1,3})?$' THEN
        RETURN v::numeric;
    END IF;
    RETURN NULL;
END
$$;

CREATE OR REPLACE FUNCTION report.answer_time(j jsonb) RETURNS timestamptz
LANGUAGE plpgsql IMMUTABLE PARALLEL SAFE SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    IF jsonb_typeof(j) = 'object' AND j ->> 'type' = 'datetime' AND (j ->> 'epochMs') ~ '^-?[0-9]{1,14}$' THEN
        RETURN to_timestamp((j ->> 'epochMs')::bigint / 1000.0);
    END IF;
    RETURN NULL;
END
$$;

CREATE OR REPLACE FUNCTION report.answer_boolean(j jsonb) RETURNS boolean
LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$
    SELECT CASE lower(btrim(j #>> '{}')) WHEN 'true' THEN true WHEN 'false' THEN false END $$;

-- How many files an answer holds; 0 is «asked, none taken» and NULL «never answered».
CREATE OR REPLACE FUNCTION report.answer_files(j jsonb) RETURNS integer
LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$
    SELECT CASE WHEN jsonb_typeof(j -> 'ids') = 'array' THEN jsonb_array_length(j -> 'ids') END $$;

CREATE OR REPLACE FUNCTION report.answer_text(j jsonb) RETURNS text
LANGUAGE plpgsql IMMUTABLE PARALLEL SAFE SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    kind text := jsonb_typeof(j);
    v text;
BEGIN
    IF kind IS NULL OR kind = 'null' THEN
        RETURN NULL;
    ELSIF kind = 'boolean' THEN
        RETURN CASE WHEN j = 'true'::jsonb THEN 'بله' ELSE 'خیر' END;
    ELSIF kind = 'array' THEN
        SELECT string_agg(report.answer_text(e), '، ' ORDER BY n) INTO v
          FROM jsonb_array_elements(j) WITH ORDINALITY a(e, n) WHERE report.answer_text(e) IS NOT NULL;
        RETURN v;
    ELSIF kind <> 'object' THEN
        RETURN nullif(btrim(j #>> '{}'), '');
    END IF;
    IF j ->> 'type' = 'calculated' THEN
        RETURN CASE WHEN j ->> 'state' = 'OK' THEN j ->> 'value' END;
    ELSIF j ->> 'type' = 'datetime' THEN
        RETURN report.jalali_datetime(report.answer_time(j));
    ELSIF j ->> 'type' = 'location' THEN
        RETURN (j ->> 'lat') || ', ' || (j ->> 'lng');
    ELSIF j ->> 'type' = 'unit' THEN
        RETURN coalesce(nullif(btrim(j ->> 'name'), ''), nullif(btrim(j ->> 'code'), ''));
    ELSIF j ? 'ids' THEN
        RETURN CASE WHEN report.answer_files(j) > 0 THEN report.answer_files(j) || ' پیوست' END;
    ELSIF j ? 'assetId' OR j ? 'rawCode' OR j ? 'rawTag' THEN
        RETURN coalesce(nullif(btrim(j ->> 'label'), ''), nullif(btrim(j ->> 'code'), ''), nullif(btrim(j ->> 'rawCode'), ''), nullif(btrim(j ->> 'rawTag'), ''));
    ELSIF j ? 'code' THEN
        RETURN coalesce(nullif(btrim(j ->> 'label'), ''), nullif(btrim(j ->> 'code'), ''));
    END IF;
    RETURN NULL;
END
$$;

-- Several choices as a list, so that «any of them» can be asked: 'x' = ANY (q_items_items).
CREATE OR REPLACE FUNCTION report.answer_items(j jsonb, wanted text DEFAULT NULL) RETURNS text[]
LANGUAGE plpgsql IMMUTABLE PARALLEL SAFE SET search_path = pg_catalog, pg_temp AS $$
DECLARE v text[];
BEGIN
    IF j IS NULL OR jsonb_typeof(j) = 'null' THEN
        RETURN NULL;
    END IF;
    SELECT array_agg(x ORDER BY n) INTO v
      FROM (SELECT n, CASE WHEN wanted IS NULL THEN report.answer_text(e) ELSE nullif(btrim(e ->> wanted), '') END AS x
              FROM jsonb_array_elements(CASE jsonb_typeof(j) WHEN 'array' THEN j ELSE jsonb_build_array(j) END) WITH ORDINALITY a(e, n)) items
     WHERE x IS NOT NULL;
    RETURN v;
END
$$;

-- ------------------------------------------------------------------ internal views, granted to nobody
CREATE OR REPLACE VIEW report._scoped_sub_functions AS
WITH RECURSIVE loc_tree AS (
    SELECT DISTINCT location_id AS id FROM public.location_units WHERE unit_id = ANY ((SELECT report.scope_units())::bigint[])
    UNION
    SELECT l.id FROM public.locations l JOIN loc_tree t ON l.parent_id = t.id
), systems AS (
    SELECT id FROM public.plant_systems WHERE location_id IN (SELECT id FROM loc_tree)
), main_tree AS (
    SELECT id FROM public.main_functions
     WHERE location_id IN (SELECT id FROM loc_tree) OR system_id IN (SELECT id FROM systems)
    UNION
    SELECT mf.id FROM public.main_functions mf JOIN main_tree t ON mf.parent_id = t.id
)
SELECT id FROM public.sub_functions
 WHERE location_id IN (SELECT id FROM loc_tree) OR system_id IN (SELECT id FROM systems)
    OR main_function_id IN (SELECT id FROM main_tree);

-- The assets a unit answers for: those in its places and those its own rounds carried — the panel's
-- reporting scope (AssetUnitScopeSql.REPORTABLE_ASSETS_CTE), so a reading never lacks its asset.
CREATE OR REPLACE VIEW report._scoped_assets AS
SELECT a.id FROM public.asset_entries a WHERE a.sub_function_id IN (SELECT id FROM report._scoped_sub_functions)
UNION
SELECT e.asset_id FROM public.log_sheet_entries e JOIN public.log_sheets s ON s.id = e.log_sheet_id
 WHERE s.operational_unit_id = ANY ((SELECT report.scope_units())::bigint[]) AND e.asset_id IS NOT NULL;

-- A class's own parameters and its parent's, one row per key; the class's own wins.
CREATE OR REPLACE VIEW report._parameters AS
SELECT DISTINCT ON (c.id, f.field_key) c.id AS class_id, f.field_key, f.label, f.unit
  FROM public.asset_classes c JOIN public.field_definitions f ON f.class_id IN (c.id, c.parent_id)
 ORDER BY c.id, f.field_key, (f.class_id = c.id) DESC, f.deleted, f.id;
