-- =============================================================================
-- V84 — a webhook event for a repeated breach, and several main supervisors per unit (2026-12-29)
--
-- 1. A live alarm that breaches again now sends ALARM_REPEATED. Until now only a new alarm and a
--    rise in severity were sent, so the second breach of an open alarm reached nobody. A receiver
--    with no event listed gets every event, this one included; one that lists events must tick it.
--
-- 2. «سرپرست اصلی» may be more than one person of a unit. An alarm names every main supervisor,
--    and of the others only those whose shift is the shift of whoever completed the round. Existing
--    marks are kept; nobody is marked by this file.
-- =============================================================================

ALTER TABLE alarm_webhook_endpoints DROP CONSTRAINT ck_alarm_webhook_endpoints_events;
ALTER TABLE alarm_webhook_endpoints ADD CONSTRAINT ck_alarm_webhook_endpoints_events CHECK (
    event_types IS NULL
    OR event_types ~ '^(ALARM_RAISED|ALARM_ESCALATED|ALARM_REPEATED)(,(ALARM_RAISED|ALARM_ESCALATED|ALARM_REPEATED))*$');

DROP INDEX ux_unit_supervisors_primary;
