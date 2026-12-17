package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.controller.integration.IntegrationNotFoundException;
import com.hnp.backendofflinefirst.domain.IntegrationKeyScope;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedEventType;
import com.hnp.backendofflinefirst.domain.NeedActionRequestState;
import com.hnp.backendofflinefirst.entity.ApiKey;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import com.hnp.backendofflinefirst.entity.NeedActionRequest;
import com.hnp.backendofflinefirst.repository.ApiKeyRepository;
import com.hnp.backendofflinefirst.repository.AssetMaintenanceNeedRepository;
import com.hnp.backendofflinefirst.repository.NeedActionRequestRepository;
import com.hnp.backendofflinefirst.security.IntegrationClient;
import com.hnp.backendofflinefirst.service.MaintenanceNeedService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/**
 * A target system reporting what became of a request (V71, roadmap §66 phase 3):
 * {@code POST /integration/v1/need-requests/{id}/status}.
 *
 * <ul>
 *   <li>Only a key an administrator allowed to report («ثبت وضعیت درخواست‌های خارجی»,
 *       {@code api_keys.need_status_write}) — 403 otherwise. The request id is a random UUID
 *       that only its receiver was sent, so a key cannot guess another system's requests.</li>
 *   <li>Three states: {@code ACCEPTED}, {@code REJECTED}, {@code COMPLETED}. Reporting the state
 *       a request already has is a success that writes nothing (a receiver retries); a state that
 *       does not follow is 409.</li>
 *   <li>It never moves the need. {@code COMPLETED} means «done in the other system»; whether the
 *       need is done stays a person's decision in this one.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NeedRequestStatusService {

    public static final Set<NeedActionRequestState> REPORTABLE =
            EnumSet.of(NeedActionRequestState.ACCEPTED, NeedActionRequestState.REJECTED, NeedActionRequestState.COMPLETED);

    private final NeedActionRequestRepository requestRepository;
    private final AssetMaintenanceNeedRepository needRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final MaintenanceNeedService needService;

    public static class StatusConflictException extends RuntimeException {
        public StatusConflictException(String message) {
            super(message);
        }
    }

    /** What the receiver posts. Strings are bounded and stripped of control characters. */
    public record Report(String state, String externalId, String url, String message) {}

    /** What is answered: the request as it now stands. */
    public record Result(String id, String state, String externalId, String url, String message, boolean changed) {}

    @Transactional
    public Result report(String rawId, Report report, IntegrationClient client) {
        ApiKey key = apiKeyRepository.findById(client.apiKeyId())
                .orElseThrow(() -> new IllegalStateException("The authenticated API key no longer exists."));
        if (!key.isNeedStatusWrite()) {
            throw new IntegrationKeyScope.IntegrationScopeException(
                    "This API key may not report the status of need requests.");
        }
        UUID id;
        try {
            id = UUID.fromString(rawId == null ? "" : rawId.trim());
        } catch (IllegalArgumentException e) {
            throw new IntegrationNotFoundException("No need request with this id.");
        }
        if (report == null || report.state() == null) {
            throw new IllegalArgumentException("state is required: ACCEPTED, REJECTED or COMPLETED.");
        }
        NeedActionRequestState wanted = NeedActionRequestState.parse(report.state());
        if (wanted == null || !REPORTABLE.contains(wanted)) {
            throw new IllegalArgumentException("state must be ACCEPTED, REJECTED or COMPLETED.");
        }
        String externalId = clean(report.externalId(), NeedActionDelivery.MAX_EXTERNAL_ID, "externalId");
        String url = clean(report.url(), NeedActionDelivery.MAX_TEXT, "url");
        String message = clean(report.message(), NeedActionDelivery.MAX_TEXT, "message");

        // Locked, so a report racing the delivery's own recording of the POST's answer can
        // neither be overwritten by it nor overwrite it (NeedActionRequestRepository.findByIdForUpdate).
        NeedActionRequest request = requestRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new IntegrationNotFoundException("No need request with this id."));
        NeedActionRequestState current = request.getState();
        if (current == wanted) {
            return result(request, false);
        }
        if (!follows(current, wanted)) {
            throw new StatusConflictException("The request is " + current + "; " + wanted + " does not follow.");
        }
        request.setState(wanted);
        if (externalId != null) {
            request.setExternalId(externalId);
        }
        if (url != null) {
            request.setExternalUrl(url);
        }
        if (message != null) {
            request.setExternalMessage(message);
        }
        request.setUpdatedAt(System.currentTimeMillis());
        requestRepository.save(request);

        AssetMaintenanceNeed need = needRepository.findById(request.getNeedId()).orElse(null);
        if (need != null) {
            String note = request.getActionLabel() + " → " + request.getTargetName()
                    + " (درخواست " + NeedActionRequestService.shortId(request.getId()) + ")"
                    + " — گزارش «" + key.getClientName() + "»"
                    + (request.getExternalId() == null ? "" : " — شماره: " + request.getExternalId())
                    + (message == null ? "" : " — " + message);
            needService.recordEvent(need, switch (wanted) {
                case ACCEPTED -> MaintenanceNeedEventType.ACTION_ACCEPTED;
                case REJECTED -> MaintenanceNeedEventType.ACTION_REJECTED;
                default -> MaintenanceNeedEventType.ACTION_COMPLETED;
            }, note, null);
        }
        log.info("Need request {} reported {} by key {} (was {})", id, wanted, key.getKeyId(), current);
        return result(request, true);
    }

    /**
     * Which reports follow which state. A {@code QUEUED} or {@code FAILED} request may still be
     * reported on: the receiver may have taken it while our side timed out. COMPLETED and REJECTED
     * are final for a report; a rejected request is resent by a person, under the same id, which
     * puts it back in the queue where it can be reported on again.
     */
    static boolean follows(NeedActionRequestState current, NeedActionRequestState wanted) {
        return switch (current) {
            case QUEUED, SENT, FAILED -> true;
            case ACCEPTED -> wanted == NeedActionRequestState.REJECTED || wanted == NeedActionRequestState.COMPLETED;
            case REJECTED, COMPLETED -> false;
        };
    }

    private static Result result(NeedActionRequest request, boolean changed) {
        return new Result(request.getId().toString(), request.getState().name(), request.getExternalId(),
                request.getExternalUrl(), request.getExternalMessage(), changed);
    }

    private static String clean(String raw, int max, String field) {
        if (raw == null) {
            return null;
        }
        String value = raw.replaceAll("\\p{Cntrl}", " ").trim();
        if (value.isEmpty()) {
            return null;
        }
        if (value.length() > max) {
            throw new IllegalArgumentException(field + " is longer than " + max + " characters.");
        }
        return value;
    }
}
