-- V65: alarm rules for one asset, and whether an asset still follows the general rules.
--
-- Until now a parameter had exactly one governing rule: the specific rule that lists its field
-- definition (V18), else the default. That is a class-wide answer — every pump of a class shares
-- it. V65 adds a third kind, a rule for ONE asset on one or more of its parameters, and a per-asset
-- switch that says whether the asset's OTHER parameters still follow the class and default rules.
--
-- Which rule governs (asset A, parameter P), in order (docs/alarms.md §2):
--   1. A's asset rule that lists P — active or not: switched off, it silences P on A.
--   2. When A follows only its own rules (alarm_asset_settings.own_rules_only), nothing.
--   3. The specific rule that lists P — active or not.
--   4. The default rule, when it is active and P can carry a severity.
--
-- Nothing existing changes meaning: no asset rule and no settings row is exactly the V18 answer.
-- An alarm's identity stays (asset_id, field_definition_id), so one live alarm per pair still
-- holds whichever rule raised it.

-- 1. The third scope. An asset rule names its asset; the other two never do.
ALTER TABLE alarm_rules DROP CONSTRAINT ck_alarm_rules_scope;
ALTER TABLE alarm_rules
    ADD CONSTRAINT ck_alarm_rules_scope CHECK (scope IN ('ALL_FIELDS', 'FIELDS', 'ASSET_FIELDS'));

ALTER TABLE alarm_rules ADD COLUMN asset_id BIGINT;
ALTER TABLE alarm_rules
    ADD CONSTRAINT fk_alarm_rules_asset FOREIGN KEY (asset_id)
        REFERENCES asset_entries (id) ON DELETE CASCADE;
ALTER TABLE alarm_rules
    ADD CONSTRAINT ck_alarm_rules_asset_scope CHECK ((scope = 'ASSET_FIELDS') = (asset_id IS NOT NULL));

-- The target of the composite foreign key below, so a parameter row can never name an asset
-- other than its rule's. NULL asset_id rows never collide (NULLs are distinct).
ALTER TABLE alarm_rules ADD CONSTRAINT uq_alarm_rules_id_asset UNIQUE (id, asset_id);
CREATE INDEX idx_alarm_rules_asset ON alarm_rules (asset_id) WHERE asset_id IS NOT NULL;

-- 2. The parameters of an asset rule. A pair (asset, parameter) is listed by at most one asset
--    rule, so «which asset rule governs» is never a tie — the asset-level twin of
--    uq_alarm_rule_fields_field. Keyed by field definition, like every alarm.
CREATE TABLE alarm_rule_asset_fields (
    alarm_rule_id       BIGINT NOT NULL,
    asset_id            BIGINT NOT NULL,
    field_definition_id BIGINT NOT NULL,
    CONSTRAINT pk_alarm_rule_asset_fields PRIMARY KEY (alarm_rule_id, field_definition_id),
    CONSTRAINT uq_alarm_rule_asset_fields_asset_field UNIQUE (asset_id, field_definition_id),
    CONSTRAINT fk_alarm_rule_asset_fields_rule FOREIGN KEY (alarm_rule_id, asset_id)
        REFERENCES alarm_rules (id, asset_id) ON DELETE CASCADE,
    CONSTRAINT fk_alarm_rule_asset_fields_field FOREIGN KEY (field_definition_id)
        REFERENCES field_definitions (id) ON DELETE CASCADE
);

COMMENT ON TABLE alarm_rule_asset_fields IS
    'The parameters an ASSET_FIELDS alarm rule governs on its one asset. A pair (asset, parameter) '
    'is listed by at most one asset rule; that rule then governs it ahead of any class or default rule.';

-- 3. Whether an asset follows only its own rules. No row means it follows the class and default
--    rules for every parameter its own rules do not list — the behaviour before V65.
CREATE TABLE alarm_asset_settings (
    asset_id           BIGINT  NOT NULL PRIMARY KEY
        REFERENCES asset_entries (id) ON DELETE CASCADE,
    own_rules_only     BOOLEAN NOT NULL,
    updated_by_user_id BIGINT,
    updated_at         BIGINT  NOT NULL
);

COMMENT ON TABLE alarm_asset_settings IS
    'Per asset: own_rules_only = true means only the asset''s own alarm rules apply to it; its other '
    'parameters raise nothing. No row = the class and default rules apply as well.';
