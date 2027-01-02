package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.TemplateParameterRules;
import com.hnp.backendofflinefirst.domain.AssetScanMode;
import com.hnp.backendofflinefirst.domain.AssetSelectionMode;
import com.hnp.backendofflinefirst.domain.LogSheetSizeLimits;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.domain.RecurrenceUnit;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetTemplate;
import com.hnp.backendofflinefirst.entity.LogSheetTemplateAsset;
import com.hnp.backendofflinefirst.logging.BusinessEventLogger;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateAssetRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateRepository;
import com.hnp.backendofflinefirst.security.Capabilities;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import com.hnp.backendofflinefirst.util.DateUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneId;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Owns log-sheet template creation/edit rules and schedule bookkeeping.
 * Creation authorization: ADMIN may target any unit; HIGH_USER and SUPERVISOR may
 * only target a unit they supervise (or a sub-unit of it). Edit/delete: ADMIN
 * and HIGH_USER only, within the same unit scope.
 */
@Service
@RequiredArgsConstructor
public class LogSheetTemplateService {

    private final LogSheetTemplateRepository templateRepository;
    private final ReferenceDocumentLinkCleaner referenceDocumentLinkCleaner;
    private final AssetClassRepository assetClassRepository;
    private final AssetEntryRepository assetEntryRepository;
    private final LogSheetTemplateAssetRepository templateAssetRepository;
    private final AssetHierarchyService assetHierarchyService;
    private final OperationalUnitScopeService unitScopeService;
    private final BusinessEventLogger businessEventLogger;
    private final LogSheetSizeLimits sizeLimits;
    private final LogSheetCategoryService categoryService;
    private final LogSheetRepository logSheetRepository;
    private final LogSheetGenerationService generationService;
    /** Null in a unit test that builds this service without the instruction store. */
    private final com.hnp.backendofflinefirst.repository.InstructionBlockRepository instructionBlocks;

    @Transactional
    public void saveParameterRules(Long id, long revision, TemplateParameterRules rules) {
        var template = templateRepository.lockForParameterEdit(id)
                .orElseThrow(() -> new IllegalArgumentException("Log sheet template not found."));
        assertCanEditOrDelete(template);
        if (template.getParameterRevision() != revision) {
            throw new IllegalStateException("Parameter rules have changed. Reload the template.");
        }
        rules.validate();
        var recipe = rules.equals(TemplateParameterRules.all()) ? null : rules;
        generationService.parameterPreview(template, recipe, true).requireValid();
        template.setParameterRules(recipe);
        template.setParameterRevision(revision + 1);
        template.setUpdatedAt(System.currentTimeMillis());
    }

    /**
     * Sets whether a round of this template may be completed with a required question of its own
     * unanswered (V79). Rounds already raised keep what they were raised with.
     */
    @Transactional
    public void saveRequireRoundAnswers(Long id, boolean required) {
        LogSheetTemplate template = templateRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Log sheet template not found."));
        assertCanManageUnit(template.getOperationalUnitId());
        template.setRequireRoundAnswers(required);
        template.setUpdatedAt(System.currentTimeMillis());
    }

    /** One constant for the whole application — see {@link DateUtils#TEHRAN}. */
    private static final ZoneId ZONE = DateUtils.TEHRAN;

    /**
     * Rejects the operation unless the current user may manage templates for this unit.
     *
     * <p>Writing a template is reserved for plant-wide roles: ADMIN anywhere, HIGH_USER within
     * the units they supervise. A SUPERVISOR is <strong>read-only</strong> on templates — they see
     * the ones belonging to their own units (see {@link #visibleUnitIds()}) but may not create,
     * edit, or delete any. Enforced here as well as by the endpoint permission, because the
     * permission set is user-editable and must not be the only gate.
     */
    public void assertCanManageUnit(Long unitId) {
        if (SecurityUtils.hasCapability(Capabilities.TEMPLATE_MANAGE_ANY_UNIT)) {
            return;
        }
        if (!canEditOrDelete()) {
            throw new AccessDeniedException("Only admin or senior supervisor may create or edit log sheet templates.");
        }
        Long userId = SecurityUtils.currentUserId();
        if (unitId == null || !unitScopeService.isSupervisorOf(userId, unitId)) {
            throw new AccessDeniedException("You may only manage templates for units you supervise.");
        }
    }

    /** The single source of truth for "may write a template". */
    public boolean canEditOrDelete() {
        return SecurityUtils.hasCapability(Capabilities.TEMPLATE_MANAGE);
    }

    /** Only plant-wide roles may point a template outside its unit's own locations. */
    public boolean canUnrestrictScope() {
        return !SecurityUtils.isUnitScopedOnly();
    }

    /**
     * Validates a hand-picked selection for an EXPLICIT template and returns it
     * de-duplicated, preserving the order the user chose.
     * <p>Every asset must exist and be active at save time. Assets are NOT required to be
     * inside the owning unit: an EXPLICIT template is the scheduled form of a custom log
     * sheet and may deliberately cover outside assets — the same capability the
     * {@code restrictScopeToUnit} flag grants SCOPE templates. A unit-scoped user is still
     * confined to their own unit's assets, mirroring {@code CustomLogSheetService.createCustom}.
     * <p>That confinement is currently <em>defence-in-depth</em>: template writes are limited to
     * ADMIN/HIGH_USER by {@link #assertCanManageUnit}, and neither role is unit-scoped, so no
     * writer reaches the unit-filtered branch today. It is kept so that relaxing the role rule
     * cannot silently reopen the escalation path.
     */
    private List<Long> validateExplicitAssets(LogSheetTemplate form, List<Long> assetIds) {
        return validateExplicitAssets(form, assetIds, Set.of());
    }

    /** The same check for one asset put on the list by itself ({@code TemplateCoverageService}). */
    void requireSelectable(LogSheetTemplate template, Long assetId) {
        validateExplicitAssets(template, List.of(assetId));
    }

    /**
     * @param alreadyListed what the stored list names. An asset made inactive since stays, so a template can
     *                      still be renamed or rescheduled while its retired equipment waits for a replacement.
     */
    private List<Long> validateExplicitAssets(LogSheetTemplate form, List<Long> assetIds, Set<Long> alreadyListed) {
        LinkedHashSet<Long> distinct = assetIds == null ? new LinkedHashSet<>()
                : assetIds.stream().filter(Objects::nonNull)
                        .collect(Collectors.toCollection(LinkedHashSet::new));
        if (distinct.isEmpty()) {
            throw new IllegalArgumentException("Select at least one asset for the log sheet template.");
        }
        List<AssetEntry> found = SecurityUtils.isUnitScopedOnly()
                ? assetEntryRepository.findVisibleActiveByIdInAndUnitIds(
                        Set.of(form.getOperationalUnitId()), distinct)
                : assetEntryRepository.findActiveByIdIn(distinct);
        Set<Long> missing = new java.util.HashSet<>(distinct);
        found.forEach(asset -> missing.remove(asset.getId()));
        missing.removeIf(id -> alreadyListed.contains(id)
                && assetEntryRepository.findById(id).map(asset -> !asset.isActive()).orElse(false));
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("Some selected assets are not available for this template.");
        }
        return List.copyOf(distinct);
    }

    /**
     * Refuses a template that would generate a sheet bigger than {@link LogSheetSizeLimits#max()}.
     *
     * <p>Checked on save because this is where a human is: the scope picker is open, and
     * narrowing it now costs one edit. The scheduler deliberately does <b>not</b> refuse — see
     * the class javadoc on {@code LogSheetSizeLimits} for why a silently skipped round is the
     * worse failure.
     *
     * <p>A {@code SCOPE} template is counted by resolving its scope, which is one extra
     * hierarchy read on template save — a rare operation, and the only way to know the answer,
     * since the asset list is not stored for this mode. Note what that means: passing here is
     * true <em>today</em>. The same scope can grow past the limit later without anyone touching
     * the template, and only the scheduler's warning will say so.
     */
    private void assertAssetCountWithinLimit(LogSheetTemplate form, List<Long> explicitAssets) {
        int count = switch (form.getAssetSelectionMode()) {
            case EXPLICIT -> explicitAssets.size();
            case NONE -> 0;
            case SCOPE -> countAssetsInScope(form);
        };
        sizeLimits.requireWithinMax(count);
    }

    private int countAssetsInScope(LogSheetTemplate form) {
        if (form.getScopeType() == null || form.getScopeId() == null || form.getClassId() == null) {
            return 0;
        }
        return assetHierarchyService
                .findAssetsInScope(form.getScopeType(), form.getScopeId(), form.getClassId())
                .size();
    }

    /** Rewrites an EXPLICIT template's frozen asset list wholesale; clears it for SCOPE. */
    private void replaceTemplateAssets(Long templateId, AssetSelectionMode mode, List<Long> assetIds) {
        templateAssetRepository.deleteByTemplateId(templateId);
        if (mode != AssetSelectionMode.EXPLICIT || assetIds == null || assetIds.isEmpty()) {
            return;
        }
        List<LogSheetTemplateAsset> rows = assetIds.stream().map(assetId -> {
            LogSheetTemplateAsset row = new LogSheetTemplateAsset();
            row.setTemplateId(templateId);
            row.setAssetId(assetId);
            return row;
        }).toList();
        templateAssetRepository.saveAll(rows);
    }

    /**
     * Freezes a {@code SCOPE} template's currently-resolved asset list, edited by the admin,
     * and converts the template to {@code EXPLICIT}.
     *
     * <p><strong>This is a one-way door, and the cost is not obvious afterwards.</strong> A
     * {@code SCOPE} template re-resolves on every run, so a pump installed next month joins the
     * round by itself. A converted template never will — the list is what the admin saved and
     * nothing else. The screen says so before it calls this; the method refuses to guess.
     *
     * <p>It also makes every asset in the list undeletable while the template exists
     * ({@code log_sheet_template_assets.asset_id} is {@code ON DELETE RESTRICT}, reported by
     * {@code MasterDataDeleteService}). That is correct, but it is a new restriction appearing
     * on assets that had none.
     *
     * <p>Already-generated sheets are untouched: their entries were frozen when they were
     * raised, which is the point of freezing them.
     *
     * @param assetIds the edited list — what the scope resolved to, plus the admin's additions,
     *                 minus their removals. Must not be empty: a template that gathers nothing
     *                 generates nothing, and silently, so it is rejected here.
     * @throws IllegalArgumentException if the template is already EXPLICIT, the list is empty,
     *                                  or an id is not an asset the caller may see
     */
    @Transactional
    public LogSheetTemplate convertToExplicit(Long templateId, List<Long> assetIds) {
        LogSheetTemplate template = requireVisible(templateId);
        assertCanEditOrDelete(template);

        if (template.getAssetSelectionMode() == AssetSelectionMode.EXPLICIT) {
            throw new IllegalArgumentException("This template already has a hand-picked asset list.");
        }
        // The same check create() and update() use for a hand-picked list — one validation
        // path, so a unit-scoped supervisor cannot reach an asset here that they could not
        // reach there. Taking the posted ids on trust would let them name another unit's asset
        // and read its values back through a round generated into their own unit.
        List<Long> distinct = validateExplicitAssets(template, assetIds);
        assertAssetCountWithinLimit(template, distinct);

        template.setAssetSelectionMode(AssetSelectionMode.EXPLICIT);
        // An EXPLICIT template carries no scope: leaving these set would make the list and the
        // scope disagree for ever, with nothing to say which one the next reader should believe.
        template.setScopeType(null);
        template.setScopeId(null);
        template.setClassId(null);
        template.setUpdatedAt(System.currentTimeMillis());
        LogSheetTemplate saved = templateRepository.save(template);

        replaceTemplateAssets(saved.getId(), AssetSelectionMode.EXPLICIT, distinct);
        businessEventLogger.templateUpdated(saved.getId(), saved.getName());
        return saved;
    }

    /** The frozen asset ids of an EXPLICIT template (empty for SCOPE templates). */
    public List<Long> assetIdsForTemplate(Long templateId) {
        if (templateId == null) {
            return List.of();
        }
        return templateAssetRepository.findAssetIdsByTemplateId(templateId);
    }

    /**
     * A unit-scoped supervisor may only build templates over their own unit's hierarchy.
     * Letting them clear the restriction would be a privilege escalation: they could scope
     * a template at another unit's assets and then read those values back through the log
     * sheets generated into their own unit. Enforced here (not only in the UI) because the
     * flag arrives as a plain form field.
     */
    private void applyScopeRestrictionPolicy(LogSheetTemplate form) {
        if (!canUnrestrictScope()) {
            form.setRestrictScopeToUnit(true);
        }
    }

    /** The column is NOT NULL; an absent form value means the classic scope-driven mode. */
    private static void normalizeSelectionMode(LogSheetTemplate form) {
        if (form.getAssetSelectionMode() == null) {
            form.setAssetSelectionMode(AssetSelectionMode.SCOPE);
        }
        normalizeScanMode(form);
    }

    /**
     * The scan mode, defaulted and then made to agree with the asset mode.
     *
     * <p>Null becomes {@link AssetScanMode#NFC}: that is what every template was before V11, and
     * a form posted by an older client or a test that never heard of the field must not silently
     * change how its rounds are walked.
     *
     * <p><b>A template with no assets is forced to {@code NONE}</b>, whatever the form said. The
     * two settings can contradict each other — the asset-mode select and the scan-mode select are
     * side by side and nothing stops a supervisor leaving «NFC» chosen while switching to «بدون
     * دارایی» — and of the two quiet resolutions only one is honest: there is nothing to scan, so
     * a stored requirement to scan is a promise the round can never keep. The tablet would offer
     * a scan button for a round with no asset behind any tag.
     */
    private static void normalizeScanMode(LogSheetTemplate form) {
        if (form.getAssetSelectionMode() == AssetSelectionMode.NONE) {
            form.setScanMode(AssetScanMode.NONE);
            return;
        }
        form.setScanMode(AssetScanMode.orDefault(form.getScanMode()));
    }

    /** {@code null} means no unit filter; otherwise only these unit ids are visible. */
    public Collection<Long> visibleUnitIds() {
        if (SecurityUtils.hasCapability(Capabilities.TEMPLATE_VIEW_ANY_UNIT)) {
            return null;
        }
        if (SecurityUtils.hasCapability(Capabilities.TEMPLATE_VIEW_SUPERVISED)) {
            Set<Long> ids = unitScopeService.getSupervisorScopeUnitIds(SecurityUtils.currentUserId());
            // -1 rather than an empty collection: an empty IN () list is a SQL error, and an
            // unfiltered query here would show every unit's templates — the opposite of intent.
            return ids.isEmpty() ? List.of(-1L) : ids;
        }
        return List.of(-1L);
    }

    public Page<LogSheetTemplate> findVisible(String q, Pageable pageable) {
        Collection<Long> unitIds = visibleUnitIds();
        if (unitIds == null) {
            return WebListSupport.pagedList(q, pageable, templateRepository::findAll, templateRepository::search);
        }
        return WebListSupport.pagedList(q, pageable,
                p -> templateRepository.findByOperationalUnitIdIn(unitIds, p),
                (term, p) -> templateRepository.searchInUnits(term, unitIds, p));
    }

    /** The same list narrowed to hand-picked templates that name an inactive asset (issue R-88). */
    public Page<LogSheetTemplate> findVisibleWithRetiredAssets(String q, Pageable pageable) {
        Collection<Long> unitIds = visibleUnitIds();
        String term = WebListSupport.searchTerm(q);
        return templateRepository.findWithRetiredAssets(term == null ? "" : term, unitIds == null,
                unitIds == null ? List.of(-1L) : unitIds, pageable);
    }

    public List<LogSheetTemplate> findVisibleAll() {
        Collection<Long> unitIds = visibleUnitIds();
        if (unitIds == null) {
            return templateRepository.findAllByOrderByIdDesc();
        }
        return templateRepository.findByOperationalUnitIdInOrderByIdDesc(unitIds);
    }

    public LogSheetTemplate requireVisible(Long id) {
        LogSheetTemplate template = templateRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Log sheet template not found."));
        if (!canView(template)) {
            throw new AccessDeniedException("Access to this template is not allowed.");
        }
        return template;
    }

    public boolean canView(LogSheetTemplate template) {
        Collection<Long> unitIds = visibleUnitIds();
        if (unitIds == null) {
            return true;
        }
        return template.getOperationalUnitId() != null && unitIds.contains(template.getOperationalUnitId());
    }

    public void assertCanEditOrDelete(LogSheetTemplate template) {
        if (!canEditOrDelete()) {
            throw new AccessDeniedException("Only admin or senior supervisor may edit or delete log sheet templates.");
        }
        assertCanManageUnit(template.getOperationalUnitId());
    }

    @Transactional
    public LogSheetTemplate create(LogSheetTemplate form) {
        return create(form, null);
    }

    @Transactional
    public LogSheetTemplate create(LogSheetTemplate form, List<Long> assetIds) {
        assertCanManageUnit(form.getOperationalUnitId());
        applyScopeRestrictionPolicy(form);
        normalizeSelectionMode(form);
        form.setParameterRules(null);
        form.setParameterRevision(0);
        // Required fields first: validateExplicitAssets dereferences the operational unit id,
        // whose presence is only guaranteed once validateRequiredFields has run.
        validateRequiredFields(form, null);
        List<Long> explicitAssets = form.getAssetSelectionMode() == AssetSelectionMode.EXPLICIT
                ? validateExplicitAssets(form, assetIds)
                : List.of();
        assertAssetCountWithinLimit(form, explicitAssets);
        // A new template may only choose an active category — validated before the save, so a
        // refusal leaves nothing behind (AGENTS.md §3, the detached-candidate rule).
        form.setCategoryId(categoryService.requireAssignable(form.getCategoryId(), null));
        long now = System.currentTimeMillis();
        // Brand-new template: every submitted value is a fresh user decision, so always check.
        DateUtils.requireFutureWithinYears(form.getScheduleStartAt(), now, "Schedule start date");
        form.setCreatedAt(now);
        form.setUpdatedAt(now);
        normalize(form);
        form.setNextRunAt(computeInitialNextRun(form, now));
        form.setLastRunAt(null);
        LogSheetTemplate saved = templateRepository.save(form);
        replaceTemplateAssets(saved.getId(), saved.getAssetSelectionMode(), explicitAssets);
        businessEventLogger.templateCreated(saved.getId(), saved.getName());
        return saved;
    }

    @Transactional
    public void update(Long id, LogSheetTemplate form) {
        update(id, form, null);
    }

    @Transactional
    public void update(Long id, LogSheetTemplate form, List<Long> assetIds) {
        LogSheetTemplate e = templateRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Log sheet template not found."));
        assertCanEditOrDelete(e);
        assertCanManageUnit(form.getOperationalUnitId());
        applyScopeRestrictionPolicy(form);
        normalizeSelectionMode(form);
        // See create(): the unit id must be validated before validateExplicitAssets reads it.
        validateRequiredFields(form, id);
        List<Long> explicitAssets = form.getAssetSelectionMode() == AssetSelectionMode.EXPLICIT
                ? validateExplicitAssets(form, assetIds, Set.copyOf(templateAssetRepository.findAssetIdsByTemplateId(id)))
                : List.of();
        assertAssetCountWithinLimit(form, explicitAssets);
        // Only re-validate "future, within N years" when the user is actually setting a NEW
        // start date — an existing template's original start naturally drifts into the past
        // as its recurring schedule keeps running, so re-checking an untouched value here
        // would incorrectly block ordinary edits (e.g. renaming) to a template that has been
        // live for a while.
        if (!Objects.equals(e.getScheduleStartAt(), form.getScheduleStartAt())) {
            DateUtils.requireFutureWithinYears(form.getScheduleStartAt(), System.currentTimeMillis(), "Schedule start date");
        }
        // Validated BEFORE the managed entity is touched (AGENTS.md §3). An inactive category the
        // template already names survives an unrelated edit; only a newly chosen one must be active.
        Long categoryId = categoryService.requireAssignable(form.getCategoryId(), e.getCategoryId());

        boolean scheduleChanged = scheduleFieldsChanged(e, form);

        e.setName(form.getName());
        e.setDescription(blankToNull(form.getDescription()));
        e.setScopeType(form.getScopeType());
        e.setScopeId(form.getScopeId());
        e.setClassId(form.getClassId());
        e.setOperationalUnitId(form.getOperationalUnitId());
        e.setRestrictScopeToUnit(form.getRestrictScopeToUnit());
        e.setAssetSelectionMode(form.getAssetSelectionMode());
        // Only ever the template's own future rounds: sheets already raised carry their own
        // frozen copy and are not revisited here.
        e.setScanMode(form.getScanMode());
        e.setGenerationMode(form.getGenerationMode());
        e.setRecurrenceUnit(form.getRecurrenceUnit());
        e.setRecurrenceEvery(form.getRecurrenceEvery());
        e.setScheduleStartAt(form.getScheduleStartAt());
        e.setScheduleActive(form.getScheduleActive());
        e.setCompletionWindowMinutes(form.getCompletionWindowMinutes());
        e.setActive(form.getActive() != null ? form.getActive() : true);
        // Only the template's future rounds: rounds already raised keep their frozen copy.
        e.setCategoryId(categoryId);
        e.setUpdatedAt(System.currentTimeMillis());
        normalize(e);
        long now = System.currentTimeMillis();
        Long computedNextRun = computeInitialNextRun(e, now);
        if (computedNextRun == null) {
            // Manual / inactive / incomplete schedule — never leave a stale cursor.
            e.setNextRunAt(null);
        } else if (scheduleChanged || e.getNextRunAt() == null) {
            // Schedule definition changed (or cursor missing) — re-seed from start/now.
            e.setNextRunAt(computedNextRun);
        }
        // else: keep the scheduler cursor (rename/scope/class edits must not move it)
        templateRepository.save(e);
        replaceTemplateAssets(id, e.getAssetSelectionMode(), explicitAssets);
        businessEventLogger.templateUpdated(id, e.getName());
    }

    /**
     * True when any field that defines "when to fire" changed vs the persisted entity.
     * Name, description, scope, class, unit, active, and completion window are excluded.
     */
    private static boolean scheduleFieldsChanged(LogSheetTemplate existing, LogSheetTemplate form) {
        return !java.util.Objects.equals(existing.getGenerationMode(), form.getGenerationMode())
                || !java.util.Objects.equals(existing.getScheduleActive(), form.getScheduleActive())
                || !java.util.Objects.equals(existing.getRecurrenceUnit(), form.getRecurrenceUnit())
                || !java.util.Objects.equals(existing.getRecurrenceEvery(), form.getRecurrenceEvery())
                || !java.util.Objects.equals(existing.getScheduleStartAt(), form.getScheduleStartAt());
    }

    /**
     * Deletes a template that has never raised a round. Its own configuration goes with it — the
     * fixed asset list, guides and questions (ON DELETE CASCADE) — and nothing else: every round
     * it raised holds a RESTRICT key to it, so one that has raised any is refused here, by name,
     * before anything is logged, and is deactivated instead. The rounds themselves never depend
     * on the template's rows: their questions and fields are frozen onto each sheet.
     */
    @Transactional
    public void delete(Long id) {
        templateRepository.findById(id).ifPresent(e -> {
            assertCanEditOrDelete(e);
            if (logSheetRepository.existsByTemplateId(id)) {
                throw new IllegalStateException("This log sheet template has raised log sheets and cannot be deleted.");
            }
            businessEventLogger.templateDeleted(id, e.getName());
            if (instructionBlocks != null) {
                instructionBlocks.deleteByOwnerTypeAndOwnerId(
                        com.hnp.backendofflinefirst.entity.InstructionBlock.OWNER_TEMPLATE, id);
            }
            templateRepository.deleteById(id);
            referenceDocumentLinkCleaner.unlinkOwner(
                    com.hnp.backendofflinefirst.domain.ReferenceDocumentOwnerType.TEMPLATE, id);
        });
    }

    /** Rejects generation when the template itself is deactivated. */
    public void assertActiveForGeneration(LogSheetTemplate template) {
        if (template == null || Boolean.FALSE.equals(template.getActive())) {
            throw new IllegalStateException("This log sheet template is inactive.");
        }
    }

    /**
     * True when the configured completion window is longer than the scheduled recurrence
     * interval — the previous occurrence(s) would still be open when the next one is
     * generated, so multiple overlapping sheets for the same assets can stack up. Informational
     * only: the caller surfaces this as a warning and never blocks create/update on it.
     */
    public boolean scheduleOverlapRisk(LogSheetTemplate form) {
        if (form.getGenerationMode() != GenerationMode.SCHEDULED) return false;
        if (!Boolean.TRUE.equals(form.getScheduleActive())) return false;
        if (form.getRecurrenceUnit() == null) return false;
        if (form.getCompletionWindowMinutes() == null || form.getCompletionWindowMinutes() <= 0) return false;
        int every = form.getRecurrenceEvery() != null ? Math.max(form.getRecurrenceEvery(), 1) : 1;
        long recurrenceMinutes = recurrenceIntervalMinutes(form.getRecurrenceUnit(), every);
        return form.getCompletionWindowMinutes() > recurrenceMinutes;
    }

    /** Approximate minutes-per-recurrence, deliberately rough for MONTH — this only feeds a heads-up warning. */
    private static long recurrenceIntervalMinutes(RecurrenceUnit unit, int every) {
        return switch (unit) {
            case MINUTE -> every;
            case HOUR -> every * 60L;
            case DAY -> every * 1_440L;
            case WEEK -> every * 10_080L;
            case MONTH -> every * 43_200L;
        };
    }

    private void validateRequiredFields(LogSheetTemplate form, Long excludeId) {
        String name = form.getName() == null ? null : form.getName().trim();
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Log sheet template name is required.");
        }
        form.setName(name);
        templateRepository.findByNameIgnoreCase(name).ifPresent(existing -> {
            if (!Objects.equals(excludeId, existing.getId())) {
                throw new IllegalArgumentException("Duplicate log sheet template name: " + name);
            }
        });
        if (form.getOperationalUnitId() == null) {
            throw new IllegalArgumentException("Operational unit is required for log sheet template.");
        }
        // A NONE template has no equipment in it at all, so there is nothing to scope, no
        // class to name and no list to pick. Checked before EXPLICIT because it is the mode
        // that requires the least, not the most.
        if (form.getAssetSelectionMode() == AssetSelectionMode.NONE) {
            return;
        }
        // An EXPLICIT template selects a frozen, hand-picked asset set instead of walking
        // the hierarchy, so scope/class are not required (and its assets may span classes).
        // The selection itself is validated in validateExplicitAssets.
        if (form.getAssetSelectionMode() == AssetSelectionMode.EXPLICIT) {
            return;
        }
        if (form.getScopeType() == null || form.getScopeType().isBlank()) {
            throw new IllegalArgumentException("Scope type is required for log sheet template.");
        }
        if (form.getScopeId() == null) {
            throw new IllegalArgumentException("Scope is required for log sheet template.");
        }
        if (form.getClassId() == null) {
            throw new IllegalArgumentException("Asset class is required for log sheet template.");
        }
        if (!assetClassRepository.existsById(form.getClassId())) {
            throw new IllegalArgumentException("Asset class not found.");
        }
        Long locationId = assetHierarchyService.resolveLocationIdForScope(form.getScopeType(), form.getScopeId());
        if (locationId == null) {
            throw new IllegalArgumentException("Scope not found.");
        }
        // Only enforced when the template restricts scope picking to the unit's own
        // locations. With the restriction off the scope may point anywhere — that is the
        // whole point of the flag (a unit made responsible for outside assets). Access is
        // unaffected: the work is still reachable only via log_sheets.operational_unit_id.
        if (!Boolean.FALSE.equals(form.getRestrictScopeToUnit())
                && !assetHierarchyService.scopeBelongsToOperationalUnit(
                        form.getScopeType(), form.getScopeId(), form.getOperationalUnitId())) {
            throw new IllegalArgumentException("Scope does not belong to the selected operational unit.");
        }
    }

    /** Normalizes inconsistent scheduling input into a coherent state. */
    private void normalize(LogSheetTemplate t) {
        t.setDescription(blankToNull(t.getDescription()));
        if (t.getActive() == null) {
            t.setActive(true);
        }
        if (t.getRestrictScopeToUnit() == null) {
            // Column is NOT NULL; an unchecked checkbox posts nothing. Default to the
            // safer, historical behaviour: scope confined to the unit's own locations.
            t.setRestrictScopeToUnit(true);
        }
        if (t.getGenerationMode() == null) {
            t.setGenerationMode(GenerationMode.MANUAL);
        }
        if (t.getScheduleActive() == null) {
            t.setScheduleActive(false);
        }
        if (t.getGenerationMode() != GenerationMode.SCHEDULED) {
            // Manual templates carry no live schedule.
            t.setScheduleActive(false);
            t.setNextRunAt(null);
        }
    }

    /**
     * First fire time for a scheduled template: the start time if it is still in
     * the future, otherwise the next boundary at/after now (missed runs skipped).
     */
    private Long computeInitialNextRun(LogSheetTemplate t, long now) {
        if (t.getGenerationMode() != GenerationMode.SCHEDULED
                || Boolean.FALSE.equals(t.getScheduleActive())
                || t.getRecurrenceUnit() == null) {
            return null;
        }
        long start = t.getScheduleStartAt() != null ? t.getScheduleStartAt() : now;
        if (start >= now) {
            return start;
        }
        RecurrenceUnit unit = t.getRecurrenceUnit();
        int every = t.getRecurrenceEvery() != null ? t.getRecurrenceEvery() : 1;
        long next = start;
        while (next < now) {
            next = unit.advance(next, every, ZONE);
        }
        return next;
    }

    private String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s;
    }
}
