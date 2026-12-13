package com.hnp.backendofflinefirst.ui;

import com.hnp.backendofflinefirst.dto.SelectOptionDto;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.service.AssetAccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The searchable asset filter on the alarm and maintenance-need lists (2026-12-12).
 *
 * <p>Both lists are scoped by the row's unit; the picker offers the assets the caller may report
 * on ({@link AssetAccessService#findReportableAssets}), so it never names an asset outside the
 * caller's scope, and choosing one only narrows a list that is already scoped. Each list's
 * options endpoint reuses that list's own authority (security.md §4).
 */
@Component
@RequiredArgsConstructor
public class AssetFilterSupport {

    /** The most options one search returns — a picker, not a directory download. */
    static final int MAX_OPTIONS = 50;

    private final AssetAccessService assetAccessService;

    /** Up to {@code limit} assets matching {@code q} by code or name, within the caller's scope. */
    public List<SelectOptionDto> options(String q, int limit) {
        int safeLimit = Math.clamp(limit, 1, MAX_OPTIONS);
        return assetAccessService.findReportableAssets(q, PageRequest.of(0, safeLimit)).getContent().stream()
                .map(asset -> SelectOptionDto.of(String.valueOf(asset.getId()), label(asset)))
                .toList();
    }

    /**
     * The chosen asset's label for the picker, or {@code null} when the caller may not see it —
     * then the page shows only its id, exactly as before the picker existed.
     */
    public String labelOf(Long assetId) {
        return assetId == null ? null : assetAccessService.findReportable(assetId).map(AssetFilterSupport::label).orElse(null);
    }

    /** {@code code — name}, the Persian name when there is one. */
    public static String label(AssetEntry asset) {
        String name = asset.getAssetNameFa() != null && !asset.getAssetNameFa().isBlank()
                ? asset.getAssetNameFa() : asset.getAssetName();
        return asset.getAssetCode() + " — " + name;
    }
}
