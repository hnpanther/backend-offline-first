-- Optional plain-text hint beside a field (roadmap §58 B).
-- A hint is not an answer, a threshold, or a required flag. Blank is stored as NULL.
-- Line-group columns keep theirs inside validation.columns[].helpText, not a new table.
-- VARCHAR(500) counts characters, which is the Unicode code-point limit FieldHelpTexts enforces.

ALTER TABLE field_definitions ADD COLUMN help_text VARCHAR(500);
ALTER TABLE log_sheet_fields ADD COLUMN help_text VARCHAR(500);
ALTER TABLE form_fields ADD COLUMN help_text VARCHAR(500);
