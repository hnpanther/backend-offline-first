package com.hnp.backendofflinefirst.controller;

import com.hnp.backendofflinefirst.service.ReferenceDocumentService;
import com.hnp.backendofflinefirst.service.TabletVisibility;
import com.hnp.backendofflinefirst.web.support.ReferenceDocumentResponses;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The tablet's two ways to a reference document (V60), each through the owner that listed it.
 * Each reuses the authority of the thing it explains — the round's bundle, the form's definition
 * (docs/security.md §4) — and both are closed while the tablet does not show documents (V83).
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class ReferenceDocumentApiController {

    private final ReferenceDocumentService documents;
    private final TabletVisibility tabletVisibility;

    /** A document of the round's template, of one of its assets, or of such an asset's class. */
    @GetMapping("/log-sheets/{id}/documents/{documentId}")
    @PreAuthorize("hasAuthority('GET:/api/log-sheets/{id}/bundle')")
    public ResponseEntity<Resource> forRound(@PathVariable Long id, @PathVariable Long documentId) {
        tabletVisibility.requireDocuments();
        return ReferenceDocumentResponses.stream(() -> documents.openForRound(id, documentId));
    }

    /** A document of a form the caller may fill. */
    @GetMapping("/forms/{id}/documents/{documentId}")
    @PreAuthorize("hasAuthority('GET:/api/forms/{id}')")
    public ResponseEntity<Resource> forForm(@PathVariable Long id, @PathVariable Long documentId) {
        tabletVisibility.requireDocuments();
        return ReferenceDocumentResponses.stream(() -> documents.openForForm(id, documentId));
    }
}
