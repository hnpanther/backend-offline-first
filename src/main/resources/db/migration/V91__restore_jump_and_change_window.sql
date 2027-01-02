-- =============================================================================
-- V91 — ids after a second restore, and the change window of the integration API (2027-01-02)
--
-- V85 moved every id counter 100,000 ahead on the first start after a restore. Restoring the same dump
-- a second time moved it to the same place again, where the first restore had already given ids out
-- (issue R-79). The jump now also carries the seconds since 2027-01-01, so a later restore always lands
-- higher; a counter would have to give out more than one id a second to catch up with it.
-- =============================================================================

CREATE OR REPLACE FUNCTION skip_ids_after_restore() RETURNS boolean
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    life text := public.database_life();
    seen text;
    jump bigint := 100000 + greatest(0, extract(epoch FROM clock_timestamp())::bigint - 1798761600);
BEGIN
    PERFORM pg_advisory_xact_lock(hashtext('skip_ids_after_restore'));
    SELECT value INTO seen FROM public.app_settings WHERE setting_key = 'sync.database_life';
    IF seen = life THEN
        RETURN false;
    END IF;
    INSERT INTO public.app_settings (setting_key, value, updated_at)
    VALUES ('sync.database_life', life, (extract(epoch FROM clock_timestamp()) * 1000)::bigint)
    ON CONFLICT (setting_key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at;
    IF seen IS NULL THEN
        RETURN false;
    END IF;
    PERFORM setval(format('%I.%I', schemaname, sequencename)::regclass, last_value + jump)
       FROM pg_sequences
      WHERE schemaname = 'public' AND last_value IS NOT NULL AND max_value - last_value > jump;
    RETURN true;
END;
$$;

-- The change window of the integration API (issue R-80). A round finished at ten and approved at eleven
-- had left the completion window of every later pull. `changed_at` is when a finished round last changed
-- in anything the API publishes, a file that arrived later included. For a round that was finished and is
-- open again it is when it was reopened, so a consumer learns that what it imported no longer stands; it
-- is NULL for a round never finished, which the API does not name at all.
ALTER TABLE log_sheets
    ADD COLUMN reopened_at      bigint,
    ADD COLUMN reopened_from    varchar(30),
    ADD COLUMN files_changed_at bigint,
    ADD CONSTRAINT ck_log_sheets_reopened CHECK ((reopened_at IS NULL) = (reopened_from IS NULL));
ALTER TABLE log_sheets
    ADD COLUMN changed_at bigint GENERATED ALWAYS AS (
        CASE WHEN status IN ('SUBMITTED', 'APPROVED', 'VOIDED', 'EXPIRED', 'CANCELLED')
             THEN coalesce(greatest(updated_at, files_changed_at), completed_at, expired_at, cancelled_at)
             ELSE reopened_at END) STORED;
COMMENT ON COLUMN log_sheets.reopened_at IS 'When a finished round was last opened again; kept afterwards';
COMMENT ON COLUMN log_sheets.reopened_from IS 'The finished status it had then';
COMMENT ON COLUMN log_sheets.files_changed_at IS 'When a file of the finished round last came or went (trigger)';
COMMENT ON COLUMN log_sheets.changed_at IS
    'What window=UPDATED of the integration API reads: NULL for a round that was never finished';

CREATE INDEX idx_log_sheets_changed_at ON log_sheets (changed_at, id) WHERE changed_at IS NOT NULL;
CREATE INDEX idx_log_sheets_approved_at ON log_sheets (approved_at, id) WHERE approved_at IS NOT NULL;

-- A trigger and not the service: files are added, adopted, quarantined and removed in several places.
-- updated_at stays alone, because a supervisor's page compares it to refuse a stale decision.
CREATE FUNCTION record_round_file_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE log_sheets SET files_changed_at = (extract(epoch FROM clock_timestamp()) * 1000)::bigint
     WHERE id = coalesce(NEW.log_sheet_id, OLD.log_sheet_id)
       AND status IN ('SUBMITTED', 'APPROVED', 'VOIDED', 'EXPIRED', 'CANCELLED');
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_round_file_change AFTER INSERT OR DELETE OR UPDATE ON attachments
    FOR EACH ROW EXECUTE FUNCTION record_round_file_change();
