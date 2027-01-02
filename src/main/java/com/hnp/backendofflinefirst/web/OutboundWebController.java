package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.ui.DeliveryErrorText;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedPriority;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedState;
import com.hnp.backendofflinefirst.domain.FieldChoice;
import com.hnp.backendofflinefirst.domain.FieldGateOperators;
import com.hnp.backendofflinefirst.domain.OutboundRequestState;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.dto.SelectOptionDto;
import com.hnp.backendofflinefirst.domain.OutboundAuthKind;
import com.hnp.backendofflinefirst.domain.OutboundBodyShape;
import com.hnp.backendofflinefirst.entity.OutboundRequest;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.entity.OutboundTarget;
import com.hnp.backendofflinefirst.entity.OutboundTargetHeader;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.FormDefinitionRepository;
import com.hnp.backendofflinefirst.repository.LogSheetCategoryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.MaintenanceNeedService;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookEndpointService;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookTargetPolicy;
import com.hnp.backendofflinefirst.service.outbound.OutboundDelivery;
import com.hnp.backendofflinefirst.service.outbound.OutboundRequestService;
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
import com.hnp.backendofflinefirst.service.outbound.OutboundFieldChoices;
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
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * «ارتباط با سامانه‌های دیگر» (V71): the target systems, the buttons a record offers (V89: a need,
 * a filing, a round, one asset of a round, an asset), and every request those buttons made.
 *
 * <p>One page authority to look ({@code GET:/outbound-actions}) and one to change
 * ({@code POST:/outbound-actions}), for targets and buttons alike — pointing this server's requests
 * at another system is one decision, held by whoever holds the alarm receivers (V71 derives both
 * from them). A resend from the list is {@code POST:/outbound-requests/{id}/retry}.
 *
 * <p>The page never shows a credential or a secret header after it is saved (only «تنظیم شده»),
 * nor a target's signing secret except once, as a flash attribute, when it is created or
 * regenerated. A request's stored body is shown nowhere in the panel and never in an Excel file;
 * the preview builds one, on a record the administrator picks, without sending or storing it.
 *
 * <p>The button form grows its questions and rows from templates in the page ({@code outbound-form.js});
 * every repeated control is always posted, hidden or not, so the arrays stay aligned by position, and
 * what a row's field cannot use is dropped by {@link BodyRow}. Repeated fields are read with
 * {@link HttpServletRequest#getParameterValues} because {@code List<String>} binding splits a single
 * value on commas, and a constant may hold one.
 */
@Controller
@RequiredArgsConstructor
public class OutboundWebController {

    /** The «اگر خالی بود» choice that refuses the press — «required» and «when empty» are one question to a person. */
    static final String REQUIRED = "REQUIRED";

    private final OutboundTargetService targetService;
    private final OutboundActionService actionService;
    private final OutboundRequestService requestService;
    private final OutboundDelivery delivery;
    private final MaintenanceNeedService needService;
    private final OperationalUnitRepository unitRepository;
    private final AlarmWebhookTargetPolicy targetPolicy;
    private final OutboundSecretCipher cipher;
    private final ListExportSupport exportSupport;
    private final com.hnp.backendofflinefirst.service.MasterDataOptionsService optionsService;
    private final OutboundFieldChoices fieldChoices;
    private final FormDefinitionRepository formRepository;
    private final LogSheetTemplateRepository templateRepository;
    private final LogSheetCategoryRepository categoryRepository;
    private final AssetClassRepository classRepository;

    /** One target as the list shows it — never a secret. */
    public record TargetView(Long id, String name, String target, boolean https, boolean active,
                             String authLabel, List<String> headerNames) {}

    /** One button as the list shows it. */
    public record ActionView(Long id, String label, String subjectLabel, String formTitle, String shownOn, String roles,
                             String targetName, boolean active, boolean oneOpen,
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
        model.addAttribute("actions", actionViews(targetNames));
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

    private List<ActionView> actionViews(Map<Long, String> targetNames) {
        List<OutboundAction> actions = actionService.all();
        Map<Long, List<Long>> roles = actionService.roleIdsByAction();
        Map<Long, String> roleNames = new LinkedHashMap<>();
        actionService.roleOptions(OutboundSubjectType.MAINTENANCE_NEED).forEach(r -> roleNames.put(r.id(), r.name()));
        Map<Long, String> forms = new LinkedHashMap<>();
        formRepository.findAllById(actions.stream().map(OutboundAction::getFormDefinitionId).filter(java.util.Objects::nonNull)
                .distinct().toList()).forEach(f -> forms.put(f.getId(), f.getTitle()));
        return actions.stream().map(a -> actionView(a, targetNames, forms.get(a.getFormDefinitionId()), a.isAllRoles()
                ? "همهٔ نقش‌های مجاز" : roles.getOrDefault(a.getId(), List.of()).stream()
                        .map(id -> roleNames.getOrDefault(id, "#" + id)).collect(java.util.stream.Collectors.joining("، ")))).toList();
    }

    private static ActionView actionView(OutboundAction a, Map<Long, String> targetNames, String formTitle, String roles) {
        int rows = a.getBodyShape().hasMapping() && a.getBodyMapping() != null
                ? BodyMapping.parse(a.getBodyMapping()).rows().size() : 0;
        return new ActionView(a.getId(), a.getLabel(), a.getSubject().labelFa(), formTitle,
                a.isOnPanel() && a.isOnTablet() ? "پنل و تبلت" : a.isOnTablet() ? "تبلت" : "پنل", roles, targetNames.getOrDefault(a.getTargetId(), "#" + a.getTargetId()),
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
        List<Object[]> actionRows = actionViews(targetNames).stream().map(a -> new Object[]{
                a.id(), a.label(), a.subjectLabel(), a.formTitle(), a.shownOn(), a.roles(), a.targetName(), a.bodyShapeLabel(), a.rowCount(), a.questionCount(),
                ListExportSupport.yesNo(a.oneOpen()), a.mappingVersion(), a.active() ? "فعال" : "غیرفعال"}).toList();
        exportSupport.writeSheets(response, "outbound-actions-export.xlsx", List.of(
                new ExcelUtils.ReportSheet("سامانه‌های مقصد", new String[]{
                        "شناسه", "نام", "مقصد", "احراز هویت", "هدرهای ثابت", "وضعیت"}, exportSupport.capped(targetRows)),
                new ExcelUtils.ReportSheet("دکمه‌ها", new String[]{
                        "شناسه", "عنوان", "محل", "فرم", "پنل / تبلت", "نقش‌ها", "سامانهٔ مقصد", "بدنه", "ردیف‌های نگاشت", "پرسش‌ها",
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
    public String actionForm(@PathVariable(required = false) Long id, @RequestParam(required = false) String subject,
                             @RequestParam(required = false) Long formId, Model model) {
        OutboundAction action = id == null ? null : actionService.require(id);
        OutboundSubjectType asked = OutboundSubjectType.parse(subject);
        OutboundShownForm shown = action != null ? OutboundShownForm.of(action, actionService.roleIds(id))
                : OutboundShownForm.blank(asked == null ? OutboundSubjectType.MAINTENANCE_NEED : asked, formId, List.of());
        List<Question> questions = action == null ? List.of() : OutboundActionDefinition.parseQuestions(action.getQuestions());
        BodyMapping mapping = action == null || action.getBodyMapping() == null ? null : BodyMapping.parse(action.getBodyMapping());
        AnswerMapping answer = action == null ? AnswerMapping.defaults() : AnswerMapping.parse(action.getAnswerMapping());
        return fillActionForm(model, action, shown, questionSlots(questions), rowSlots(mapping),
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
        for (int i = 0; i < values(request, "qKey").length && i < 2 * OutboundActionDefinition.MAX_QUESTIONS; i++) {
            questions.add(new QuestionSlot(text(at(values(request, "qKey"), i)), text(at(values(request, "qLabel"), i)),
                    or(at(values(request, "qKind"), i), "SHORT_TEXT"), "true".equals(at(values(request, "qRequired"), i)),
                    text(at(values(request, "qOptions"), i)), or(at(values(request, "qPrefill"), i), "NONE"),
                    or(at(values(request, "qValueType"), i), "TEXT")));
        }
        List<RowSlot> rows = new ArrayList<>();
        String[] paths = values(request, "rowPath");
        for (int i = 0; i < paths.length && i < 2 * OutboundActionDefinition.MAX_ROWS; i++) {
            rows.add(new RowSlot(text(paths[i]), text(at(values(request, "rowSource"), i)),
                    text(at(values(request, "rowConstant"), i)), text(at(values(request, "rowTimeFormat"), i)),
                    or(at(values(request, "rowSendAs"), i), "AS_IS"), or(at(values(request, "rowWhenEmpty"), i), "OMIT"),
                    or(at(values(request, "rowSupUnits"), i), "OWN"), or(at(values(request, "rowSupCount"), i), "ALL"),
                    or(at(values(request, "rowSupAs"), i), "CODES"), text(at(values(request, "rowMap"), i)),
                    or(at(values(request, "rowMapType"), i), "TEXT"), "true".equals(at(values(request, "rowMapKeep"), i))));
        }
        AnswerSlot answer = new AnswerSlot(request.getParameter("ansExternalId"), request.getParameter("ansUrl"),
                request.getParameter("ansMessage"), request.getParameter("ansSuccessPointer"),
                request.getParameter("ansSuccessEquals"), request.getParameter("ansExternalIdHeader"));
        model.addAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        return fillActionForm(model, typed, OutboundShownForm.typed(request), questions, rows, text(request.getParameter("standardAt")), answer);
    }

    private String fillActionForm(Model model, OutboundAction action, OutboundShownForm shown, List<QuestionSlot> questionSlots,
                                  List<RowSlot> rowSlots, String standardAt, AnswerSlot answer) {
        model.addAttribute("activePage", "outbound-actions");
        model.addAttribute("action", action);
        Filters filters = shown.filters();
        OutboundSubjectType subject = shown.subject();
        model.addAttribute("shown", shown);
        model.addAttribute("filters", filters);
        model.addAttribute("subjects", OutboundSubjectType.values());
        model.addAttribute("roleOptions", actionService.roleOptions(subject));
        model.addAttribute("conditionOperators", PAIRS.valueToTree(FieldGateOperators.labels()).toString());
        model.addAttribute("fieldChoices", choicesJson(subject, shown.formId(), filters.templateIds(), filters.classIds()));
        if (subject == OutboundSubjectType.FORM_SUBMISSION) {
            model.addAttribute("formOptions", formRepository.findByActiveTrueOrderByTitleAsc());
            model.addAttribute("chosenForm", shown.formId() == null ? null : formRepository.findById(shown.formId()).orElse(null));
        }
        if (subject == OutboundSubjectType.LOG_SHEET || subject == OutboundSubjectType.LOG_SHEET_ASSET) {
            model.addAttribute("categoryOptions", categoryRepository.findAllForPicker());
            model.addAttribute("chosenTemplates", filters.templateIds().isEmpty() ? List.of() : templateRepository.findAllById(filters.templateIds()));
        }
        model.addAttribute("chosenClasses", filters.classIds().isEmpty() ? List.of() : classRepository.findAllById(filters.classIds()));
        model.addAttribute("questionSlots", questionSlots);
        model.addAttribute("rowSlots", rowSlots);
        model.addAttribute("standardAt", standardAt);
        model.addAttribute("answer", answer);
        model.addAttribute("targetNames", actionService.targetNames());
        model.addAttribute("sourceGroups", sourceGroups(subject));
        model.addAttribute("answerOptions", answerOptions(questionSlots));
        model.addAttribute("blankQuestion", QuestionSlot.BLANK);
        model.addAttribute("blankRow", RowSlot.BLANK);
        model.addAttribute("sendAs", OutboundActionDefinition.SendAs.values());
        model.addAttribute("valueTypes", OutboundActionDefinition.ValueType.values());
        model.addAttribute("knownValues", knownValues(needService.needTypeChoices(List.of())));
        model.addAttribute("maxQuestions", OutboundActionDefinition.MAX_QUESTIONS);
        model.addAttribute("maxRows", OutboundActionDefinition.MAX_ROWS);
        model.addAttribute("timeFormats", TimeFormat.values());
        model.addAttribute("whenEmptyOptions", WhenEmpty.values());
        model.addAttribute("supervisorUnits", SupervisorUnits.values());
        model.addAttribute("questionKinds", OutboundActionDefinition.QuestionKind.values());
        var needTypes = needService.needTypeChoices(filters.needTypes());
        model.addAttribute("needTypeOptions", needTypes);
        // Only the units already chosen: a plant has hundreds, and the picker searches the rest remotely.
        model.addAttribute("chosenUnits", filters.unitIds().isEmpty() ? List.of() : unitRepository.findAllById(filters.unitIds()));
        model.addAttribute("priorityOptions", MaintenanceNeedPriority.values());
        model.addAttribute("stateOptions", List.of(MaintenanceNeedState.OPEN, MaintenanceNeedState.IN_PROGRESS));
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

    /** The fields the chosen form, templates or classes have, for the conditions, the ticked fields and the keys. */
    @GetMapping("/outbound-actions/options/fields")
    @PreAuthorize("hasAuthority('GET:/outbound-actions')")
    @ResponseBody
    public List<FieldChoice> fieldOptions(@RequestParam String subject,
            @RequestParam(required = false) Long formId, @RequestParam(required = false) List<Long> templateId,
            @RequestParam(required = false) List<Long> classId) {
        OutboundSubjectType type = OutboundSubjectType.parse(subject);
        return type == null ? List.of() : fieldChoices.choices(type, formId, bounded(templateId), bounded(classId));
    }

    private String choicesJson(OutboundSubjectType subject, Long formId, List<Long> templateIds, List<Long> classIds) {
        return PAIRS.valueToTree(fieldChoices.choices(subject, formId, bounded(templateIds), bounded(classIds))).toString();
    }

    /** A condition spans the templates or classes a person names, not hundreds of them. */
    private static List<Long> bounded(List<Long> ids) {
        return ids == null ? List.of() : ids.stream().filter(java.util.Objects::nonNull).distinct().limit(20).toList();
    }

    @GetMapping("/outbound-actions/options/templates")
    @PreAuthorize("hasAuthority('GET:/outbound-actions')")
    @ResponseBody
    public List<SelectOptionDto> templateOptions(@RequestParam(required = false) String q, @RequestParam(defaultValue = "30") int limit) {
        return templateRepository.search(q == null ? "" : q.trim(), PageRequest.of(0, Math.clamp(limit, 1, 100), Sort.by("name"))).stream()
                .map(t -> SelectOptionDto.of(String.valueOf(t.getId()), t.getName())).toList();
    }

    @GetMapping("/outbound-actions/options/classes")
    @PreAuthorize("hasAuthority('GET:/outbound-actions')")
    @ResponseBody
    public List<SelectOptionDto> classOptions(@RequestParam(required = false) String q, @RequestParam(defaultValue = "30") int limit) {
        return classRepository.search(q == null ? "" : q.trim(), PageRequest.of(0, Math.clamp(limit, 1, 100), Sort.by("name"))).stream()
                .map(c -> SelectOptionDto.of(String.valueOf(c.getId()), c.getName())).toList();
    }

    /** Searchable unit picker for «کجا دیده شود» — hundreds of units never go into the page (AGENTS.md §7b). */
    @GetMapping("/outbound-actions/options/operational-units")
    @PreAuthorize("hasAuthority('GET:/outbound-actions')")
    @ResponseBody
    public List<SelectOptionDto> operationalUnitOptions(
            @RequestParam(required = false) String q, @RequestParam(defaultValue = "30") int limit) {
        return optionsService.searchOperationalUnits(q, limit);
    }

    /** The request a press would send, built on a real record, sent nowhere. */
    @GetMapping("/outbound-actions/{id}/preview")
    @PreAuthorize("hasAuthority('GET:/outbound-actions')")
    public String preview(@PathVariable Long id, @RequestParam(required = false) Long recordId, Model model) {
        model.addAttribute("activePage", "outbound-actions");
        OutboundAction action = actionService.require(id);
        model.addAttribute("action", action);
        try {
            model.addAttribute("preview", actionService.preview(id, recordId,
                    actionService.user(SecurityUtils.currentUserId())));
        } catch (IllegalArgumentException | IllegalStateException | org.springframework.security.access.AccessDeniedException e) {
            model.addAttribute("previewError", ErrorTranslator.toFa(e.getMessage()));
        }
        return "outbound-action-preview";
    }

    OutboundActionService.Form actionForm(HttpServletRequest request) {
        Filters filters = OutboundShownForm.read(request);
        List<Question> questions = questions(request);
        OutboundBodyShape shape = OutboundBodyShape.fromForm(request.getParameter("bodyShape"));
        BodyMapping mapping = mapping(request, shape);
        AnswerMapping answer = answer(request);
        String targetId = request.getParameter("targetId");
        String maxBytes = request.getParameter("answerMaxBytes");
        return new OutboundActionService.Form(OutboundShownForm.typed(request).shown(), request.getParameter("label"),
                targetId == null || targetId.isBlank() ? null : Long.valueOf(targetId),
                "true".equals(request.getParameter("active")), "true".equals(request.getParameter("oneOpen")),
                filters, questions, shape, mapping, answer,
                maxBytes == null || maxBytes.isBlank() ? null : Integer.valueOf(maxBytes.trim()),
                OutboundShownForm.sentFields(request));
    }

    private static List<Question> questions(HttpServletRequest request) {
        List<Question> questions = new ArrayList<>();
        String[] qKeys = values(request, "qKey");
        for (int i = 0; i < qKeys.length; i++) {
            String label = text(at(values(request, "qLabel"), i));
            if (qKeys[i].isBlank() && label.isBlank()) {
                continue;
            }
            questions.add(new Question(qKeys[i], label,
                    OutboundActionDefinition.questionKind(at(values(request, "qKind"), i)),
                    "true".equals(at(values(request, "qRequired"), i)),
                    pairs(at(values(request, "qOptions"), i)).stream()
                            .map(p -> new OutboundActionDefinition.Choice(p.from(), p.to())).toList(),
                    "NEED_DESCRIPTION".equals(at(values(request, "qPrefill"), i))
                            ? OutboundActionDefinition.Prefill.NEED_DESCRIPTION : OutboundActionDefinition.Prefill.NONE,
                    OutboundActionDefinition.enumOf(OutboundActionDefinition.ValueType.class, at(values(request, "qValueType"), i))));
        }
        return questions;
    }

    /**
     * A pair editor's rows as it posts them: {@code [["کلاس ۱","11"],…]}. A row with both sides
     * empty is one the person added and left, and is skipped.
     */
    static List<OutboundActionDefinition.MappedValue> pairs(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        List<OutboundActionDefinition.MappedValue> out = new ArrayList<>();
        try {
            for (com.fasterxml.jackson.databind.JsonNode pair : PAIRS.readTree(json)) {
                var value = new OutboundActionDefinition.MappedValue(pair.path(0).asText(), pair.path(1).asText());
                if (!value.from().isEmpty() || !value.to().isEmpty()) {
                    out.add(value);
                }
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalArgumentException("فهرست گزینه‌ها خوانده نشد؛ صفحه را تازه کنید.");
        }
        return out;
    }

    private static String pairsJson(List<String[]> pairs) {
        return PAIRS.valueToTree(pairs).toString();
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper PAIRS = new com.fasterxml.jackson.databind.ObjectMapper();

    private static BodyMapping mapping(HttpServletRequest request, OutboundBodyShape shape) {
        BodyMapping mapping = null;
        if (shape.hasMapping()) {
            List<BodyRow> rows = new ArrayList<>();
            String[] paths = values(request, "rowPath");
            for (int i = 0; i < paths.length; i++) {
                String source = at(values(request, "rowSource"), i);
                if (paths[i].isBlank()) {
                    if (source == null || source.isBlank()) {
                        continue;
                    }
                    throw new IllegalArgumentException("برای ردیف " + (i + 1) + " («" + (source.startsWith("const:")
                            ? "مقدار ثابت" : OutboundCatalogue.labelOf(source)) + "») نام کلید را بنویسید، یا ردیف را حذف کنید.");
                }
                String field = null;
                ConstantType constantType = null;
                if (source != null && source.startsWith("const:")) {
                    constantType = OutboundActionDefinition.enumOf(ConstantType.class, source.substring(6));
                } else {
                    field = source;
                }
                rows.add(new BodyRow(paths[i], field, constantType, at(values(request, "rowConstant"), i),
                        OutboundActionDefinition.enumOf(TimeFormat.class, at(values(request, "rowTimeFormat"), i)),
                        OutboundActionDefinition.enumOf(OutboundActionDefinition.SendAs.class, at(values(request, "rowSendAs"), i)),
                        REQUIRED.equals(at(values(request, "rowWhenEmpty"), i)) ? WhenEmpty.OMIT
                                : OutboundActionDefinition.enumOf(WhenEmpty.class, at(values(request, "rowWhenEmpty"), i)),
                        REQUIRED.equals(at(values(request, "rowWhenEmpty"), i)),
                        new SupervisorOptions(
                                OutboundActionDefinition.enumOf(SupervisorUnits.class, at(values(request, "rowSupUnits"), i)),
                                OutboundActionDefinition.enumOf(SupervisorCount.class, at(values(request, "rowSupCount"), i)),
                                OutboundActionDefinition.enumOf(SupervisorAs.class, at(values(request, "rowSupAs"), i))),
                        field == null || OutboundCatalogue.typeOf(field) == null
                                || !OutboundCatalogue.typeOf(field).mayBeTranslated() ? null
                                : new OutboundActionDefinition.ValueMap(pairs(at(values(request, "rowMap"), i)),
                                OutboundActionDefinition.enumOf(OutboundActionDefinition.ValueType.class, at(values(request, "rowMapType"), i)),
                                "true".equals(at(values(request, "rowMapKeep"), i)))));
            }
            // «پیوست بدنهٔ استاندارد زیر کلید» belongs to MAPPED only: in BOTH the envelope is already
            // at the top level, so a key typed before switching to BOTH is dropped, not refused.
            mapping = new BodyMapping(rows, shape == OutboundBodyShape.MAPPED ? request.getParameter("standardAt") : null);
        }
        return mapping;
    }

    private static AnswerMapping answer(HttpServletRequest request) {
        return new AnswerMapping(request.getParameter("ansExternalId"), request.getParameter("ansUrl"),
                request.getParameter("ansMessage"), request.getParameter("ansSuccessPointer"),
                request.getParameter("ansSuccessEquals"), request.getParameter("ansExternalIdHeader"));
    }

    /** What the form's two live panels answer: a result, or the reason there is none yet. */
    public record DraftResult(OutboundActionService.Draft draft, String error) {}

    public record TrialResult(OutboundActionService.AnswerTrial trial, String error) {}

    /**
     * The body the form would send as it stands, unsaved — the save's own parsing and the press's own
     * builder, on a record the caller may see. Nothing is stored or sent. A definition that is not
     * complete yet is an answer (200 with the reason), not an error: the person is still typing.
     */
    @PostMapping("/outbound-actions/draft-preview")
    @PreAuthorize("hasAuthority('POST:/outbound-actions')")
    @ResponseBody
    public DraftResult draftPreview(HttpServletRequest request) {
        try {
            OutboundBodyShape shape = OutboundBodyShape.fromForm(request.getParameter("bodyShape"));
            String recordId = request.getParameter("previewRecordId");
            OutboundShownForm shown = OutboundShownForm.typed(request);
            return new DraftResult(actionService.previewDraft(new OutboundActionService.DraftForm(shown.subject(), shown.formId(),
                            request.getParameter("label"), shape, questions(request), mapping(request, shape),
                            OutboundShownForm.sentFields(request), OutboundShownForm.read(request)),
                    recordId != null && recordId.trim().matches("\\d{1,18}") ? Long.valueOf(recordId.trim()) : null,
                    actionService.user(SecurityUtils.currentUserId())), null);
        } catch (IllegalArgumentException | IllegalStateException
                 | org.springframework.security.access.AccessDeniedException e) {
            return new DraftResult(null, ErrorTranslator.toFa(e.getMessage()));
        }
    }

    /** Reads a pasted sample answer with the pointers typed in the form, by the delivery's own rules. */
    @PostMapping("/outbound-actions/answer-trial")
    @PreAuthorize("hasAuthority('POST:/outbound-actions')")
    @ResponseBody
    public TrialResult answerTrial(HttpServletRequest request) {
        try {
            String status = request.getParameter("trialStatus");
            String maxBytes = request.getParameter("answerMaxBytes");
            return new TrialResult(OutboundActionService.tryAnswer(answer(request),
                    status != null && status.trim().matches("\\d{3}") ? Integer.parseInt(status.trim()) : 0,
                    request.getParameter("trialBody"), request.getParameter("trialHeader"),
                    maxBytes != null && maxBytes.trim().matches("\\d{1,6}") ? Integer.parseInt(maxBytes.trim())
                            : OutboundActionService.DEFAULT_ANSWER_BYTES), null);
        } catch (IllegalArgumentException e) {
            return new TrialResult(null, ErrorTranslator.toFa(e.getMessage()));
        }
    }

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
    public record QuestionSlot(String key, String label, String kind, boolean required, String options, String prefill,
                               String valueType) {
        static final QuestionSlot BLANK = new QuestionSlot("", "", "SHORT_TEXT", false, "", "NONE", "TEXT");
    }

    static List<QuestionSlot> questionSlots(List<Question> questions) {
        List<QuestionSlot> slots = new ArrayList<>();
        for (Question q : questions) {
            // An option without a code of its own comes back with that box empty, as it was typed.
            slots.add(new QuestionSlot(q.key(), q.label(), q.kind().name(), q.required(),
                    pairsJson(q.choices().stream().map(c -> new String[]{c.label(),
                            c.value().equals(c.label()) ? "" : c.value()}).toList()), q.prefill().name(), q.valueType().name()));
        }
        return slots;
    }

    /** One mapping row slot; {@code source} is a catalogue key or {@code const:TYPE}. */
    public record RowSlot(String path, String source, String constant, String timeFormat, String sendAs,
                          String whenEmpty, String supUnits, String supCount, String supAs,
                          String map, String mapType, boolean mapKeep) {
        static final RowSlot BLANK = new RowSlot("", "", "", "", "AS_IS", "OMIT", "OWN", "ALL", "CODES", "", "TEXT", false);
    }

    static List<RowSlot> rowSlots(BodyMapping mapping) {
        List<RowSlot> slots = new ArrayList<>();
        if (mapping != null) {
            for (BodyRow r : mapping.rows()) {
                SupervisorOptions s = r.supervisors() == null ? SupervisorOptions.defaults() : r.supervisors();
                slots.add(new RowSlot(r.path(), r.field() != null ? r.field() : "const:" + r.constantType().name(),
                        r.constant() == null ? "" : r.constant(), r.timeFormat() == null ? "" : r.timeFormat().name(),
                        r.sendAs().name(), r.required() ? REQUIRED : r.whenEmpty().name(), s.units().name(), s.count().name(),
                        s.as().name(),
                        r.valueMap() == null ? "" : pairsJson(r.valueMap().values().stream()
                                .map(v -> new String[]{v.from(), v.to()}).toList()),
                        r.valueMap() == null ? "TEXT" : r.valueMap().type().name(),
                        r.valueMap() != null && r.valueMap().keepOthers()));
            }
        }
        return slots;
    }

    /** One thing a row can send; {@code type} tells the form which settings belong to it. */
    public record SourceOption(String value, String label, String type) {}

    public record SourceGroup(String label, List<SourceOption> options) {}

    /** What a row's «چه مقداری» picker offers, under headings: constants, then the closed catalogue. */
    static List<SourceGroup> sourceGroups(OutboundSubjectType subject) {
        Map<String, List<SourceOption>> groups = new LinkedHashMap<>();
        groups.put("مقدار ثابت", List.of(
                new SourceOption("const:TEXT", "متن ثابت", "CONST"),
                new SourceOption("const:NUMBER", "عدد ثابت", "CONST"),
                new SourceOption("const:BOOLEAN", "true / false ثابت", "CONST"),
                new SourceOption("const:NULL", "null", "CONST")));
        for (OutboundCatalogue.Entry entry : OutboundCatalogue.entries()) {
            if (!OutboundCatalogue.isOffered(entry.key(), subject)) {
                continue;
            }
            groups.computeIfAbsent(OutboundCatalogue.groupOf(entry.key()), g -> new ArrayList<>())
                    .add(new SourceOption(entry.key(), entry.labelFa(), entry.type().name()));
        }
        return groups.entrySet().stream().map(g -> new SourceGroup(g.getKey(), g.getValue())).toList();
    }

    /** The button's own answers; the page keeps this list in step while questions are edited. */
    static List<SourceOption> answerOptions(List<QuestionSlot> questions) {
        List<SourceOption> options = new ArrayList<>();
        for (QuestionSlot q : questions) {
            if (!q.key().isBlank()) {
                options.add(new SourceOption("answers." + q.key(), q.label(), "ANSWER"));
                if (OutboundActionDefinition.QuestionKind.CHOICE.name().equals(q.kind())) {
                    options.add(new SourceOption("answers." + q.key() + ".label", q.label() + " (متن گزینه)", "ANSWER"));
                }
            }
        }
        return options;
    }

    /** Our own values of the fields that have a short closed list, so «تبدیل مقدار» can offer them ready to fill. */
    private Map<String, String> knownValues(List<MaintenanceNeedService.NeedTypeOption> needTypes) {
        Map<String, List<String>> known = new LinkedHashMap<>();
        List<String> priorities = Arrays.stream(MaintenanceNeedPriority.values()).map(Enum::name).toList();
        known.put("need.priority", priorities);
        known.put("need.priority.label", Arrays.stream(MaintenanceNeedPriority.values()).map(MaintenanceNeedPriority::labelFa).toList());
        known.put("need.state", List.of(MaintenanceNeedState.OPEN.name(), MaintenanceNeedState.IN_PROGRESS.name()));
        known.put("need.state.label", List.of(MaintenanceNeedState.OPEN.labelFa(), MaintenanceNeedState.IN_PROGRESS.labelFa()));
        known.put("need.type.code", needTypes.stream().map(o -> o.code()).toList());
        known.put("need.type.label", needTypes.stream().map(o -> o.label()).toList());
        known.put("asset.criticality", Arrays.stream(com.hnp.backendofflinefirst.domain.AssetCriticality.values()).map(Enum::name).toList());
        known.put("asset.condition", Arrays.stream(com.hnp.backendofflinefirst.domain.AssetConditionState.values()).map(Enum::name).toList());
        known.put("reading.severity", List.of("WARNING", "DANGER"));
        known.put("filing.status", List.of("SUBMITTED", "APPROVED"));
        known.put("round.status", List.of("SUBMITTED", "APPROVED"));
        known.put("source.kind", List.of("ALARM", "FORM"));
        known.put("source.severity", List.of("WARNING", "DANGER"));
        known.put("source.alarm.priority", Arrays.stream(com.hnp.backendofflinefirst.domain.AlarmPriority.values()).map(Enum::name).toList());
        Map<String, String> json = new LinkedHashMap<>();
        known.forEach((field, values) -> json.put(field, PAIRS.valueToTree(values).toString()));
        return json;
    }

    // ================================================================== requests

    @GetMapping("/outbound-requests")
    @PreAuthorize("hasAuthority('GET:/outbound-actions')")
    public String requests(@RequestParam(required = false) String state,
                           @RequestParam(required = false) Long actionId,
                           @RequestParam(required = false) Long targetId,
                           @RequestParam(required = false) String subject,
                           @RequestParam(required = false) Long recordId,
                           @RequestParam(defaultValue = "0") int page,
                           @RequestParam(required = false) Integer size,
                           Model model) {
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        OutboundRequestState stateFilter = OutboundRequestState.parse(state);
        OutboundSubjectType subjectFilter = OutboundSubjectType.parse(subject);
        var result = requestService.search(stateFilter, actionId, targetId, subjectFilter, recordId, page, pageSize);
        model.addAttribute("activePage", "outbound-actions");
        model.addAttribute("requests", result.getContent());
        model.addAttribute("stateFilter", stateFilter == null ? "" : stateFilter.name());
        model.addAttribute("actionFilter", actionId);
        model.addAttribute("targetFilter", targetId);
        model.addAttribute("subjectFilter", subjectFilter == null ? "" : subjectFilter.name());
        model.addAttribute("recordFilter", recordId);
        model.addAttribute("subjects", OutboundSubjectType.values());
        model.addAttribute("states", OutboundRequestState.values());
        model.addAttribute("actionOptions", actionService.all());
        model.addAttribute("targetOptions", targetService.all());
        model.addAttribute("failedRequests", requestService.countFailed());
        model.addAttribute("maxAttempts", delivery.maxAttempts());
        model.addAttribute("linkable", linkable(result.getContent()));
        model.addAttribute("moved", requestService.moved(result.getContent()));
        WebListSupport.addPagination(model, result, null, page, pageSize);
        return "outbound-requests";
    }

    @GetMapping("/outbound-requests/export")
    @PreAuthorize("hasAuthority('GET:/outbound-actions')")
    public void exportRequests(@RequestParam(required = false) String state,
                               @RequestParam(required = false) Long actionId,
                               @RequestParam(required = false) Long targetId,
                               @RequestParam(required = false) String subject,
                               @RequestParam(required = false) Long recordId,
                               HttpServletResponse response) throws IOException {
        var rows = requestService.search(OutboundRequestState.parse(state), actionId, targetId, OutboundSubjectType.parse(subject), recordId,
                exportSupport.unsorted());
        exportSupport.write(response, "outbound-requests-export.xlsx", "درخواست‌ها", new String[]{
                "شناسه", "زمان درخواست", "دکمه", "سامانهٔ مقصد", "محل", "شمارهٔ مورد", "وضعیت", "شمارهٔ خارجی",
                "پیام سامانهٔ مقصد", "تلاش", "آخرین تلاش", "آخرین کد پاسخ", "آخرین خطا", "نسخهٔ نگاشت"
        }, ListExportSupport.rows(rows, r -> new Object[]{
                r.getId().toString(), exportSupport.date(r.getRequestedAt()), r.getActionLabel(), r.getTargetName(),
                r.getSubject().labelFa(), r.getRecordId(), r.getState().labelFa(), r.getExternalId(), r.getExternalMessage(), r.getAttempts(),
                exportSupport.date(r.getLastAttemptAt()), r.getLastStatusCode(), DeliveryErrorText.wordingOf(r.getLastError()), r.getMappingVersion()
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

    /** Sends one request to the server its system has moved to: a decision about data, so a permission of its own (V90). */
    @PostMapping("/outbound-requests/{id}/readdress")
    @PreAuthorize("hasAuthority('POST:/outbound-requests/{id}/readdress')")
    public String readdress(@PathVariable String id, RedirectAttributes ra) {
        try {
            requestService.readdress(UUID.fromString(id), SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", "درخواست برای فرستادن به نشانی جدید در صف قرار گرفت.");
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
    java.util.Set<UUID> linkable(List<OutboundRequest> requests) {
        java.util.Set<UUID> out = new java.util.HashSet<>();
        for (OutboundRequest r : requests) {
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

}
