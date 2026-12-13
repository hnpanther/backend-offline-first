package com.hnp.backendofflinefirst.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Where an asset sits, as the codes another system files it under (2026-12-13): its sub-function's
 * code and tag, and the main function, system and location above it — each only when the asset
 * has one. Sent with every asset an outbound message names (the alarm webhook, a need's external
 * request), because a CMMS files work by those codes, not by our numeric ids.
 *
 * <p>One query for any number of assets: a sub-function carries every ancestor id
 * (docs/hierarchy.md, «Ancestry is denormalised»), so this is one join per level and never a walk
 * up the tree. A system or location that is itself nested is named by its own code; its parents
 * are not sent.
 */
@Service
@RequiredArgsConstructor
public class AssetHierarchyCodes {

    /** Ids per query; a larger set is read in slices so the IN list stays bounded. */
    static final int SLICE = 500;

    private final NamedParameterJdbcTemplate jdbc;

    /** The codes of one asset's place; every part may be null. */
    public record Codes(String subFunctionCode, String subFunctionTag, String mainFunctionCode,
                        String systemCode, String locationCode) {

        public static final Codes NONE = new Codes(null, null, null, null, null);

        /**
         * The JSON part, in a fixed order. A level the asset does not have is left out rather than
         * sent as null, so a receiver can tell «no main function» from «main function without a
         * code» — which cannot happen — without a second rule.
         */
        public Map<String, Object> toPayload() {
            Map<String, Object> part = new LinkedHashMap<>();
            putIfPresent(part, "subFunctionCode", subFunctionCode);
            putIfPresent(part, "subFunctionTag", subFunctionTag);
            putIfPresent(part, "mainFunctionCode", mainFunctionCode);
            putIfPresent(part, "systemCode", systemCode);
            putIfPresent(part, "locationCode", locationCode);
            return part;
        }

        private static void putIfPresent(Map<String, Object> part, String key, String value) {
            if (value != null && !value.isBlank()) {
                part.put(key, value);
            }
        }
    }

    @Transactional(readOnly = true)
    public Codes forAsset(Long assetId) {
        if (assetId == null) {
            return Codes.NONE;
        }
        return forAssets(List.of(assetId)).getOrDefault(assetId, Codes.NONE);
    }

    /** By asset id; an asset that does not exist is absent from the map. */
    @Transactional(readOnly = true)
    public Map<Long, Codes> forAssets(Collection<Long> assetIds) {
        if (assetIds == null || assetIds.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = List.copyOf(assetIds.stream().filter(Objects::nonNull)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new)));
        Map<Long, Codes> out = new HashMap<>();
        for (int from = 0; from < ids.size(); from += SLICE) {
            Set<Long> slice = new LinkedHashSet<>(ids.subList(from, Math.min(ids.size(), from + SLICE)));
            jdbc.query("""
                    SELECT a.id, sf.code AS sf_code, sf.tag AS sf_tag, mf.code AS mf_code,
                           ps.code AS system_code, l.code AS location_code
                    FROM asset_entries a
                    LEFT JOIN sub_functions sf ON sf.id = a.sub_function_id
                    LEFT JOIN main_functions mf ON mf.id = sf.main_function_id
                    LEFT JOIN plant_systems ps ON ps.id = sf.system_id
                    LEFT JOIN locations l ON l.id = sf.location_id
                    WHERE a.id IN (:ids)
                    """, new MapSqlParameterSource("ids", slice), rs -> {
                out.put(rs.getLong("id"), new Codes(rs.getString("sf_code"), rs.getString("sf_tag"),
                        rs.getString("mf_code"), rs.getString("system_code"), rs.getString("location_code")));
            });
        }
        return out;
    }
}
