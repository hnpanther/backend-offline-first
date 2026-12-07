-- Roadmap §58 A: an asset field may let a connected filer search every active asset in the plant.
--
-- Before this, the picker searched one unit's tree or the user's templates, so `%term%` over a few
-- thousand rows was a cheap sequential read. Across a plant of 235,000 assets the same predicate
-- scans the whole table: measured at 170 ms for a term that matches nothing, on every keystroke of
-- every picker. Three bounded index paths replace it:
--
--   1. exact code or tag     — the existing unique indexes on lower(asset_code) / lower(nfc_tag_id);
--   2. code or tag prefix    — the two "C"-collation indexes below. A "C" collation lets one index
--                              serve both `LIKE 'ab%'` and `ORDER BY`, so even a prefix matching the
--                              whole plant stops after the first page (measured 1 ms);
--   3. contains, 3+ letters  — a trigram index on the normalised code, names and tag (measured 3 ms
--                              for a term matching 17,000 assets, 0.1 ms for one matching none).
--
-- asset_search_norm is PersianSearchNormalizer in SQL: Arabic yeh, alef maksura and kaf to their
-- Persian forms; ZWNJ, ZWJ, tatweel and harakat removed; Persian and Arabic-Indic digits to Latin;
-- lower case; whitespace runs to one space; trimmed. The Java side normalises the search term with
-- PersianSearchNormalizer, and AssetSearchNormalisationIntegrationTest runs this function over the
-- same src/test/js/persian-search-cases.json, so a term and the indexed text cannot disagree.
CREATE FUNCTION asset_search_norm(value text) RETURNS text
    LANGUAGE sql IMMUTABLE PARALLEL SAFE
AS $$
SELECT btrim(regexp_replace(
           lower(translate(coalesce(value, ''),
               'يىك۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩' || U&'\200C\200D\0640\064B\064C\064D\064E\064F\0650\0651\0652\0653\0654\0655\0656\0657\0658\0659\065A\065B\065C\065D\065E\065F\0670',
               'ییک01234567890123456789')),
           U&'[\0009\000A\000B\000C\000D\0020\00A0\1680\2000-\200A\2028\2029\202F\205F\3000\FEFF]+', ' ', 'g'))
$$;

CREATE INDEX idx_asset_entries_active_code_prefix
    ON asset_entries ((lower(asset_code) COLLATE "C"))
    WHERE active;

CREATE INDEX idx_asset_entries_active_tag_prefix
    ON asset_entries ((lower(nfc_tag_id) COLLATE "C"))
    WHERE active AND nfc_tag_id IS NOT NULL;

-- pg_trgm ships with PostgreSQL's contrib modules and is a trusted extension, so the database owner
-- may create it. An installation without contrib still upgrades: the contains path then reads the
-- table sequentially, which is correct and slower. deployment.md says how to add it afterwards.
DO $$
BEGIN
    BEGIN
        CREATE EXTENSION IF NOT EXISTS pg_trgm;
    EXCEPTION WHEN OTHERS THEN
        RAISE NOTICE 'pg_trgm is not available (%); plant-wide asset search falls back to a sequential scan', SQLERRM;
    END;
    IF EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'pg_trgm') THEN
        EXECUTE $idx$
            CREATE INDEX idx_asset_entries_active_search_trgm
                ON asset_entries USING gin (asset_search_norm(
                    asset_code || ' ' || coalesce(asset_name, '') || ' '
                    || coalesce(asset_name_fa, '') || ' ' || coalesce(nfc_tag_id, '')) gin_trgm_ops)
                WHERE active
        $idx$;
    END IF;
END $$;
