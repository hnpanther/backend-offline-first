-- Read-only instruction text on a class, an asset, a template and a custom log sheet.
-- V62 allowed only FORM and pointed owner_id at form_definitions. A class id is not a form id,
-- so the foreign key has to go. The service checks that the owner exists. Deleting a form or a
-- template deletes its texts in the same transaction.

ALTER TABLE instruction_blocks DROP CONSTRAINT fk_instruction_blocks_form;

ALTER TABLE instruction_blocks DROP CONSTRAINT ck_instruction_blocks_owner;

ALTER TABLE instruction_blocks ADD CONSTRAINT ck_instruction_blocks_owner
    CHECK (owner_type IN ('FORM', 'CLASS', 'ASSET', 'TEMPLATE', 'LOG_SHEET'));

-- Frozen with the round, the same way its field definitions are. Null when the round has no
-- instruction. A later edit of the class, the asset or the template does not rewrite it.
ALTER TABLE log_sheets ADD COLUMN layout_snapshot JSONB;
