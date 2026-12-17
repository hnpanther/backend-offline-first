-- The reports that window rounds by when they were raised (the dashboard, compliance, and the
-- overview's twelve-month trend, which asks once per month) filter log_sheets.created_at, and
-- nothing indexed it: every one of those queries read the whole table, snapshots included.
-- Measured on five years at 40 rounds a day (73,000 rounds, 87 MB): under 50 users at once the
-- dashboard went from 3.9 s to 0.9 s and the 30-day overview from 23 s to 7.9 s
-- (performance.md, «Five years at 40 rounds and 80 filings a day»).

CREATE INDEX IF NOT EXISTS idx_log_sheets_created_at
    ON log_sheets (created_at);
