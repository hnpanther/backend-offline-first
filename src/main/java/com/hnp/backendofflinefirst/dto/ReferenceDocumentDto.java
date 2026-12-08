package com.hnp.backendofflinefirst.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.hnp.backendofflinefirst.entity.ReferenceDocument;
import com.hnp.backendofflinefirst.entity.ReferenceDocumentLink;

/**
 * One reference document as an owner shows it (V60): what the list needs, never the bytes and
 * never the storage key. The round bundle and the form carry a list of these — a few hundred
 * bytes each — so the tablet knows offline which documents exist; opening one is online only.
 *
 * <p>{@code ownerType} / {@code ownerId} say which owner put it on the list (the round's
 * template, one of its assets, or that asset's class), so the tablet can show it in the right
 * place. The bytes are fetched through that owner's path, never by document id alone.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReferenceDocumentDto(Long id,
                                   String title,
                                   String description,
                                   String fileName,
                                   long sizeBytes,
                                   int revision,
                                   String ownerType,
                                   Long ownerId,
                                   Long uploadedAt) {

    public static ReferenceDocumentDto of(ReferenceDocument document, ReferenceDocumentLink link) {
        return new ReferenceDocumentDto(document.getId(), document.getTitle(), document.getDescription(),
                document.getFileName(), document.getSizeBytes(), document.getRevision(),
                link.getOwnerType().name(), link.getOwnerId(), document.getUploadedAt());
    }
}
