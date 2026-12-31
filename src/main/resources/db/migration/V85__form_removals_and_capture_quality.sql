-- =============================================================================
-- V85 — removed form drafts in the history feed, and capture quality on the tablet (2026-12-31)
--
-- Discarding a draft deletes its row, and the feed a tablet reads lists surviving rows only. A second
-- tablet of the same author kept showing the draft for good (issue R-67). A removal now takes the next
-- position of the author's feed, like every other change, and is kept as one small row.
--
-- A trigger and not the service: whatever deletes a filing, its author's tablets are told.
-- =============================================================================

CREATE TABLE form_submission_removals (
    reporter_id      bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    history_position bigint NOT NULL,
    submission_id    bigint NOT NULL,
    local_id         varchar(255),
    removed_at       bigint NOT NULL,
    PRIMARY KEY (reporter_id, history_position)
);
COMMENT ON TABLE form_submission_removals IS
    'Deleted form filings, in the order of their author''s history feed, so every tablet drops its clean copy';

CREATE FUNCTION record_form_submission_removal() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    next_position bigint;
BEGIN
    IF OLD.reported_by_user_id IS NOT NULL THEN
        INSERT INTO form_history_counters (reporter_id, position) VALUES (OLD.reported_by_user_id, 1)
        ON CONFLICT (reporter_id) DO UPDATE SET position = form_history_counters.position + 1
        RETURNING position INTO next_position;
        INSERT INTO form_submission_removals (reporter_id, history_position, submission_id, local_id, removed_at)
        VALUES (OLD.reported_by_user_id, next_position, OLD.id, OLD.local_id,
                (extract(epoch FROM clock_timestamp()) * 1000)::bigint);
    END IF;
    RETURN OLD;
END;
$$;
CREATE TRIGGER trg_form_submission_removal AFTER DELETE ON form_submissions
    FOR EACH ROW EXECUTE FUNCTION record_form_submission_removal();

-- How finely a tablet captures new media (roadmap §87): LOW, STANDARD or HIGH for each kind.
-- STANDARD is what every tablet does today, so nothing changes until an administrator chooses.
INSERT INTO app_settings (setting_key, value, updated_at) VALUES
('capture.photo_quality', 'STANDARD', 0),
('capture.video_quality', 'STANDARD', 0),
('capture.audio_quality', 'STANDARD', 0)
ON CONFLICT (setting_key) DO NOTHING;

-- A restored backup hands out again the ids it had already given (issue R-72). A tablet still holding
-- round 4,512 of the lost day would then deliver it into another round 4,512, or as another user 90.
-- The first start on a restored database therefore moves every id counter past all of them.

-- Which life of the database this is. Restoring a dump gives the table a new oid or puts it on another
-- cluster, and a point-in-time recovery starts a new timeline. The setting covers the one restore
-- nothing here can see, a copy of the data directory (docs/backup.md §7).
CREATE FUNCTION database_life() RETURNS text LANGUAGE sql STABLE AS $$
    SELECT md5(concat_ws('/', (pg_control_system()).system_identifier, (pg_control_checkpoint()).timeline_id,
                              cast(cast('public.form_history_counters' AS regclass) AS oid),
                              (SELECT value FROM public.app_settings
                                WHERE setting_key = 'sync.form_history_generation')))
$$;

-- SECURITY DEFINER: on a split-role installation the application may use a sequence but not move it.
-- It takes no argument and does nothing in a life it has already seen, so anybody may call it.
CREATE FUNCTION skip_ids_after_restore() RETURNS boolean
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    life text := public.database_life();
    seen text;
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
    PERFORM setval(format('%I.%I', schemaname, sequencename)::regclass, last_value + 100000)
       FROM pg_sequences
      WHERE schemaname = 'public' AND last_value IS NOT NULL AND max_value - last_value > 100000;
    RETURN true;
END;
$$;
