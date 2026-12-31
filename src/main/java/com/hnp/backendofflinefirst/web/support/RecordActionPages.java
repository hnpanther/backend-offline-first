package com.hnp.backendofflinefirst.web.support;

import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.entity.OutboundRequest;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookTargetPolicy;
import com.hnp.backendofflinefirst.service.outbound.OutboundRequestService;
import com.hnp.backendofflinefirst.service.outbound.OutboundRequestService.Presser;
import com.hnp.backendofflinefirst.service.outbound.OutboundRequestService.RecordView;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.ui.Model;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The buttons and requests of one record as every page shows them (V71, V89): the model of
 * {@code fragments/record-actions.html}, and a press or a resend with its message. The pages differ
 * only in the record and the address they post to.
 */
@Component
@RequiredArgsConstructor
public class RecordActionPages {

    private final OutboundRequestService requestService;
    private final ReferenceLabelService labelService;
    private final AlarmWebhookTargetPolicy targetPolicy;

    /** What the card reads; {@code linkable} are the requests whose link may be shown as one. */
    public record Card(RecordView view, Map<Long, String> userNames, java.util.Set<UUID> linkable) {
        public boolean empty() {
            return view.buttons().isEmpty() && view.requests().isEmpty();
        }
    }

    /** Adds {@code recordActions}: the buttons this person may press here, and every request made. */
    public Card addTo(Model model, OutboundSubjectType type, Long recordId) {
        RecordView view = requestService.view(type, recordId, SecurityUtils.currentUserId(), false,
                SecurityUtils.hasPermission(type.panelPermission()));
        List<OutboundRequest> requests = view.requests();
        Card card = new Card(view, labelService.userDisplayNamesFor(requests.stream().map(OutboundRequest::getRequestedByUserId).toList()),
                requests.stream().filter(r -> targetPolicy.isListedLink(r.getExternalUrl()))
                        .map(OutboundRequest::getId).collect(Collectors.toSet()));
        model.addAttribute("recordActions", card);
        return card;
    }

    /** Presses a button; the questions arrive as {@code answer_<key>} and everything is checked again by the service. */
    public void press(OutboundSubjectType type, Long recordId, Long actionId, HttpServletRequest request, RedirectAttributes ra) {
        Map<String, String> answers = new HashMap<>();
        request.getParameterMap().forEach((name, values) -> {
            if (name.startsWith("answer_") && values.length > 0) {
                answers.put(name.substring("answer_".length()), values[0]);
            }
        });
        said(ra, () -> {
            OutboundRequest sent = requestService.press(type, recordId, actionId, answers, Presser.panel(SecurityUtils.currentUserId()));
            return "«" + sent.getActionLabel() + "» ثبت شد و به «" + sent.getTargetName() + "» فرستاده می‌شود (درخواست "
                    + OutboundRequestService.shortId(sent.getId()) + "). نتیجه چند ثانیه بعد همین‌جا دیده می‌شود.";
        });
    }

    /** Sends a failed or refused request of this record again: the same id, the same body. */
    public void resend(OutboundSubjectType type, Long recordId, String requestId, RedirectAttributes ra) {
        said(ra, () -> {
            requestService.resendFrom(type, recordId, UUID.fromString(requestId), SecurityUtils.currentUserId());
            return "درخواست دوباره در صف قرار گرفت.";
        });
    }

    private static void said(RedirectAttributes ra, java.util.function.Supplier<String> work) {
        try {
            ra.addFlashAttribute("successMessage", work.get());
        } catch (PessimisticLockingFailureException e) {
            ra.addFlashAttribute("errorMessage", "این مورد همین حالا در حال تغییر است؛ دوباره تلاش کنید.");
        } catch (IllegalArgumentException | IllegalStateException | AccessDeniedException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
    }
}
