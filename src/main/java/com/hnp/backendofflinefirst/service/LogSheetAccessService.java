package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.excuse.domain.ExcuseKind;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseState;
import com.hnp.backendofflinefirst.domain.LogSheetListFilter;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import com.hnp.backendofflinefirst.security.Capabilities;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Enforces operational-unit scope on log sheet list/detail for USER role. */
@Service
@RequiredArgsConstructor
public class LogSheetAccessService {

    private final LogSheetRepository logSheetRepository;
    private final OperationalUnitScopeService unitScopeService;
    private final EntityManager entityManager;

    public List<LogSheet> findVisibleLogSheets(String statusFilter) {
        return findVisibleLogSheets(LogSheetListFilter.ofStatus(statusFilter),
                WebListSupport.pageable(0, Integer.MAX_VALUE)).getContent();
    }

    /**
     * The rows the current user may see, narrowed by everything the list page offers.
     *
     * <p><b>One method, so the page and its Excel export cannot disagree.</b> They take the same
     * {@link LogSheetListFilter}; see that type for why the alternative was a defect waiting to
     * be mailed to somebody.
     *
     * <p>Unit scope is applied here and is not part of the filter: a filter is what the user
     * asked for, and scope is what they are allowed. An empty visible set short-circuits to an
     * empty page rather than reaching the database with {@code IN ()}.
     */
    public Page<LogSheet> findVisibleLogSheets(LogSheetListFilter filter, Pageable pageable) {
        Collection<Long> unitIds = visibleUnitIdsOrNull();
        if (unitIds != null && unitIds.isEmpty()) {
            return Page.empty(pageable);
        }
        return logSheetRepository.findAll(visibleSpecification(filter, unitIds), pageable);
    }

    /**
     * One row of the list's Excel file: the columns it writes and nothing else.
     *
     * <p>A {@link LogSheet} carries the round's frozen definitions — five {@code jsonb} snapshots,
     * tens of kilobytes a row — and the file shows none of them. Read as entities, 10,000 rounds
     * took 48 seconds and hundreds of megabytes; the export ceiling is 200,000 (R-34).
     */
    public record ExportRow(Long id, String templateName, Long operationalUnitId, String scopeSummary,
                            LogSheetStatus status, Long assigneeUserId, Long dueAt, Long completedAt,
                            Long createdAt, String categoryName, ExcuseKind excuseKind, ExcuseState excuseState) {}

    /** The rows {@link #findVisibleLogSheets} would show, newest first, as {@link ExportRow}s. */
    public List<ExportRow> findVisibleForExport(LogSheetListFilter filter, int limit) {
        Collection<Long> unitIds = visibleUnitIdsOrNull();
        if (unitIds != null && unitIds.isEmpty()) {
            return List.of();
        }
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<ExportRow> query = cb.createQuery(ExportRow.class);
        Root<LogSheet> root = query.from(LogSheet.class);
        query.select(cb.construct(ExportRow.class, root.get("id"), root.get("templateName"),
                        root.get("operationalUnitId"), root.get("scopeSummary"), root.get("status"),
                        root.get("assigneeUserId"), root.get("dueAt"), root.get("completedAt"),
                        root.get("createdAt"), root.get("categoryName"),
                        root.get("excuseKind"), root.get("excuseState")))
                .where(visibleSpecification(filter, unitIds).toPredicate(root, query, cb))
                .orderBy(cb.desc(root.get("id")));
        return entityManager.createQuery(query).setMaxResults(Math.max(1, limit)).getResultList();
    }

    /**
     * The predicates behind the list, in one place.
     *
     * <p>{@code unitIds == null} means unrestricted — {@code visibleUnitIds()} answers null for an
     * administrator, which is the trap AGENTS.md records — so the scope predicate is added only
     * when there is a scope.
     *
     * <p>The search term is matched with {@code lower(coalesce(column, ''))} built through the
     * criteria builder, so the bound parameter is typed and AGENTS.md #13's {@code bytea}
     * inference cannot arise. That is what lets one method serve both the searched and the
     * unsearched case; as JPQL it needed two.
     *
     * <p><b>It also matches the responsible unit</b>, by name or by code. That one cannot be a
     * column comparison: {@code log_sheets} denormalises the template name and the operator name
     * but keeps only {@code operational_unit_id}, and the field is a plain {@code Long} rather
     * than an association, so there is nothing to join. An <em>uncorrelated</em> subquery over
     * {@code operational_units} is the cheap shape — it does not depend on the outer row, so
     * PostgreSQL evaluates it once per statement and hashes the result, rather than once per log
     * sheet. The alternative, resolving the ids in Java first, is a second round trip and an
     * {@code IN} list that grows with the plant.
     *
     * <p>Searching the <b>code</b> as well as the name is deliberate: plant-wide there are
     * hundreds of units and their names repeat, which is the same reason
     * {@code ReferenceLabelService.operationalUnitCodeAndName} exists.
     *
     * <p>The date bounds are half-open — {@code >= from}, {@code < to} — on the one column the
     * filter names. See {@link com.hnp.backendofflinefirst.domain.LogSheetDateField}.
     */
    private Specification<LogSheet> visibleSpecification(LogSheetListFilter filter,
                                                         Collection<Long> unitIds) {
        return (root, query, cb) -> {
            List<Predicate> where = new ArrayList<>();
            if (unitIds != null) {
                where.add(root.get("operationalUnitId").in(unitIds));
            }
            if (filter.status() != null) {
                where.add(cb.equal(root.get("status"), filter.status()));
            }
            if (filter.hasTerm()) {
                String like = "%" + filter.term().toLowerCase() + "%";
                Subquery<Long> matchingUnits = query.subquery(Long.class);
                Root<OperationalUnit> unit = matchingUnits.from(OperationalUnit.class);
                matchingUnits.select(unit.get("id")).where(cb.or(
                        cb.like(cb.lower(cb.coalesce(unit.get("name"), "")), like),
                        cb.like(cb.lower(cb.coalesce(unit.get("code"), "")), like)));
                List<Predicate> anyOf = new ArrayList<>(List.of(
                        cb.like(cb.lower(cb.coalesce(root.get("templateName"), "")), like),
                        cb.like(cb.lower(cb.coalesce(root.get("operatorName"), "")), like),
                        // A sheet with no unit matches nothing here: NULL IN (…) is NULL, not
                        // false, and either way it is not a match — which is correct.
                        root.get("operationalUnitId").in(matchingUnits)));
                // «برگه ۴۷۱۱» is the single most common thing a supervisor types (roadmap §26):
                // a whole-number term also matches the sheet's own id, by the primary key.
                // Still OR-ed with the text columns, so a template whose name contains digits
                // keeps matching exactly as it did.
                Long asId = filter.termAsId();
                if (asId != null) {
                    anyOf.add(cb.equal(root.get("id"), asId));
                }
                where.add(cb.or(anyOf.toArray(new Predicate[0])));
            }
            // A filter narrows the scope above, never replaces it: `unitIds` (when scoped) is
            // still in `where`, so a unit outside it yields an empty AND rather than that unit's
            // rows. Exactly the unit, not its descendants — the dashboard's per-unit row groups
            // by operational_unit_id, and its link has to open the rounds it counted.
            if (filter.unitId() != null) {
                where.add(cb.equal(root.get("operationalUnitId"), filter.unitId()));
            }
            if (filter.templateId() != null) {
                where.add(cb.equal(root.get("templateId"), filter.templateId()));
            }
            if (filter.origin() != null) {
                where.add(cb.equal(root.get("origin"), filter.origin()));
            }
            if (filter.assigneeUserId() != null) {
                where.add(cb.equal(root.get("assigneeUserId"), filter.assigneeUserId()));
            }
            if (filter.categoryId() != null) {
                where.add(cb.equal(root.get("categoryId"), filter.categoryId()));
            }
            // The dashboard's «عقب‌افتاده», by the same three conditions: still open, has a
            // deadline, and the deadline is before the one «now» this request judged by. A round
            // with no deadline cannot be late; a delivered one is not open.
            if (filter.overdueOnly()) {
                where.add(root.get("status").in(OPEN_STATUSES));
                where.add(cb.isNotNull(root.get("dueAt")));
                where.add(cb.lessThan(root.get("dueAt"), filter.overdueAsOf()));
            }
            if (filter.fromAt() != null) {
                where.add(cb.greaterThanOrEqualTo(
                        root.get(filter.dateField().attribute()), filter.fromAt()));
            }
            if (filter.toAt() != null) {
                where.add(cb.lessThan(
                        root.get(filter.dateField().attribute()), filter.toAt()));
            }
            return cb.and(where.toArray(new Predicate[0]));
        };
    }

    public Map<String, Long> countVisibleByStatus() {
        Collection<Long> unitIds = visibleUnitIdsOrNull();
        if (unitIds != null && unitIds.isEmpty()) {
            return Map.of();
        }
        Map<String, Long> out = new LinkedHashMap<>();
        for (Object[] row : logSheetRepository.countGroupedByStatus(unitIds)) {
            LogSheetStatus status = (LogSheetStatus) row[0];
            String key = status == null ? com.hnp.backendofflinefirst.ui.FaMessages.UNKNOWN : status.name();
            out.put(key, (Long) row[1]);
        }
        return out;
    }

    public Map<String, Long> countVisibleByTemplateName() {
        Collection<Long> unitIds = visibleUnitIdsOrNull();
        if (unitIds != null && unitIds.isEmpty()) {
            return Map.of();
        }
        Map<String, Long> out = new LinkedHashMap<>();
        for (Object[] row : logSheetRepository.countGroupedByTemplateName(unitIds)) {
            out.put((String) row[0], (Long) row[1]);
        }
        return out;
    }

    /**
     * How many rounds the list would show for this filter — the list's own predicate, so the
     * dashboard's «در انتظار تأیید» and the list it opens cannot disagree (2026-12-13).
     */
    public long countVisible(LogSheetListFilter filter) {
        Collection<Long> unitIds = visibleUnitIdsOrNull();
        if (unitIds != null && unitIds.isEmpty()) {
            return 0L;
        }
        return logSheetRepository.count(visibleSpecification(filter, unitIds));
    }

    public long countVisible() {
        Collection<Long> unitIds = visibleUnitIdsOrNull();
        if (unitIds != null && unitIds.isEmpty()) {
            return 0L;
        }
        return logSheetRepository.countVisible(unitIds);
    }

    /** Sheets currently assigned to the user and still open (their inbox). */
    public List<LogSheet> findAssignedTo(Long userId) {
        return logSheetRepository.findByAssigneeUserIdAndStatusIn(
                userId, List.of(LogSheetStatus.ASSIGNED, LogSheetStatus.IN_PROGRESS));
    }

    /** Pending, unassigned sheets in the user's accessible units (the pick-up pool). */
    public List<LogSheet> findAvailablePool(Long userId) {
        Set<Long> unitIds = unitScopeService.getAccessibleUnitIds(userId);
        if (unitIds.isEmpty()) return List.of();
        return logSheetRepository.findByOperationalUnitIdInAndStatus(unitIds, LogSheetStatus.PENDING);
    }

    /**
     * Open sheets in supervised units that are assigned to someone other than the
     * supervisor (for mobile release / reassign while online).
     */
    /** The statuses that make a sheet "still open" for the supervisor's team list. */
    private static final Set<LogSheetStatus> TEAM_OPEN_STATUSES =
            Set.of(LogSheetStatus.ASSIGNED, LogSheetStatus.IN_PROGRESS);

    /**
     * Open in the dashboard's sense — «باز» there is exactly these three, and the list's
     * «عقب‌افتاده» filter must count the rounds that column counted (docs/reports.md §0).
     */
    private static final Set<LogSheetStatus> OPEN_STATUSES =
            Set.of(LogSheetStatus.PENDING, LogSheetStatus.ASSIGNED, LogSheetStatus.IN_PROGRESS);

    public List<LogSheet> findTeamOpenForSupervisor(Long supervisorId) {
        Set<Long> unitIds = unitScopeService.getSupervisorScopeUnitIds(supervisorId);
        if (unitIds.isEmpty()) return List.of();
        return logSheetRepository.findOpenInUnitsAssignedToOthers(
                unitIds, TEAM_OPEN_STATUSES, supervisorId);
    }

    public LogSheet requireVisibleLogSheet(Long id) {
        LogSheet sheet = logSheetRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Log sheet not found."));
        if (!canView(sheet)) {
            throw new AccessDeniedException("Access to this log sheet is not allowed.");
        }
        return sheet;
    }

    /**
     * The sheet, refused unless this actor may <b>change</b> it — not merely see it.
     *
     * <h2>Why "visible" was the wrong question for a write</h2>
     *
     * <p>{@link #canView} is unit-scoped: an operator sees every sheet in their operational unit,
     * which is what the inbox and the lists are built on. Readings never used it as a write gate —
     * only the current assignee may complete a sheet, and a submission from anyone else is stored
     * as {@code SUPERSEDED} rather than applied. Attachments did, and the difference was a real
     * gap: one operator could add a photograph to, or delete one from, a colleague's round in the
     * same unit, on either surface.
     *
     * <p>What makes it easy to miss is that a test appeared to cover it.
     * {@code stopsAllowingItTheMomentTheSheetLeavesTheirHands} asserts an upload turns 403 the
     * moment the assignee is cleared — but it first removes the operator from every unit, so
     * {@code canView} was falling back to the assignee check for want of anything else. With unit
     * membership intact, which is the normal case, it never refused.
     *
     * <h2>The rule</h2>
     *
     * <p>Assignee, or {@link Capabilities#LOGSHEET_COMPLETE_WEB_ANY}. Deliberately <b>wider</b>
     * than {@code LogSheetWebCompletionAccess.canCompleteOnWeb}, and every case that one admits is
     * a case this one admits too — the capability outright, and its other two branches both
     * require the actor to be the assignee. So the web fill page cannot lose a path it had; the
     * controller still applies its own, narrower rule on top.
     *
     * <p>A sheet in the pool has no assignee, so only the capability opens it. That matches what
     * filling already does: the web form refuses an unassigned sheet without the capability, and
     * a tablet claims before it captures.
     */
    public LogSheet requireWritableLogSheet(Long id) {
        LogSheet sheet = requireVisibleLogSheet(id);
        if (!canWrite(sheet)) {
            throw new AccessDeniedException("This log sheet is not yours to change.");
        }
        return sheet;
    }

    /** @see #requireWritableLogSheet */
    public boolean canWrite(LogSheet sheet) {
        if (sheet == null) {
            return false;
        }
        if (SecurityUtils.hasCapability(Capabilities.LOGSHEET_COMPLETE_WEB_ANY)) {
            return true;
        }
        return isOwnWork(sheet);
    }

    public boolean canView(LogSheet sheet) {
        if (!SecurityUtils.isUnitScopedOnly()) return true;
        if (isOwnWork(sheet)) return true;
        if (sheet.getOperationalUnitId() == null) return false;
        return unitScopeService.canAccessUnit(SecurityUtils.currentUserId(), sheet.getOperationalUnitId());
    }

    /**
     * The sheet this caller is personally holding.
     *
     * <p><b>Why this branch exists.</b> One action from an operator's point of view — "deliver
     * the work I did" — used to be judged by two different rules. {@code submitOne} asks only
     * whether the caller <em>is the assignee</em>; everything else went through unit scope. So
     * moving somebody between operational units while they were offline produced a round that
     * arrived complete and silently lost half of itself: the readings were accepted, and the
     * photographs (403), the NFC fault reports (refused), the bundle refresh and even the
     * sheet's own page in the panel were not. Nothing warned either side.
     *
     * <p>Removing somebody from a unit does not touch {@code assignee_user_id} and does not
     * touch their roles, so the submit path was right and the rest was inconsistent with it.
     * This is the same rule, written once, where every object-level check already passes.
     *
     * <p><b>The blast radius is one row and one person.</b> {@code assignee_user_id} is server
     * data, never a client parameter, and {@code release} / {@code reassign} / {@code takeover}
     * revoke it the instant ownership moves — a former assignee is refused again immediately.
     *
     * <p>Deliberately <b>not</b> applied to the list queries ({@link #visibleUnitIdsOrNull()}):
     * those are unit-scoped SQL, and a sheet in a unit the user no longer belongs to still does
     * not belong in that unit's listing. Their own work reaches them through «کارتابل من»
     * ({@code findAssignedTo}, which has never had a unit filter) and through the mobile inbox.
     */
    private boolean isOwnWork(LogSheet sheet) {
        Long userId = SecurityUtils.currentUserId();
        return userId != null && userId.equals(sheet.getAssigneeUserId());
    }

    public Long resolveOperationalUnitIdForSubmit(Long dtoUnitId) {
        if (dtoUnitId != null) {
            if (SecurityUtils.isUnitScopedOnly()) {
                Long userId = SecurityUtils.currentUserId();
                if (!unitScopeService.canAccessUnit(userId, dtoUnitId)) {
                    throw new AccessDeniedException("Selected operational unit is not allowed.");
                }
            }
            return dtoUnitId;
        }
        if (SecurityUtils.isUnitScopedOnly()) {
            return unitScopeService.getPrimaryUnitId(SecurityUtils.currentUserId());
        }
        return null;
    }

    /**
     * The units whose rounds the list may show this caller — for the list's own pickers, so a
     * picker never offers a unit whose rows the list would then refuse.
     *
     * <p><b>{@code null} means unrestricted, not «none»</b> (AGENTS.md: {@code visibleUnitIds()}
     * answering null for an unrestricted administrator is a trap that has already shipped once).
     * An empty set means no access at all.
     */
    public Collection<Long> visibleUnitIdsForList() {
        return visibleUnitIdsOrNull();
    }

    /**
     * {@code null} = unrestricted; empty = no access; otherwise unit id set.
     */
    private Collection<Long> visibleUnitIdsOrNull() {
        if (!SecurityUtils.isUnitScopedOnly()) {
            return null;
        }
        return unitScopeService.getAccessibleUnitIds(SecurityUtils.currentUserId());
    }
}
