-- =============================================================================
-- V72 — a button may send the standard envelope and mapped keys together (2026-12-14)
--
-- «ارتباط با سامانه‌های دیگر» (V71) offered two bodies: STANDARD, our need.action.requested.v1
-- envelope, and MAPPED, the target's own key names. A MAPPED body could already carry the envelope
-- nested under one key (body_mapping.standardAt), but not the envelope as a STANDARD button sends
-- it. BOTH is that: the envelope at the top level, unchanged, with the mapped keys beside it. A
-- mapped path may not begin with one of the envelope's top-level keys (specversion, id, type,
-- source, time, subject, data) — refused when the button is saved — so a receiver that reads the
-- envelope reads exactly what a STANDARD button would have sent.
--
-- Only the two CHECKs widen. Every existing row keeps its value and is still valid; a BOTH button
-- has rows, exactly like a MAPPED one, so ck_outbound_actions_mapped_has_rows (STANDARD or a
-- mapping) needs no change. need_action_requests.body_shape copies the button's shape at the press.
-- =============================================================================

ALTER TABLE outbound_actions DROP CONSTRAINT ck_outbound_actions_body_shape;
ALTER TABLE outbound_actions ADD CONSTRAINT ck_outbound_actions_body_shape
    CHECK (body_shape IN ('STANDARD', 'MAPPED', 'BOTH'));

ALTER TABLE need_action_requests DROP CONSTRAINT ck_need_action_requests_body_shape;
ALTER TABLE need_action_requests ADD CONSTRAINT ck_need_action_requests_body_shape
    CHECK (body_shape IN ('STANDARD', 'MAPPED', 'BOTH'));
