-- The parent owns acceptance. Mirror its time for bounded per-asset index scans.
ALTER TABLE log_sheet_entries ADD COLUMN accepted_at bigint;

UPDATE log_sheet_entries e SET accepted_at = s.completed_at
FROM log_sheets s WHERE s.id = e.log_sheet_id
AND s.status IN ('SUBMITTED','APPROVED') AND s.completed_at IS NOT NULL;

CREATE FUNCTION set_entry_accepted_at() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    SELECT CASE WHEN status IN ('SUBMITTED','APPROVED') THEN completed_at END
      INTO NEW.accepted_at FROM log_sheets WHERE id = NEW.log_sheet_id FOR SHARE;
    RETURN NEW;
END $$;
CREATE TRIGGER set_entry_accepted_at BEFORE INSERT OR UPDATE OF log_sheet_id ON log_sheet_entries
FOR EACH ROW EXECUTE FUNCTION set_entry_accepted_at();

CREATE FUNCTION update_sheet_accepted_entries() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    accepted bigint := CASE WHEN NEW.status IN ('SUBMITTED','APPROVED') THEN NEW.completed_at END;
BEGIN
    UPDATE log_sheet_entries SET accepted_at = accepted
     WHERE log_sheet_id = NEW.id AND accepted_at IS DISTINCT FROM accepted;
    RETURN NEW;
END $$;
CREATE TRIGGER update_sheet_accepted_entries AFTER UPDATE OF status, completed_at ON log_sheets
FOR EACH ROW WHEN ((CASE WHEN OLD.status IN ('SUBMITTED','APPROVED') THEN OLD.completed_at END)
  IS DISTINCT FROM (CASE WHEN NEW.status IN ('SUBMITTED','APPROVED') THEN NEW.completed_at END))
EXECUTE FUNCTION update_sheet_accepted_entries();

CREATE INDEX idx_entries_accepted_history ON log_sheet_entries(asset_id, accepted_at DESC, log_sheet_id DESC)
WHERE accepted_at IS NOT NULL AND jsonb_typeof(form_data) = 'object' AND form_data <> '{}'::jsonb;

ALTER TABLE attachments ADD COLUMN reclaimed_at bigint;
CREATE INDEX idx_attachments_reclaimed ON attachments(reclaimed_at, id) WHERE reclaimed_at IS NOT NULL;
