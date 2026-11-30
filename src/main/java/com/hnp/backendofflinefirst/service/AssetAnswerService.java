package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AssetValues;
import com.hnp.backendofflinefirst.domain.FieldCaptureSupport;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Stamps an asset answer into the stored object on every form write. A known equipment
 * row takes the server's code and label. An offline field may keep raw evidence when the
 * equipment cannot be resolved. An online-only field may not.
 */
@Service
@RequiredArgsConstructor
public class AssetAnswerService {

    private final AssetFieldQueryService queryService;
    private final AssetAccessService assetAccessService;

    public Map<String, Object> stamp(Map<String, Object> formData, Map<String, Object> previous,
                                     List<FieldDefinition> defs) {
        if (formData == null || formData.isEmpty() || defs == null || defs.isEmpty()) {
            return formData;
        }
        List<FieldDefinition> assetDefs = new ArrayList<>();
        for (FieldDefinition def : defs) {
            if (def != null && def.getKey() != null && AssetValues.isAssetField(def.getDataType())
                    && formData.containsKey(def.getKey())) {
                assetDefs.add(def);
            }
        }
        if (assetDefs.isEmpty()) {
            return formData;
        }
        Set<Long> unitIds = assetAccessService.visibleUnitIds();
        Map<String, Object> out = new LinkedHashMap<>(formData);
        for (FieldDefinition def : assetDefs) {
            Object raw = formData.get(def.getKey());
            AssetValues.Incoming incoming = AssetValues.parse(raw);
            if (incoming == null) {
                continue;
            }
            if (incoming.isBlank()) {
                out.remove(def.getKey());
                continue;
            }
            Map<String, Object> kept = unchanged(previous == null ? null : previous.get(def.getKey()), incoming);
            if (kept != null) {
                out.put(def.getKey(), kept);
                continue;
            }
            AssetEntry asset = queryService.resolve(def.getDataType(), def.getValidation(), unitIds, incoming);
            if (asset != null) {
                out.put(def.getKey(), AssetValues.resolved(
                        asset.getId(), asset.getAssetCode(), asset.getAssetName(), asset.getNfcTagId(),
                        asset.getClassId(), asset.getSubFunctionId(), capture(incoming)));
                continue;
            }
            if (FieldCaptureSupport.isOnlineOnly(def.getDataType(), def.getValidation())) {
                throw new IllegalArgumentException(
                        "Asset is outside this field's coverage: " + shown(incoming));
            }
            out.put(def.getKey(), AssetValues.awaiting(incoming.rawCode(), incoming.rawTag(), capture(incoming)));
        }
        return out;
    }

    private static Map<String, Object> unchanged(Object previous, AssetValues.Incoming incoming) {
        if (!(previous instanceof Map<?, ?> map)) {
            return null;
        }
        Object id = map.get(AssetValues.KEY_ASSET_ID);
        if (incoming.assetId() != null && id instanceof Number number
                && number.longValue() == incoming.assetId()
                && AssetValues.RESOLVED.equals(String.valueOf(map.get(AssetValues.KEY_RESOLUTION)))) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, value) -> copy.put(String.valueOf(key), value));
            return copy;
        }
        return null;
    }

    private static String capture(AssetValues.Incoming incoming) {
        String method = incoming.captureMethod();
        if (method == null) {
            return incoming.assetId() != null ? "SEARCH" : "MANUAL";
        }
        return switch (method.toUpperCase()) {
            case "NFC", "QR", "BARCODE", "SCAN", "SEARCH", "MANUAL", "DIRECTORY" -> method.toUpperCase();
            default -> "MANUAL";
        };
    }

    private static String shown(AssetValues.Incoming incoming) {
        if (incoming.rawCode() != null) {
            return incoming.rawCode();
        }
        if (incoming.rawTag() != null) {
            return incoming.rawTag();
        }
        return Objects.toString(incoming.assetId(), "");
    }
}
