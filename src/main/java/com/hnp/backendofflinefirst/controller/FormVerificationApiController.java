package com.hnp.backendofflinefirst.controller;

import com.hnp.backendofflinefirst.dto.FormVerificationDtos;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.FormVerificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

/**
 * Looking an approved filing up by its number on the tablet (V74, roadmap §60). Online only, by
 * design: a permit's validity is the server's answer now, so nothing here is cached by the client
 * or any proxy ({@code no-store}), and the PWA clears a result when it loses the server.
 *
 * <p>The profile list reuses the lookup's authority: it is what the lookup needs to draw its page
 * (security.md §4).
 */
@RestController
@RequestMapping("/api/form-verifications")
@RequiredArgsConstructor
public class FormVerificationApiController {

    private final FormVerificationService verificationService;

    @GetMapping("/profiles")
    @PreAuthorize("hasAuthority('POST:/api/form-verifications')")
    public ResponseEntity<List<FormVerificationDtos.Profile>> profiles() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(verificationService.profiles(SecurityUtils.currentUserId()));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POST:/api/form-verifications')")
    public ResponseEntity<FormVerificationDtos.LookupResult> lookup(@RequestBody FormVerificationDtos.LookupRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("The form number is not valid.");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(verificationService.lookup(SecurityUtils.currentUserId(), request.number(), request.method(),
                        request.formId()));
    }

    @PostMapping("/uses")
    @PreAuthorize("hasAuthority('POST:/api/form-verifications/uses')")
    public ResponseEntity<FormVerificationDtos.UseResult> recordUse(@RequestBody FormVerificationDtos.UseRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(verificationService.recordUse(SecurityUtils.currentUserId(), request));
    }

    /**
     * A photograph for one stage field of one lookup (V75), uploaded before the use that names it.
     * Reuses {@code POST:/api/form-verifications/uses}: whoever may record a use may attach its
     * photographs (security.md §4). {@code id} is client-minted; re-sending it returns the stored row.
     */
    @PostMapping(path = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('POST:/api/form-verifications/uses')")
    public ResponseEntity<FormVerificationDtos.StageFile> uploadStageFile(@RequestParam("id") String id,
                                                                         @RequestParam("checkId") Long checkId,
                                                                         @RequestParam("stage") String stage,
                                                                         @RequestParam("fieldKey") String fieldKey,
                                                                         @RequestParam(value = "width", required = false) Integer width,
                                                                         @RequestParam(value = "height", required = false) Integer height,
                                                                         @RequestParam("file") MultipartFile file) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(verificationService.uploadStageFile(SecurityUtils.currentUserId(), id, checkId, stage, fieldKey,
                        file.getInputStream(), width, height));
    }

    /**
     * Searches the reference list a stage field names (2026-12-20), through the caller's own recent
     * lookup. Reuses {@code POST:/api/form-verifications/uses}, like {@code /files}: whoever may record
     * the stage may choose its values (security.md §4).
     */
    @GetMapping("/checks/{checkId}/list-items")
    @PreAuthorize("hasAuthority('POST:/api/form-verifications/uses')")
    public ResponseEntity<List<FormVerificationDtos.StageListItem>> searchStageList(@PathVariable Long checkId,
                                                                                   @RequestParam("stage") String stage,
                                                                                   @RequestParam("fieldKey") String fieldKey,
                                                                                   @RequestParam(value = "q", required = false) String q) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(verificationService.searchStageList(SecurityUtils.currentUserId(), checkId, stage, fieldKey, q));
    }

    /** Searches assets across the plant for a stage's asset field (2026-12-20); guarded as above. */
    @GetMapping("/checks/{checkId}/assets")
    @PreAuthorize("hasAuthority('POST:/api/form-verifications/uses')")
    public ResponseEntity<List<FormVerificationDtos.StageAsset>> searchStageAssets(@PathVariable Long checkId,
                                                                                  @RequestParam("stage") String stage,
                                                                                  @RequestParam("fieldKey") String fieldKey,
                                                                                  @RequestParam(value = "q", required = false) String q) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(verificationService.searchStageAssets(SecurityUtils.currentUserId(), checkId, stage, fieldKey, q));
    }
}
