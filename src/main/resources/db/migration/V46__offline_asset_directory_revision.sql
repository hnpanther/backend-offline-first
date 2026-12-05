-- Transactional invalidation: rollback also rolls back the revision.
CREATE TABLE asset_directory_revision (
    source_table text PRIMARY KEY,
    revision uuid NOT NULL DEFAULT gen_random_uuid()
);
CREATE FUNCTION invalidate_asset_directory() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE asset_directory_revision SET revision = gen_random_uuid() WHERE source_table = TG_TABLE_NAME;
    RETURN NULL;
END;
$$;
DO $$
DECLARE source_name text;
BEGIN
    FOREACH source_name IN ARRAY ARRAY[
        'asset_entries', 'asset_classes', 'field_definitions', 'locations', 'location_units',
        'plant_systems', 'main_functions', 'sub_functions', 'log_sheet_templates',
        'log_sheet_template_assets', 'operational_units', 'unit_operators', 'unit_supervisors',
        'form_definitions', 'form_fields', 'form_definition_units', 'role_permissions', 'user_roles'
    ] LOOP
        INSERT INTO asset_directory_revision (source_table) VALUES (source_name);
        EXECUTE format('CREATE TRIGGER invalidate_directory AFTER INSERT OR UPDATE OR DELETE OR TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory()', source_name);
    END LOOP;
END;
$$;
