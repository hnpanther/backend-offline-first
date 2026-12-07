-- Issue R-20. The panel's form-submission list is ordered by updated_at DESC, id DESC. Every
-- V29 index leads with a unit, reporter or form column, so a plant-wide viewer, and a viewer of
-- one form, sorted every matching row on each page. FormSubmissionListQuery now adds only the
-- filters actually given, and each of its shapes reads one of these in order. A unit-scoped viewer
-- keeps idx_form_submissions_subject_unit.
CREATE INDEX idx_form_submissions_updated
    ON form_submissions (updated_at DESC, id DESC);
CREATE INDEX idx_form_submissions_form_updated
    ON form_submissions (form_definition_id, updated_at DESC, id DESC);
