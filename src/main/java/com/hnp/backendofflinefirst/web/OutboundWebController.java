package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.MaintenanceNeedPriority;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedState;
import com.hnp.backendofflinefirst.domain.NeedActionRequestState;
import com.hnp.backendofflinefirst.domain.OutboundAuthKind;
import com.hnp.backendofflinefirst.domain.OutboundBodyShape;
import com.hnp.backendofflinefirst.entity.NeedActionRequest;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.entity.OutboundTarget;
import com.hnp.backendofflinefirst.entity.OutboundTargetHeader;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.MaintenanceNeedService;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookEndpointService;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookTargetPolicy;
import com.hnp.backendofflinefirst.service.outbound.NeedActionDelivery;
import com.hnp.backendofflinefirst.service.outbound.NeedActionRequestService;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.AnswerMapping;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.BodyMapping;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.BodyRow;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.ConstantType;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Filters;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Question;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SupervisorAs;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SupervisorCount;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SupervisorOptions;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SupervisorUnits;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.TimeFormat;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.WhenEmpty;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionService;
import com.hnp.backendofflinefirst.service.outbound.OutboundCatalogue;
import com.hnp.backendofflinefirst.service.outbound.OutboundSecretCipher;
import com.hnp.backendofflinefirst.service.outbound.OutboundTargetService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.ListExportSupport;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import com.hnp.backendofflinefirst.util.ExcelUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * «ارتباط با سامانه‌های دیگر» (V71): the target systems, the buttons a maintenance need offers,
 * and every request those buttons made.
 *
 * <p>One page authority to look ({@code GET:/outbound-actions}) and one to change
 * ({@code POST:/outbound-actions}), for targets and buttons alike — pointing this server's requests
 * at another system is one decision, held by whoever holds the alarm receivers (V71 derives both
 * from them). A resend from the list is {@code POST:/outbound-requests/{id}/retry}.
 *
 * <p>The page never shows a credential or a secret header after it is saved (only «تنظیم شده»),
 * nor a target's signing secret except once, as a flash attribute, when it is created or
 * regenerated. A request's stored body is shown nowhere in the panel and never in an Excel file;
 * the preview builds one, on a need the administrator picks, without sending or storing it.
 *
 * <p>The forms have fixed slots (5 headers, 5 questions, existing rows + 10 blank mapping rows) so
 * no script is needed; repeated fields are read with {@link HttpServletRequest#getParameterValues}
 * because {@code List<String>} binding splits a single value on commas, and a constant may hold one.
 */
@Controller
@RequiredArgsConstructor
public class OutboundWebController {

    static final int BLANK_ROWS = 10;

    private final OutboundTargetService targetService;
    private final OutboundActionService actionService;
    private final NeedActionRequestService requestService;
    private final NeedActionDelivery delivery;
    private final MaintenanceNeedService needService;
    private final OperationalUnitRepository unitRepository;
    private final AlarmWebhookTargetPolicy targetPolicy;
    private final OutboundSecretCipher cipher;
    private final ListExportSupport exportSupport;

    /** One target as the list shows it — never a secret. */
    public record TargetView(Long id, String name, String target, boolean https, boolean active,
                             String authLabel, List<String> headerNames) {}

    /** One button as the list shows it. */
    public record ActionView(Long id, String label, String targetName, boolean active, boolean oneOpen,
                             String bodyShapeLabel, int questionCount, int rowCount, int mappingVersion) {}

    // ================================================================== the page

    @GetMapping("/outbound-actions")
    @PreAuthorize("hasAuthority('GET:/outbound-actions')")
    public String page(@RequestParam(required = false) Long editTarget, Model model) {
        List<OutboundTarget> targets = targetService.all();
        Map<Long, String> targetNames = new LinkedHashMap<>();
        targets.forEach(t -> targetNames.put(t.getId(), t.getName()));
        OutboundTarget editing = editTarget == null ? null
                : targets.stream().filter(t -> t.getId().equals(editTarget)).findFirst().orElse(null);
        model.addAttribute("activePage", "outbound-actions");
        model.addAttribute("targets", targets.stream().map(this::targetView).toList());
        model.addAttribute("actions", actionService.all().stream().map(a -> actionView(a, targetNames)).toList());
        model.addAttribute("editingTarget", editing);
        model.addAttribute("editingHeaders", headerSlots(editing == null ? List.of() : targetService.headers(editing.getId())));
        model.addAttribute("authKinds", OutboundAuthKind.values());
        model.addAttribute("allowedHosts", targetPolicy.allowedHosts());
        model.addAttribute("secretsKeyProblem", cipher.keyProblem());
        model.addAttribute("failedRequests", requestService.countFailed());
        return "outbound-actions";
    }

    private TargetView targetView(OutboundTarget t) {
        return new TargetView(t.getId(), t.getName(), AlarmWebhookEndpointService.displayTarget(t.getUrl()),
                t.getUrl().regionMatches(true, 0, "https://", 0, 8), t.isActive(),
                t.getAuthKind() == null ? OutboundAuthKind.NONE.labelFa() : t.getAuthKind().labelFa(),
                targetService.headers(t.getId()).stream().map(OutboundTargetHeader::getName).toList());
    }

    private static ActionView actionView(OutboundAction a, Map<Long, String> targetNames) {
        int rows = a.getBodyShape().hasMapping() && a.getBodyMapping() != null
                ? BodyMapping.parse(a.getBodyMapping()).rows().size() : 0;
        return new ActionView(a.getId(), a.getLabel(), targetNames.getOrDefault(a.getTargetId(), "#" + a.getTargetId()),
                a.isActive(), a.isOneOpen(), a.getBodyShape().labelFa(),
                OutboundActionDefinition.parseQuestions(a.getQuestions()).size(), rows, a.getMappingVersion());
    }

    /** «خروجی اکسل»: targets and buttons, never a secret, a header value or a body. */
    @GetMapping("/outbound-actions/export")
    @PreAuthorize("hasAuthority('GET:/outbound-actions')")
    public void export(HttpServletResponse response) throws IOException {
        List<OutboundTarget> targets = targetService.all();
        Map<Long, String> targetNames = new LinkedHashMap<>();
        targets.forEach(t -> targetNames.put(t.getId(), t.getName()));
        List<Object[]> targetRows = targets.stream().map(this::targetView).map(t -> new Object[]{
                t.id(), t.name(), t.target(), t.authLabel(), String.join("، ", t.headerNames()),
                t.active() ? "فعال" : "غیرفعال"}).toList();
        List<Object[]> actionRows = actionService.all().stream().map(a -> actionView(a, targetNames)).map(a -> new Object[]{
                a.id(), a.label(), a.targetName(), a.bodyShapeLabel(), a.rowCount(), a.questionCount(),
                ListExportSupport.yesNo(a.oneOpen()), a.mappingVersion(), a.active() ? "فعال" : "غیرفعال"}).toList();
        exportSupport.writeSheets(response, "outbound-actions-export.xlsx", List.of(
                new ExcelUtils.ReportSheet("سامانه‌های مقصد", new String[]{
                        "شناسه", "نام", "مقصد", "احراز هویت", "هدرهای ثابت", "وضعیت"}, exportSupport.capped(targetRows)),
                new ExcelUtils.ReportSheet("دکمه‌ها", new String[]{
                        "شناسه", "عنوان", "سامانهٔ مقصد", "بدنه", "ردیف‌های نگاشت", "پرسش‌ها",
                        "فقط یک درخواست باز", "نسخهٔ نگاشت", "وضعیت"}, exportSupport.capped(actionRows))));
    }

    // ================================================================== targets

    @PostMapping("/outbound-targets")
    @PreAuthorize("hasAuthority('POST:/outbound-actions')")
    public String createTarget(HttpServletRequest request, RedirectAttributes ra) {
        try {
            var created = targetService.create(targetForm(request), SecurityUtils.currentUserId());
            flashSecret(ra, created);
            ra.addFlashAttribute("successMessage", "سامانهٔ مقصد «" + created.target().getName() + "» ثبت شد.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        } catch (DataIntegrityViolationException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.dataIntegrityViolation(e));
        }
        return "redirect:/outbound-actions";
    }

    @PostMapping("/outbound-targets/{id}")
    @PreAuthorize("hasAuthority('POST:/outbound-actions')")
    public String updateTarget(@PathVariable Long id, HttpServletRequest request, RedirectAttributes ra) {
        try {
            targetService.update(id, targetForm(request), SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", "سامانهٔ مقصد ذخیره شد.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
            return "redirect:/outbound-actions?editTarget=" + id;
        } catch (DataIntegrityViolationException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.dataIntegrityViolation(e));
            return "redirect:/outbound-actions?editTarget=" + id;
        }
        return "redirect:/outbound-actions";
    }

    @PostMapping("/outbound-targets/{id}/delete")
    @PreAuthorize("hasAuthority('POST:/outbound-actions')")
    public String deleteTarget(@PathVariable Long id, RedirectAttributes ra) {
        try {
            targetService.delete(id, SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", "سامانهٔ مقصد حذف شد؛ درخواست‌های در صف آن ناموفق علامت خوردند و سابقه باقی است.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/outbound-actions";
    }

    @PostMapping("/outbound-targets/{id}/secret")
    @PreAuthorize("hasAuthority('POST:/outbound-actions')")
    public String regenerateSecret(@PathVariable Long id, RedirectAttributes ra) {
        try {
            flashSecret(ra, targetService.regenerateSecret(id, SecurityUtils.currentUserId()));
            ra.addFlashAttribute("successMessage",
                    "کلید امضای جدید ساخته شد؛ از درخواست بعدی با همین کلید امضا می‌شود و کلید قبلی دیگر معتبر نیست.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/outbound-actions";
    }

    private static OutboundTargetService.Form targetForm(HttpServletRequest request) {
        String[] names = values(request, "headerName");
        String[] vals = values(request, "headerValue");
        String[] secrets = values(request, "headerSecret");
        List<OutboundTargetService.HeaderForm> headers = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            headers.add(new OutboundTargetService.HeaderForm(names[i], at(vals, i), "true".equals(at(secrets, i))));
        }
        return new OutboundTargetService.Form(request.getParameter("name"), request.getParameter("url"),
                "true".equals(request.getParameter("active")), OutboundAuthKind.parse(request.getParameter("authKind")),
                request.getParameter("authHeaderName"), request.getParameter("authUsername"),
                request.getParameter("authSecret"), headers);
    }

    /** Five slots, the stored headers first; a secret value is never put back into the page. */
    public record HeaderSlot(String name, String value, boolean secret, boolean stored) {}

    static List<HeaderSlot> headerSlots(List<OutboundTargetHeader> stored) {
        List<HeaderSlot> slots = new ArrayList<>();
        for (OutboundTargetHeader h : stored) {
            slots.add(new HeaderSlot(h.getName(), h.isSecret() ? "" : h.getValueStored(), h.isSecret(), true));
        }
        while (slots.size() < 5) {
            slots.add(new HeaderSlot("", "", false, false));
        }
        return slots;
    }

    private static void flashSecret(RedirectAttributes ra, OutboundTargetService.WithSecret issued) {
        ra.addFlashAttribute("createdSigningSecret", issued.signingSecret());
        ra.addFlashAttribute("createdSigningSecretTarget", issued.target().getName());
    }

    // ================================================================== buttons

    @GetMapping({"/outbound-actions/new", "/outbound-actions/{id}/edit"})
    @PreAuthorize("hasAuthority('GET:/outbound-actions')")
    public String actionForm(@PathVariable(required = false) Long id, Model model) {
        OutboundAction action = id == null ? null : actionService.require(id);
        Filters filters = action == null ? Filters.none() : Filters.parse(action.getFilters());
        List<Question> questions = action == null ? List.of() : OutboundActionDefinition.parseQuestions(action.getQuestions());
        BodyMapping mapping = action == null || action.getBodyMapping() == null ? null : BodyMapping.parse(action.getBodyMapping());
        AnswerMapping answer = action == null ? AnswerMapping.defaults() : AnswerMapping.parse(action.getAnswerMapping());
        return fillActionForm(model, action, new FilterSlot(filters.needTypes(), filters.unitIds(), filters.priorities(),
                        filters.states()), questionSlots(questions), rowSlots(mapping),
                mapping == null ? "" : mapping.standardAt(), AnswerSlot.of(answer));
    }

    /**
     * A refused save shows the form again **with what was typed** — ten mapping rows and five
     * questions are too much to lose to one wrong key path — and the reason above it.
     */
    private String refusedActionForm(Long id, HttpServletRequest request, RuntimeException e, Model model) {
        OutboundAction typed = new OutboundAction();
        typed.setId(id);
        typed.setLabel(request.getParameter("label"));
        String targetId = request.getParameter("targetId");
        typed.setTargetId(targetId != null && targetId.matches("\\d{1,18}") ? Long.valueOf(targetId) : null);
        typed.setActive("true".equals(request.getParameter("active")));
        typed.setOneOpen("true".equals(request.getParameter("oneOpen")));
        typed.setBodyShape(OutboundBodyShape.fromForm(request.getParameter("bodyShape")));
        String maxBytes = request.getParameter("answerMaxBytes");
        typed.setAnswerMaxBytes(maxBytes != null && maxBytes.trim().matches("\\d{1,6}") ? Integer.parseInt(maxBytes.trim())
                : OutboundActionService.DEFAULT_ANSWER_BYTES);
        List<QuestionSlot> questions = new ArrayList<>();
        for (int i = 0; i < OutboundActionDefinition.MAX_QUESTIONS; i++) {
            questions.add(new QuestionSlot(text(at(values(request, "qKey"), i)), text(at(values(request, "qLabel"), i)),
                    or(at(values(request, "qKind"), i), "SHORT_TEXT"), "true".equals(at(values(request, "qRequired"), i)),
                    text(at(values(request, "qOptions"), i)), or(at(values(request, "qPrefill"), i), "NONE")));
        }
        List<RowSlot> rows = new ArrayList<>();
        String[] paths = values(request, "rowPath");
        for (int i = 0; i < paths.length && i < OutboundActionDefinition.MAX_ROWS; i++) {
            rows.add(new RowSlot(text(paths[i]), text(at(values(request, "rowSource"), i)),
                    text(at(values(request, "rowConstant"), i)), text(at(values(request, "rowTimeFormat"), i)),
                    "true".equals(at(values(request, "rowNumberAsText"), i)), or(at(values(request, "rowWhenEmpty"), i), "OMIT"),
                    "true".equals(at(values(request, "rowRequired"), i)), or(at(values(request, "rowSupUnits"), i), "OWN"),
                    or(at(values(request, "rowSupCount"), i), "ALL"), or(at(values(request, "rowSupAs"), i), "CODES")));
        }
        FilterSlot filters = new FilterSlot(list(values(request, "filterNeedType")),
                Arrays.stream(values(request, "filterUnitId")).filter(s -> s.matches("\\d{1,18}")).map(Long::valueOf).toList(),
                list(values(request, "filterPriority")), list(values(request, "filterState")));
        AnswerSlot answer = new AnswerSlot(request.getParameter("ansExternalId"), request.getParameter("ansUrl"),
                request.getParameter("ansMessage"), request.getParameter("ansSuccessPointer"),
                request.getParameter("ansSuccessEquals"), request.getParameter("ansExternalIdHeader"));
        model.addAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        return fillActionForm(model, typed, filters, questions, rows, text(request.getParameter("standardAt")), answer);
    }

    private String fillActionForm(Model model, OutboundAction action, FilterSlot filters, List<QuestionSlot> questionSlots,
                                  List<RowSlot> rowSlots, String standardAt, AnswerSlot answer) {
        model.addAttribute("activePage", "outbound-actions");
        model.addAttribute("action", action);
        model.addAttribute("filters", filters);
        model.addAttribute("questionSlots", questionSlots);
        model.addAttribute("rowSlots", rowSlots);
        model.addAttribute("standardAt", standardAt);
        model.addAttribute("answer", answer);
        model.addAttribute("targetNames", actionService.targetNames());
        model.addAttribute("sourceOptions", sourceOptions(questionSlots));
        model.addAttribute("timeFormats", TimeFormat.values());
        model.addAttribute("whenEmptyOptions", WhenEmpty.values());
        model.addAttribute("supervisorUnits", SupervisorUnits.values());
        model.addAttribute("questionKinds", OutboundActionDefinition.QuestionKind.values());
        model.addAttribute("needTypeOptions", needService.needTypeOptions());
        model.addAttribute("unitOptions", unitRepository.findAll(org.springframework.data.domain.Sort.by("name")));
        model.addAttribute("priorityOptions", MaintenanceNeedPriority.values());
        model.addAttribute("stateOptions", List.of(MaintenanceNeedState.OPEN, MaintenanceNeedState.IN_PROGRESS));
        model.addAttribute("catalogue", OutboundCatalogue.entries());
        return "outbound-action-form";
    }

    @PostMapping("/outbound-actions")
    @PreAuthorize("hasAuthority('POST:/outbound-actions')")
    public String createAction(HttpServletRequest request, RedirectAttributes ra, Model model) {
        try {
            OutboundAction created = actionService.create(actionForm(request), SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", "دکمهٔ «" + created.getLabel() + "» ثبت شد.");
            return "redirect:/outbound-actions/" + created.getId() + "/edit";
        } catch (IllegalArgumentException | IllegalStateException e) {
            return refusedActionForm(null, request, e, model);
        }
    }

    @PostMapping("/outbound-actions/{id}")
    @PreAuthorize("hasAuthority('POST:/outbound-actions')")
    public String updateAction(@PathVariable Long id, HttpServletRequest request, RedirectAttributes ra, Model model) {
        actionService.require(id);
        try {
            actionService.update(id, actionForm(request), SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", "دکمه ذخیره شد.");
            return "redirect:/outbound-actions/" + id + "/edit";
        } catch (IllegalArgumentException | IllegalStateException e) {
            return refusedActionForm(id, request, e, model);
        }
    }

    @PostMapping("/outbound-actions/{id}/delete")
    @PreAuthorize("hasAuthority('POST:/outbound-actions')")
    public String deleteAction(@PathVariable Long id, RedirectAttributes ra) {
        try {
            actionService.delete(id, SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", "دکمه حذف شد؛ درخواست‌هایی که فرستاده بود با همان عنوان باقی می‌مانند.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/outbound-actions";
    }

    /** The request a press would send, built on a real need, sent nowhere. */
    @GetMapping("/outbound-actions/{id}/preview")
    @PreAuthorize("hasAuthority('GET:/outbound-actions')")
    public String preview(@PathVariable Long id, @RequestParam(required = false) Long needId, Model model) {
        model.addAttribute("activePage", "outbound-actions");
        OutboundAction action = actionService.require(id);
        model.addAttribute("action", action);
        try {
            model.addAttribute("preview", actionService.preview(id, needId,
                    actionService.user(SecurityUtils.currentUserId())));
        } catch (IllegalArgumentException | IllegalStateException e) {
            model.addAttribute("previewError", ErrorTranslator.toFa(e.getMessage()));
        }
        return "outbound-action-preview";
    }

    OutboundActionService.Form actionForm(HttpServletRequest request) {
        Filters filters = new Filters(
                list(values(request, "filterNeedType")),
                Arrays.stream(values(request, "filterUnitId")).filter(s -> !s.isBlank()).map(Long::valueOf).toList(),
                list(values(request, "filterPriority")), list(values(request, "filterState")));

        List<Question> questions = new ArrayList<>();
        String[] qKeys = values(request, "qKey");
        for (int i = 0; i < qKeys.length; i++) {
            if (qKeys[i].isBlank()) {
                continue;
            }
            questions.add(new Question(qKeys[i], at(values(request, "qLabel"), i),
                    OutboundActionDefinition.questionKind(at(values(request, "qKind"), i)),
                    "true".equals(at(values(request, "qRequired"), i)),
                    at(values(request, "qOptions"), i) == null ? List.of()
                            : Arrays.asList(at(values(request, "qOptions"), i).split("\\R")),
                    "NEED_DESCRIPTION".equals(at(values(request, "qPrefill"), i))
                            ? OutboundActionDefinition.Prefill.NEED_DESCRIPTION : OutboundActionDefinition.Prefill.NONE));
        }

        OutboundBodyShape shape = OutboundBodyShape.fromForm(request.getParameter("bodyShape"));
        BodyMapping mapping = null;
        if (shape.hasMapping()) {
            List<BodyRow> rows = new ArrayList<>();
            String[] paths = values(request, "rowPath");
            for (int i = 0; i < paths.length; i++) {
                if (paths[i].isBlank()) {
                    continue;
                }
                String source = at(values(request, "rowSource"), i);
                String field = null;
                ConstantType constantType = null;
                if (source != null && source.startsWith("const:")) {
                    constantType = OutboundActionDefinition.enumOf(ConstantType.class, source.substring(6));
                } else {
                    field = source;
                }
                rows.add(new BodyRow(paths[i], field, constantType, at(values(request, "rowConstant"), i),
                        OutboundActionDefinition.enumOf(TimeFormat.class, at(values(request, "rowTimeFormat"), i)),
                        "true".equals(at(values(request, "rowNumberAsText"), i)),
                        OutboundActionDefinition.enumOf(WhenEmpty.class, at(values(request, "rowWhenEmpty"), i)),
                        "true".equals(at(values(request, "rowRequired"), i)),
                        new SupervisorOptions(
                                OutboundActionDefinition.enumOf(SupervisorUnits.class, at(values(request, "rowSupUnits"), i)),
                                OutboundActionDefinition.enumOf(SupervisorCount.class, at(values(request, "rowSupCount"), i)),
                                OutboundActionDefinition.enumOf(SupervisorAs.class, at(values(request, "rowSupAs"), i)))));
            }
            // «پیوست بدنهٔ استاندارد زیر کلید» belongs to MAPPED only: in BOTH the envelope is already
            // at the top level, so a key typed before switching to BOTH is dropped, not refused.
            mapping = new BodyMapping(rows, shape == OutboundBodyShape.MAPPED ? request.getParameter("standardAt") : null);
        }
        AnswerMapping answer = new AnswerMapping(request.getParameter("ansExternalId"), request.getParameter("ansUrl"),
                request.getParameter("ansMessage"), request.getParameter("ansSuccessPointer"),
                request.getParameter("ansSuccessEquals"), request.getParameter("ansExternalIdHeader"));
        String targetId = request.getParameter("targetId");
        String maxBytes = request.getParameter("answerMaxBytes");
        return new OutboundActionService.Form(request.getParameter("label"),
                targetId == null || targetId.isBlank() ? null : Long.valueOf(targetId),
                "true".equals(request.getParameter("active")), "true".equals(request.getParameter("oneOpen")),
                filters, questions, shape, mapping, answer,
                maxBytes == null || maxBytes.isBlank() ? null : Integer.valueOf(maxBytes.trim()));
    }

    /** The «where it shows» part of the form, as saved or as typed. */
    public record FilterSlot(List<String> needTypes, List<Long> unitIds, List<String> priorities, List<String> states) {}

    /** How the answer is read, as saved or as typed — never validated, so a refused value comes back to be fixed. */
    public record AnswerSlot(String externalIdPointer, String urlPointer, String messagePointer, String successPointer,
                             String successEquals, String externalIdHeader) {
        static AnswerSlot of(AnswerMapping a) {
            return new AnswerSlot(a.externalIdPointer(), a.urlPointer(), a.messagePointer(), a.successPointer(),
                    a.successEquals(), a.externalIdHeader());
        }
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static String or(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    /** One question slot of the form. */
    public record QuestionSlot(String key, String label, String kind, boolean required, String options, String prefill) {}

    static List<QuestionSlot> questionSlots(List<Question> questions) {
        List<QuestionSlot> slots = new ArrayList<>();
        for (Question q : questions) {
            slots.add(new QuestionSlot(q.key(), q.label(), q.kind().name(), q.required(),
                    String.join("\n", q.options()), q.prefill().name()));
        }
        while (slots.size() < OutboundActionDefinition.MAX_QUESTIONS) {
            slots.add(new QuestionSlot("", "", "SHORT_TEXT", false, "", "NONE"));
        }
        return slots;
    }

    /** One mapping row slot; {@code source} is a catalogue key or {@code const:TYPE}. */
    public record RowSlot(String path, String source, String constant, String timeFormat, boolean numberAsText,
                          String whenEmpty, boolean required, String supUnits, String supCount, String supAs) {}

    static List<RowSlot> rowSlots(BodyMapping mapping) {
        List<RowSlot> slots = new ArrayList<>();
        if (mapping != null) {
            for (BodyRow r : mapping.rows()) {
                SupervisorOptions s = r.supervisors() == null ? SupervisorOptions.defaults() : r.supervisors();
                slots.add(new RowSlot(r.path(), r.field() != null ? r.field() : "const:" + r.constantType().name(),
                        r.constant() == null ? "" : r.constant(), r.timeFormat() == null ? "" : r.timeFormat().name(),
                        r.numberAsText(), r.whenEmpty().name(), r.required(), s.units().name(), s.count().name(),
                        s.as().name()));
            }
        }
        int target = Math.min(OutboundActionDefinition.MAX_ROWS, slots.size() + BLANK_ROWS);
        while (slots.size() < target) {
            slots.add(new RowSlot("", "", "", "", false, "OMIT", false, "OWN", "ALL", "CODES"));
        }
        return slots;
    }

    /** What a row's «مقدار» picker offers: constants, the catalogue, then the button's own answers. */
    public record SourceOption(String value, String label, boolean personal) {}

    static List<SourceOption> sourceOptions(List<QuestionSlot> questions) {
        List<SourceOption> options = new ArrayList<>();
        options.add(new SourceOption("const:TEXT", "مقدار ثابت: متن", false));
        options.add(new SourceOption("const:NUMBER", "مقدار ثابت: عدد", false));
        options.add(new SourceOption("const:BOOLEAN", "مقدار ثابت: true / false", false));
        options.add(new SourceOption("const:NULL", "مقدار ثابت: null", false));
        for (OutboundCatalogue.Entry entry : OutboundCatalogue.entries()) {
            options.add(new SourceOption(entry.key(), entry.labelFa() + " — " + entry.key(), entry.personal()));
        }
        for (QuestionSlot q : questions) {
            if (q.key() != null && !q.key().isBlank()) {
                options.add(new SourceOption("answers." + q.key(), "پاسخ پرسش: " + q.label() + " — answers." + q.key(), false));
            }
        }
        return options;
    }

    // ================================================================== requests

    @GetMapping("/outbound-requests")
    @PreAuthorize("hasAuthority('GET:/outbound-actions')")
    public String requests(@RequestParam(required = false) String state,
                           @RequestParam(required = false) Long actionId,
                           @RequestParam(required = false) Long targetId,
                           @RequestParam(required = false) Long needId,
                           @RequestParam(defaultValue = "0") int page,
                           @RequestParam(required = false) Integer size,
                           Model model) {
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        NeedActionRequestState stateFilter = NeedActionRequestState.parse(state);
        var result = requestService.search(stateFilter, actionId, targetId, needId, page, pageSize);
        model.addAttribute("activePage", "outbound-actions");
        model.addAttribute("requests", result.getContent());
        model.addAttribute("stateFilter", stateFilter == null ? "" : stateFilter.name());
        model.addAttribute("actionFilter", actionId);
        model.addAttribute("targetFilter", targetId);
        model.addAttribute("needFilter", needId);
        model.addAttribute("states", NeedActionRequestState.values());
        model.addAttribute("actionOptions", actionService.all());
        model.addAttribute("targetOptions", targetService.all());
        model.addAttribute("failedRequests", requestService.countFailed());
        model.addAttribute("maxAttempts", delivery.maxAttempts());
        model.addAttribute("linkable", linkable(result.getContent()));
        WebListSupport.addPagination(model, result, null, page, pageSize);
        return "outbound-requests";
    }

    @GetMapping("/outbound-requests/export")
    @PreAuthorize("hasAuthority('GET:/outbound-actions')")
    public void exportRequests(@RequestParam(required = false) String state,
                               @RequestParam(required = false) Long actionId,
                               @RequestParam(required = false) Long targetId,
                               @RequestParam(required = false) Long needId,
                               HttpServletResponse response) throws IOException {
        var rows = requestService.search(NeedActionRequestState.parse(state), actionId, targetId, needId,
                exportSupport.unsorted());
        exportSupport.write(response, "outbound-requests-export.xlsx", "درخواست‌ها", new String[]{
                "شناسه", "زمان درخواست", "دکمه", "سامانهٔ مقصد", "شمارهٔ نیاز", "وضعیت", "شمارهٔ خارجی",
                "پیام سامانهٔ مقصد", "تلاش", "آخرین تلاش", "آخرین کد پاسخ", "آخرین خطا", "نسخهٔ نگاشت"
        }, ListExportSupport.rows(rows, r -> new Object[]{
                r.getId().toString(), exportSupport.date(r.getRequestedAt()), r.getActionLabel(), r.getTargetName(),
                r.getNeedId(), r.getState().labelFa(), r.getExternalId(), r.getExternalMessage(), r.getAttempts(),
                exportSupport.date(r.getLastAttemptAt()), r.getLastStatusCode(), r.getLastError(), r.getMappingVersion()
        }));
    }

    @PostMapping("/outbound-requests/{id}/retry")
    @PreAuthorize("hasAuthority('POST:/outbound-requests/{id}/retry')")
    public String retry(@PathVariable String id, RedirectAttributes ra) {
        try {
            requestService.resend(UUID.fromString(id), SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", "درخواست دوباره در صف قرار گرفت.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/outbound-requests";
    }

    /** «ارسال دوبارهٔ همهٔ ناموفق‌ها» — the single resend's authority, for many rows (security.md §4). */
    @PostMapping("/outbound-requests/retry-failed")
    @PreAuthorize("hasAuthority('POST:/outbound-requests/{id}/retry')")
    public String retryFailed(@RequestParam(required = false) Long targetId, RedirectAttributes ra) {
        int queued = requestService.resendFailed(targetId, SecurityUtils.currentUserId());
        if (queued == 0) {
            ra.addFlashAttribute("warningMessage", "درخواست ناموفقی برای فرستادن دوباره نبود.");
        } else {
            ra.addFlashAttribute("successMessage", queued + " درخواست ناموفق دوباره در صف قرار گرفت.");
        }
        return "redirect:/outbound-requests";
    }

    /** Ids of rows whose link another system sent may be shown as a link (an allowed host only). */
    java.util.Set<UUID> linkable(List<NeedActionRequest> requests) {
        java.util.Set<UUID> out = new java.util.HashSet<>();
        for (NeedActionRequest r : requests) {
            if (targetPolicy.isListedLink(r.getExternalUrl())) {
                out.add(r.getId());
            }
        }
        return out;
    }

    // ================================================================== helpers

    private static String[] values(HttpServletRequest request, String name) {
        String[] values = request.getParameterValues(name);
        return values == null ? new String[0] : values;
    }

    private static String at(String[] values, int i) {
        return i < values.length ? values[i] : null;
    }

    private static List<String> list(String[] values) {
        return Arrays.stream(values).filter(s -> s != null && !s.isBlank()).toList();
    }
}
