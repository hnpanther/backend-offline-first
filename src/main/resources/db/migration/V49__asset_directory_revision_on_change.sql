-- Issue R-30. V46 rotated a table's directory revision on every INSERT, UPDATE or DELETE
-- statement, including one that touched no row. The log-sheet scheduler advances
-- log_sheet_templates.next_run_at / last_run_at whenever a template is due, so the revision
-- changed many times a day and every tablet downloaded each offline asset directory again on
-- its next inbox pull.
--
-- The replacement compares the rows a statement actually changed. An INSERT or DELETE of no
-- row, an UPDATE whose rows are equal before and after, and an UPDATE that changes only the
-- scheduler cursor leave the revision as it is. TRUNCATE still rotates it unconditionally.
-- The rotation stays inside the writing transaction, so a rollback still rolls it back.

CREATE FUNCTION invalidate_asset_directory_changed() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    -- Trigger arguments name columns whose changes the directory never serves.
    ignored text[] := COALESCE(TG_ARGV, ARRAY[]::text[]);
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NOT EXISTS (SELECT 1 FROM new_rows) THEN
            RETURN NULL;
        END IF;
    ELSIF TG_OP = 'DELETE' THEN
        IF NOT EXISTS (SELECT 1 FROM old_rows) THEN
            RETURN NULL;
        END IF;
    ELSIF TG_OP = 'UPDATE' THEN
        -- A multiset comparison needs no primary key, which several link tables lack.
        IF NOT EXISTS (
            SELECT to_jsonb(n) - ignored FROM new_rows n
            EXCEPT ALL
            SELECT to_jsonb(o) - ignored FROM old_rows o
        ) THEN
            RETURN NULL;
        END IF;
    END IF;
    UPDATE asset_directory_revision SET revision = gen_random_uuid() WHERE source_table = TG_TABLE_NAME;
    RETURN NULL;
END;
$$;

DO $$
DECLARE
    source_name text;
    ignored text;
BEGIN
    FOREACH source_name IN ARRAY ARRAY[
        'asset_entries', 'asset_classes', 'field_definitions', 'locations', 'location_units',
        'plant_systems', 'main_functions', 'sub_functions', 'log_sheet_templates',
        'log_sheet_template_assets', 'operational_units', 'unit_operators', 'unit_supervisors',
        'form_definitions', 'form_fields', 'form_definition_units', 'role_permissions', 'user_roles'
    ] LOOP
        ignored := CASE source_name
            WHEN 'log_sheet_templates' THEN quote_literal('next_run_at') || ', ' || quote_literal('last_run_at')
            ELSE ''
        END;
        EXECUTE format('DROP TRIGGER invalidate_directory ON %I', source_name);
        EXECUTE format('CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON %I '
            || 'REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT '
            || 'EXECUTE FUNCTION invalidate_asset_directory_changed(%s)', source_name, ignored);
        EXECUTE format('CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON %I '
            || 'REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT '
            || 'EXECUTE FUNCTION invalidate_asset_directory_changed(%s)', source_name, ignored);
        EXECUTE format('CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON %I '
            || 'REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT '
            || 'EXECUTE FUNCTION invalidate_asset_directory_changed(%s)', source_name, ignored);
        EXECUTE format('CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON %I '
            || 'FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory()', source_name);
    END LOOP;
END;
$$;
