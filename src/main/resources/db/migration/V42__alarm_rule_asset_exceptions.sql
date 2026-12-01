-- One asset may need a shorter run than the rule that governs its parameter.
-- The exception hangs on that same rule: the trigger, the priority and the expected
-- action stay the rule's. Only the consecutive count, and optionally how many normal
-- readings clear it, change for that asset and that parameter.
-- A parameter still belongs to one rule. The exception does not create a second one,
-- and a live alarm keeps the numbers it was raised under.

CREATE TABLE alarm_rule_asset_exceptions (
    id                    BIGSERIAL    PRIMARY KEY,
    alarm_rule_id         BIGINT       NOT NULL REFERENCES alarm_rules (id) ON DELETE CASCADE,
    asset_id              BIGINT       NOT NULL REFERENCES asset_entries (id) ON DELETE CASCADE,
    field_definition_id   BIGINT       NOT NULL REFERENCES field_definitions (id) ON DELETE CASCADE,
    consecutive_readings  INTEGER      NOT NULL,
    clear_after_readings  INTEGER,
    created_at            BIGINT       NOT NULL,
    updated_at            BIGINT       NOT NULL,
    CONSTRAINT ck_alarm_rule_asset_exceptions_consecutive
        CHECK (consecutive_readings BETWEEN 1 AND 20),
    CONSTRAINT ck_alarm_rule_asset_exceptions_clear_after
        CHECK (clear_after_readings IS NULL OR clear_after_readings BETWEEN 1 AND 20)
);

-- One exception per asset and parameter, whichever rule it sits on. Evaluation looks
-- the pair up and uses the row only when it belongs to the rule that governs the parameter.
CREATE UNIQUE INDEX uq_alarm_rule_asset_exceptions_asset_field
    ON alarm_rule_asset_exceptions (asset_id, field_definition_id);

CREATE INDEX idx_alarm_rule_asset_exceptions_rule
    ON alarm_rule_asset_exceptions (alarm_rule_id);
