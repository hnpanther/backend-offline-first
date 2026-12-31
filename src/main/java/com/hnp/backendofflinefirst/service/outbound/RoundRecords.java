package com.hnp.backendofflinefirst.service.outbound;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.repository.LogSheetCategoryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.service.LogSheetAccessService;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Filters;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Offered;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static com.hnp.backendofflinefirst.service.outbound.OutboundBodies.iso;
import static com.hnp.backendofflinefirst.service.outbound.OutboundBodies.put;

/** What a button on a round and a button on one asset of a round share: the round itself. */
@Component
@RequiredArgsConstructor
class RoundRecords {

    private final LogSheetRepository logSheetRepository;
    private final LogSheetAccessService accessService;
    private final LogSheetCategoryRepository categoryRepository;

    LogSheet visible(Long id) {
        return accessService.requireVisibleLogSheet(id);
    }

    /** The round's row lock: a void, an approval or a reopen waits for the press, or the press sees it. */
    LogSheet lockVisible(Long id) {
        LogSheet sheet = logSheetRepository.lockById(id)
                .orElseThrow(() -> new IllegalArgumentException("Log sheet not found."));
        if (!accessService.canView(sheet)) {
            throw new AccessDeniedException("Access to this log sheet is not allowed.");
        }
        return sheet;
    }

    static String closedReason(LogSheet sheet) {
        if (sheet.getStatus() != null && sheet.getStatus().isCompleted()) {
            return null;
        }
        return sheet.getStatus() == LogSheetStatus.VOIDED
                ? "این لاگ شیت ابطال شده است؛ درخواستی برای آن فرستاده نمی‌شود."
                : "این لاگ شیت هنوز ثبت نهایی نشده است؛ درخواستی برای آن فرستاده نمی‌شود.";
    }

    /** A round without a category or a template matches only a button that names none. */
    static boolean matches(LogSheet sheet, Filters filters) {
        return (filters.offered() == Offered.AFTER_SUBMIT || sheet.getStatus() == LogSheetStatus.APPROVED)
                && filters.allowsUnit(sheet.getOperationalUnitId())
                && (filters.categoryIds().isEmpty() || filters.categoryIds().contains(sheet.getCategoryId()))
                && (filters.templateIds().isEmpty() || filters.templateIds().contains(sheet.getTemplateId()));
    }

    void facts(LogSheet sheet, Map<String, Object> v, OutboundFacts shared) {
        v.put("round.id", sheet.getId());
        v.put("round.title", sheet.getTemplateName());
        v.put("round.category.name", sheet.getCategoryName());
        if (sheet.getCategoryId() != null) {
            categoryRepository.findById(sheet.getCategoryId()).ifPresent(c -> v.put("round.category.code", c.getCode()));
        }
        v.put("round.status", sheet.getStatus() == null ? null : sheet.getStatus().name());
        v.put("round.completedAt", sheet.getCompletedAt());
        v.put("round.submittedAt", sheet.getSubmittedAt());
        v.put("round.approvedAt", sheet.getApprovedAt());
        shared.personnelCode(sheet.getCompletedByUserId(), "round.completedBy.personnelCode", v);
    }

    static void envelope(ObjectNode data, OutboundFacts.Facts facts, OutboundBodies shared) {
        put(data, "previousRequestId", facts.get("request.previousId"));
        ObjectNode round = data.putObject("round");
        put(round, "id", facts.get("round.id"));
        put(round, "title", facts.get("round.title"));
        ObjectNode category = round.putObject("category");
        put(category, "code", facts.get("round.category.code"));
        put(category, "name", facts.get("round.category.name"));
        put(round, "status", facts.get("round.status"));
        put(round, "completedAt", iso((Long) facts.get("round.completedAt")));
        put(round, "submittedAt", iso((Long) facts.get("round.submittedAt")));
        put(round, "approvedAt", iso((Long) facts.get("round.approvedAt")));
        put(round, "completedByPersonnelCode", facts.get("round.completedBy.personnelCode"));
        shared.unit(round, facts);
    }

    List<LogSheet> recent(Predicate<LogSheetStatus> status) {
        return logSheetRepository.findTop30ByStatusInOrderByIdDesc(
                java.util.Arrays.stream(LogSheetStatus.values()).filter(status).toList()).stream()
                .filter(accessService::canView).toList();
    }
}
