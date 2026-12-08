package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.ReferenceDocumentOwnerType;
import com.hnp.backendofflinefirst.entity.ReferenceDocument;
import com.hnp.backendofflinefirst.repository.ReferenceDocumentLinkRepository;
import com.hnp.backendofflinefirst.repository.ReferenceDocumentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Removes an owner's reference-document links when the owner itself is deleted (V60). Its own
 * component, holding only the two repositories, because the services that delete a template, a
 * form, an asset or a class are the same services {@link ReferenceDocumentService} asks about
 * access — calling it from them would be a cycle.
 *
 * <p>A document left with no owner is withdrawn ({@code active = false}), never deleted: its row
 * and its bytes stay as the record of what was published.
 */
@Component
@RequiredArgsConstructor
public class ReferenceDocumentLinkCleaner {

    private final ReferenceDocumentLinkRepository linkRepository;
    private final ReferenceDocumentRepository documentRepository;

    /**
     * Joins the caller's delete when it has a transaction, so the links go if and only if the
     * owner goes; a caller without one (the class delete, each item of a bulk delete) calls it
     * after its delete succeeded, so a refused delete leaves the links alone.
     */
    @Transactional
    public void unlinkOwner(ReferenceDocumentOwnerType type, Long ownerId) {
        if (ownerId == null) {
            return;
        }
        List<Long> documentIds = linkRepository.documentIdsOf(type, ownerId);
        if (documentIds.isEmpty()) {
            return;
        }
        linkRepository.deleteByOwner(type, ownerId);
        long now = System.currentTimeMillis();
        for (Long documentId : documentIds) {
            if (linkRepository.countByDocumentId(documentId) == 0) {
                documentRepository.findById(documentId).filter(ReferenceDocument::isActive).ifPresent(document -> {
                    document.setActive(false);
                    document.setUpdatedAt(now);
                });
            }
        }
    }
}
