-- Without expression statistics the planner estimates that only 0.5% of answers
-- are objects, so even mature histories can look too small for an ordered scan.
CREATE STATISTICS st_entries_answer_type ON (jsonb_typeof(form_data)) FROM log_sheet_entries;
ANALYZE log_sheet_entries;
