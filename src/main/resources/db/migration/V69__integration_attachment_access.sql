-- =============================================================================
-- V69 — the integration API may hand over attachment files, per key (2026-12-13)
--
-- Until now the integration API announced attachments as metadata only and served no bytes:
-- publishing photographs of the plant to an external system was a decision nobody had taken.
-- This makes it a decision an administrator takes per key, on the key's page.
--
-- A boolean on the key, FALSE by default, and FALSE for every key that exists when this runs —
-- so the upgrade widens nothing. It is independent of the log-sheet and form scopes and never
-- widens them: a file is served only through an owner (a finished round, a finished filing) that
-- the same key may already read in full (docs/security.md §7).
--
-- No index: the column is read on the row the key's authentication already loaded.
-- =============================================================================

ALTER TABLE api_keys ADD COLUMN attachment_access BOOLEAN NOT NULL DEFAULT FALSE;

COMMENT ON COLUMN api_keys.attachment_access IS
    'V69: whether this key may download attachment files through /integration/v1/**/attachments/{id}/content. FALSE by default.';
