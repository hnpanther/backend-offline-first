package com.hnp.backendofflinefirst.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.domain.AnswerCondition;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Filters;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Offered;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionService.Shown;
import jakarta.servlet.http.HttpServletRequest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * The «where, to whom, on what condition» half of a button's form (V89): read from a request, or from
 * a stored button. One shape for both, so a refused save shows again exactly what was typed.
 *
 * @param conditions the conditions as the page's editor holds them: a JSON list
 * @param sentFields the ticked fields, as the same kind of list
 */
public record OutboundShownForm(OutboundSubjectType subject, Long formId, boolean onPanel, boolean onTablet,
                                boolean allRoles, List<Long> roleIds, Filters filters, String conditions, String sentFields) {

    private static final ObjectMapper JSON = new ObjectMapper();

    static OutboundShownForm blank(OutboundSubjectType subject, Long formId, List<Long> roleIds) {
        return new OutboundShownForm(subject, formId, true, false, true, roleIds, Filters.none(), "[]", "[]");
    }

    static OutboundShownForm of(OutboundAction action, List<Long> roleIds) {
        Filters filters = Filters.parse(action.getFilters());
        return new OutboundShownForm(action.getSubject(), action.getFormDefinitionId(), action.isOnPanel(), action.isOnTablet(),
                action.isAllRoles(), roleIds, filters,
                JSON.valueToTree(filters.conditions().stream().map(AnswerCondition::toMap).toList()).toString(),
                JSON.valueToTree(OutboundActionDefinition.parseSentFields(action.getSentFields())).toString());
    }

    /** What was posted, for the page; a condition that cannot be read stays as typed and is refused by {@link #read}. */
    static OutboundShownForm typed(HttpServletRequest request) {
        OutboundSubjectType subject = subject(request);
        return new OutboundShownForm(subject, id(request.getParameter("formId")), on(request, "onPanel"), on(request, "onTablet"),
                !"CHOSEN".equals(request.getParameter("roleScope")), ids(request, "roleId"), filters(request, List.of()),
                jsonList(request.getParameter("conditions")), jsonList(request.getParameter("sentFields")));
    }

    static OutboundSubjectType subject(HttpServletRequest request) {
        OutboundSubjectType subject = OutboundSubjectType.parse(request.getParameter("subject"));
        return subject == null ? OutboundSubjectType.MAINTENANCE_NEED : subject;
    }

    Shown shown() {
        return new Shown(subject, formId, onPanel, onTablet, allRoles, roleIds);
    }

    /** The posted filters with their conditions, each refused by name when it is not complete. */
    static Filters read(HttpServletRequest request) {
        List<AnswerCondition> conditions = new ArrayList<>();
        for (JsonNode node : parse(request.getParameter("conditions"))) {
            AnswerCondition condition = AnswerCondition.parse(JSON.convertValue(node, Map.class));
            // A row added and left empty is not a condition.
            if (condition != null && !condition.field().isEmpty()) {
                conditions.add(condition);
            }
        }
        return filters(request, conditions);
    }

    static List<String> sentFields(HttpServletRequest request) {
        List<String> keys = new ArrayList<>();
        parse(request.getParameter("sentFields")).forEach(node -> keys.add(node.asText()));
        return keys;
    }

    private static Filters filters(HttpServletRequest request, List<AnswerCondition> conditions) {
        Offered offered = "AFTER_APPROVAL".equals(request.getParameter("filterOffered")) ? Offered.AFTER_APPROVAL : Offered.AFTER_SUBMIT;
        return new Filters(texts(request, "filterNeedType"), ids(request, "filterUnitId"), texts(request, "filterPriority"),
                texts(request, "filterState"), offered, ids(request, "filterCategoryId"), ids(request, "filterTemplateId"),
                ids(request, "filterClassId"), blankToNull(request.getParameter("filterMinSeverity")), conditions);
    }

    private static JsonNode parse(String raw) {
        try {
            JsonNode node = JSON.readTree(raw == null || raw.isBlank() ? "[]" : raw);
            if (node.isArray()) {
                return node;
            }
        } catch (JsonProcessingException e) {
            // Said below: the same answer for text that is no list.
        }
        throw new IllegalArgumentException("شرط‌ها یا فیلدهای انتخاب‌شده خوانده نشد؛ صفحه را تازه کنید.");
    }

    private static String jsonList(String raw) {
        try {
            return parse(raw).toString();
        } catch (IllegalArgumentException e) {
            return "[]";
        }
    }

    private static boolean on(HttpServletRequest request, String name) {
        return "true".equals(request.getParameter(name));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static Long id(String raw) {
        return raw != null && raw.trim().matches("\\d{1,18}") ? Long.valueOf(raw.trim()) : null;
    }

    private static List<Long> ids(HttpServletRequest request, String name) {
        return texts(request, name).stream().filter(s -> s.matches("\\d{1,18}")).map(Long::valueOf).toList();
    }

    private static List<String> texts(HttpServletRequest request, String name) {
        String[] values = request.getParameterValues(name);
        return values == null ? List.of() : Arrays.stream(values).filter(s -> s != null && !s.isBlank()).toList();
    }
}
