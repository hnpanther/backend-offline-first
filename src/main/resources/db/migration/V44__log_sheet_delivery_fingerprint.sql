ALTER TABLE log_sheet_action_log ADD COLUMN payload_hash varchar(64);
ALTER TABLE log_sheet_action_log ADD COLUMN accepted_replay_key varchar(255);
CREATE UNIQUE INDEX ux_lsal_accepted_replay ON log_sheet_action_log (accepted_replay_key)
    WHERE accepted_replay_key IS NOT NULL;
ALTER TABLE form_parameter_readings ADD COLUMN superseded boolean NOT NULL DEFAULT false;
