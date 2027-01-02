package com.hnp.backendofflinefirst.controller;

import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.dto.RecordActionDtos;
import com.hnp.backendofflinefirst.entity.OutboundRequest;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Question;
import com.hnp.backendofflinefirst.service.outbound.OutboundRequestService;
import com.hnp.backendofflinefirst.service.outbound.OutboundRequestService.Presser;
import com.hnp.backendofflinefirst.service.outbound.OutboundRequestService.RecordView;
import com.hnp.backendofflinefirst.ui.DeliveryErrorText;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Buttons to other systems on the tablet (V89). Online only and only for a record the server already
 * holds: the tablet never queues a press and never speaks to another system itself, so nothing here
 * may be cached ({@code no-store}). An asset of a round is named by its asset id, the one id both
 * sides know.
 */
@RestController
@RequiredArgsConstructor
public class RecordActionApiController {

    private final OutboundRequestService requestService;
    private final LogSheetEntryRepository entryRepository;
    private final ReferenceLabelService labelService;

    @GetMapping("/api/form-submissions/{id}/actions")
    @PreAuthorize("hasAuthority('GET:/api/form-submissions/{id}/actions')")
    public ResponseEntity<RecordActionDtos.RecordActions> ofFiling(@PathVariable Long id,
            @RequestParam(name = "pressed", required = false) List<UUID> pressed) {
        return view(OutboundSubjectType.FORM_SUBMISSION, id, pressed);
    }

    @PostMapping("/api/form-submissions/{id}/actions/{actionId}")
    @PreAuthorize("hasAuthority('POST:/api/form-submissions/{id}/actions/{actionId}')")
    public ResponseEntity<RecordActionDtos.Request> pressOnFiling(@PathVariable Long id, @PathVariable Long actionId,
                                                                  @RequestBody RecordActionDtos.Press press) {
        return press(OutboundSubjectType.FORM_SUBMISSION, id, actionId, press);
    }

    @GetMapping("/api/log-sheets/{id}/actions")
    @PreAuthorize("hasAuthority('GET:/api/log-sheets/{id}/actions')")
    public ResponseEntity<RecordActionDtos.RecordActions> ofRound(@PathVariable Long id,
            @RequestParam(name = "pressed", required = false) List<UUID> pressed) {
        return view(OutboundSubjectType.LOG_SHEET, id, pressed);
    }

    @PostMapping("/api/log-sheets/{id}/actions/{actionId}")
    @PreAuthorize("hasAuthority('POST:/api/log-sheets/{id}/actions/{actionId}')")
    public ResponseEntity<RecordActionDtos.Request> pressOnRound(@PathVariable Long id, @PathVariable Long actionId,
                                                                 @RequestBody RecordActionDtos.Press press) {
        return press(OutboundSubjectType.LOG_SHEET, id, actionId, press);
    }

    @GetMapping("/api/log-sheets/{id}/assets/{assetId}/actions")
    @PreAuthorize("hasAuthority('GET:/api/log-sheets/{id}/assets/{assetId}/actions')")
    public ResponseEntity<RecordActionDtos.RecordActions> ofRoundAsset(@PathVariable Long id, @PathVariable Long assetId,
            @RequestParam(name = "pressed", required = false) List<UUID> pressed) {
        return view(OutboundSubjectType.LOG_SHEET_ASSET, entryId(id, assetId), pressed);
    }

    @PostMapping("/api/log-sheets/{id}/assets/{assetId}/actions/{actionId}")
    @PreAuthorize("hasAuthority('POST:/api/log-sheets/{id}/assets/{assetId}/actions/{actionId}')")
    public ResponseEntity<RecordActionDtos.Request> pressOnRoundAsset(@PathVariable Long id, @PathVariable Long assetId,
                                                                      @PathVariable Long actionId,
                                                                      @RequestBody RecordActionDtos.Press press) {
        return press(OutboundSubjectType.LOG_SHEET_ASSET, entryId(id, assetId), actionId, press);
    }

    private Long entryId(Long sheetId, Long assetId) {
        return entryRepository.findFirstByLogSheetIdAndAssetId(sheetId, assetId)
                .orElseThrow(() -> new IllegalArgumentException("این تجهیز در لاگ شیت پیدا نشد.")).getId();
    }

    private ResponseEntity<RecordActionDtos.RecordActions> view(OutboundSubjectType type, Long recordId, List<UUID> pressed) {
        RecordView view = requestService.view(type, recordId, SecurityUtils.currentUserId(), true,
                SecurityUtils.hasPermission(type.tabletPermission()), pressed == null ? List.of() : pressed);
        Map<Long, String> names = labelService.userDisplayNamesFor(
                view.requests().stream().map(OutboundRequest::getRequestedByUserId).toList());
        List<RecordActionDtos.Button> buttons = view.buttons().stream().map(b -> new RecordActionDtos.Button(
                b.action().getId(), b.action().getLabel(), b.targetName(), b.questions().stream().map(RecordActionApiController::question).toList(),
                b.sentLabels(), b.openRequest() == null ? null : request(b.openRequest(), names, view))).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new RecordActionDtos.RecordActions(recordId,
                view.record().closedReason(), buttons, view.requests().stream().map(r -> request(r, names, view)).toList()));
    }

    private ResponseEntity<RecordActionDtos.Request> press(OutboundSubjectType type, Long recordId, Long actionId,
                                                           RecordActionDtos.Press press) {
        if (press == null || press.requestId() == null) {
            throw new IllegalArgumentException("شناسهٔ درخواست فرستاده نشده است؛ برنامهٔ تبلت را به‌روز کنید.");
        }
        Long userId = SecurityUtils.currentUserId();
        OutboundRequest made = requestService.press(type, recordId, actionId, press.answers(), Presser.tablet(userId, press.requestId()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(request(made, labelService.userDisplayNamesFor(List.of(userId)), null));
    }

    private static RecordActionDtos.Question question(Question q) {
        return new RecordActionDtos.Question(q.key(), q.label(), q.kind().name(), q.required(), q.maxLength(),
                q.choices().stream().map(c -> c.label()).toList());
    }

    /** The link another system sent stays in the panel: a tablet opens no page outside the plant's own. */
    private static RecordActionDtos.Request request(OutboundRequest r, Map<Long, String> names, RecordView view) {
        String message = r.getExternalMessage() != null ? r.getExternalMessage() : DeliveryErrorText.wordingOf(r.getLastError());
        UUID id = r.getId();
        return new RecordActionDtos.Request(id, OutboundRequestService.shortId(id), r.getActionLabel(), r.getTargetName(),
                r.getState().name(), r.getState().labelFa(), r.getRequestedAt(), names.get(r.getRequestedByUserId()),
                r.getExternalId(), message, view != null && view.outdated().contains(id));
    }
}
