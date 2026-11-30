-- A photograph that answers one column of one repeating row, not the filing as a whole.
-- Both columns stay null for header fields and for every log-sheet attachment.
ALTER TABLE attachments ADD COLUMN line_row_id VARCHAR(64);
ALTER TABLE attachments ADD COLUMN line_column_key VARCHAR(100);

CREATE INDEX idx_attachments_form_line
    ON attachments (form_submission_id, field_key, line_row_id, line_column_key)
    WHERE form_submission_id IS NOT NULL AND line_row_id IS NOT NULL;
