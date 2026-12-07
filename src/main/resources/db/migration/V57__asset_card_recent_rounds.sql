-- Items 3 and 5 of the 2026-12-07 request: an asset card beside every asset being filled.
--
-- The card shows the asset's criticality (V40), its operational status, its live alarms and its
-- last accepted rounds. Only the count of rounds is a setting: it travels with every round in an
-- inbox, for every asset that round names, so it is bounded (0–10) and edited in «تنظیمات».
-- Zero keeps the card without history. The history itself needs no new storage: it is read
-- through idx_entries_accepted_history (V47), one bounded index scan per asset.
INSERT INTO app_settings (setting_key, value, updated_at) VALUES
('asset_card.recent_rounds', '3', 0)
ON CONFLICT (setting_key) DO NOTHING;
