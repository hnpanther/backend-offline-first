-- Issue R-13: a tablet session may also end when its sign-in token expires, offline too.
--
-- Online, an expired token already ends the session. Offline the tablet keeps it, so an operator
-- in a dead zone is not thrown out mid-round; the cost is that the next person to pick the tablet
-- up records readings under the previous operator's name. With the token's life set to a shift
-- (auth.jwt.expiry_minutes), this ends the session at the shift boundary.
--
-- Read by the tablet only, delivered on bootstrap beside the V28 ceiling. The lock signs out and
-- deletes nothing. Seeded off: a lock stops work, and that is the plant's decision.
INSERT INTO app_settings (setting_key, value, updated_at) VALUES
('device.offline_session_end_at_token_expiry', 'false', 0),
('device.offline_session_token_grace_minutes', '60', 0)
ON CONFLICT (setting_key) DO NOTHING;
