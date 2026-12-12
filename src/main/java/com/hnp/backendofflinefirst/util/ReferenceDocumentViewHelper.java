package com.hnp.backendofflinefirst.util;

import com.hnp.backendofflinefirst.domain.ReferenceDocumentOwnerType;
import com.hnp.backendofflinefirst.dto.ReferenceDocumentDto;
import org.springframework.stereotype.Component;

import java.text.NumberFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Picks a round's reference documents apart for the panel (V60): the template's go in the
 * round's header, an asset's own and its class's on that asset. Every method accepts null —
 * a page that was given no list shows none.
 */
@Component("referenceDocumentView")
public class ReferenceDocumentViewHelper {

    public List<ReferenceDocumentDto> forTemplate(List<ReferenceDocumentDto> documents) {
        if (documents == null) {
            return List.of();
        }
        return documents.stream().filter(d -> ReferenceDocumentOwnerType.TEMPLATE.name().equals(d.ownerType())).toList();
    }

    /** The asset's own documents, then its class's; one entry per document. */
    public List<ReferenceDocumentDto> forAsset(List<ReferenceDocumentDto> documents, Long assetId, Long classId) {
        if (documents == null) {
            return List.of();
        }
        Map<Long, ReferenceDocumentDto> byId = new LinkedHashMap<>();
        for (ReferenceDocumentDto d : documents) {
            if (ReferenceDocumentOwnerType.ASSET.name().equals(d.ownerType()) && d.ownerId().equals(assetId)) {
                byId.putIfAbsent(d.id(), d);
            }
        }
        for (ReferenceDocumentDto d : documents) {
            if (ReferenceDocumentOwnerType.ASSET_CLASS.name().equals(d.ownerType()) && d.ownerId().equals(classId)) {
                byId.putIfAbsent(d.id(), d);
            }
        }
        return List.copyOf(byId.values());
    }

    /**
     * The documents of one owner type, grouped by owner in first-seen order: on the round's detail
     * page each class's documents are listed once under the class, and each asset's own under the
     * asset, instead of a class manual repeated on every pump of that class.
     *
     * @param ownerType {@code ASSET} or {@code ASSET_CLASS}
     */
    public Map<Long, List<ReferenceDocumentDto>> byOwner(List<ReferenceDocumentDto> documents, String ownerType) {
        Map<Long, List<ReferenceDocumentDto>> grouped = new LinkedHashMap<>();
        if (documents == null) {
            return grouped;
        }
        for (ReferenceDocumentDto d : documents) {
            if (ownerType != null && ownerType.equals(d.ownerType()) && d.ownerId() != null) {
                grouped.computeIfAbsent(d.ownerId(), id -> new java.util.ArrayList<>()).add(d);
            }
        }
        return grouped;
    }

    /** «۲٫۴ مگابایت», «۸۰۰ کیلوبایت» — the size an operator weighs before opening it on a slow link. */
    public String sizeLabel(long bytes) {
        NumberFormat format = NumberFormat.getNumberInstance(Locale.forLanguageTag("fa-IR"));
        format.setMaximumFractionDigits(1);
        if (bytes >= 1024L * 1024L) {
            return format.format(bytes / (1024.0 * 1024.0)) + " مگابایت";
        }
        return format.format(Math.max(1, Math.round(bytes / 1024.0))) + " کیلوبایت";
    }

    public String ownerLabel(String ownerType) {
        try {
            return ReferenceDocumentOwnerType.valueOf(ownerType).labelFa();
        } catch (IllegalArgumentException | NullPointerException e) {
            return "";
        }
    }
}
