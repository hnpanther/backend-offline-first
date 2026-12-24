package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.AssetScanMode;
import com.hnp.backendofflinefirst.domain.AssetSelectionMode;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.domain.LogSheetSizeLimits;
import com.hnp.backendofflinefirst.domain.LogSheetActionType;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.domain.RecurrenceUnit;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetTemplate;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateAssetRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateRepository;
import com.hnp.backendofflinefirst.repository.SubFunctionRepository;
import com.hnp.backendofflinefirst.util.DateUtils;
import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.TemplateParameterPlan;
import com.hnp.backendofflinefirst.domain.TemplateParameterRules;
import com.hnp.backendofflinefirst.dto.ScopedAssetPreviewRow;
import com.hnp.backendofflinefirst.logging.BusinessEventLogger;
import com.hnp.backendofflinefirst.util.AssetNfcSupport;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import com.hnp.backendofflinefirst.excuse.service.ExcuseEvents;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Creates log sheets from templates — either manually (on demand) or by the
 * scheduler. Each generated sheet starts as {@link LogSheetStatus#PENDING},
 * carries a {@code dueAt} derived from the template's completion window, and is
 * pre-populated with one entry per asset resolved from the template scope.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LogSheetGenerationService {

    private final LogSheetRepository logSheetRepository;
    private final LogSheetSizeLimits sizeLimits;
    private final LogSheetEntryRepository logSheetEntryRepository;
    private final LogSheetTemplateRepository templateRepository;
    private final LogSheetTemplateAssetRepository templateAssetRepository;
    private final AssetEntryRepository assetEntryRepository;
    private final SubFunctionRepository subFunctionRepository;
    private final AssetHierarchyService hierarchyService;
    private final LogSheetActionLogger actionLogger;
    private final BusinessEventLogger businessEventLogger;
    private final ReferenceLabelService referenceLabelService;
    private final LogSheetFieldDefinitionsService fieldDefinitionsService;
    private final LogSheetFieldService sheetFieldService;
    private final LogSheetCategoryService categoryService;
    /** Null in a unit test that builds this service without the instruction store. */
    private final InstructionBlockService instructionBlocks;
    private final ExcuseEvents excuseEvents;

    /** One constant for the whole application — see {@link DateUtils#TEHRAN}. */
    private static final ZoneId ZONE = DateUtils.TEHRAN;

    /** Manual/on-demand generation: the sheet's occurrence time is "now". */
    @Transactional
    public LogSheet generateFromTemplate(LogSheetTemplate template, GenerationMode origin,
                                         Long actorUserId, long now) {
        return generateAt(template, origin, actorUserId, now, now);
    }

    /**
     * Generates a single log sheet for a given occurrence time.
     * <p>If the occurrence's completion window has already elapsed (a back-filled
     * missed run), the sheet is still pre-populated with scoped assets and marked
     * {@code EXPIRED} so the missed run stays on record.
     *
     * @param occurrenceAt the scheduled time this sheet represents (createdAt/dueAt anchor)
     * @param now          current server time
     */
    @Transactional
    public LogSheet generateAt(LogSheetTemplate template, GenerationMode origin,
                               Long actorUserId, long occurrenceAt, long now) {
        if (Boolean.FALSE.equals(template.getActive())) {
            throw new IllegalStateException("Template is inactive: " + template.getName());
        }
        Long dueAt = computeDueAt(template, occurrenceAt);
        boolean alreadyOverdue = dueAt != null && dueAt <= now;

        LogSheet sheet = new LogSheet();
        sheet.setTemplateId(template.getId());
        sheet.setTemplateName(template.getName());
        sheet.setScopeSummary(buildScopeSummary(template));
        sheet.setOperationalUnitId(template.getOperationalUnitId());
        sheet.setOrigin(origin);
        sheet.setCreatedAt(occurrenceAt);
        sheet.setUpdatedAt(now);
        sheet.setDueAt(dueAt);
        sheet.setStatus(alreadyOverdue ? LogSheetStatus.EXPIRED : LogSheetStatus.PENDING);
        // Frozen, not referenced. A template switched to QR next week describes next week's
        // rounds; this one keeps the rule it was raised under, including on a tablet that has
        // been offline since before the change. `orDefault` covers a template row written
        // before V11 by a path that bypassed the entity default.
        sheet.setScanMode(AssetScanMode.orDefault(template.getScanMode()));
        sheet.setRequireRoundAnswers(template.isRequireRoundAnswers());
        // Frozen the same way, id and name together (V19): a category renamed or retired next
        // month does not rewrite what this round was.
        categoryService.freezeOnto(sheet, template.getCategoryId());
        if (alreadyOverdue) {
            sheet.setExpiredAt(now);
        }
        // Resolve once: the same list feeds the field-definition snapshot and the entries.
        List<AssetEntry> assets = resolveScopedAssets(template);
        warnIfSheetIsLarge(template, assets.size());
        // The snapshot covers every class actually present among the resolved assets — for a
        // hand-picked set (which may span several classes, like a custom sheet) and for a
        // scoped one alike.
        //
        // IT MUST BE THE ASSETS' CLASSES, NOT THE TEMPLATE'S. A SCOPE template names a class,
        // but `prepopulateEntries` below stamps each entry with `asset.getClassId()`, and since
        // V5 that may be a SUB-class of the template's. Capturing the template's class alone
        // would leave every entry pointing at a classId the snapshot does not contain, and the
        // client filters the snapshot by exactly that — an empty form on the tablet, with no
        // error and no log line. (AGENTS.md #145.)
        Set<Long> classIds = assets.stream()
                .map(AssetEntry::getClassId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        List<FieldDefinitionSnapshot> snapshot = fieldDefinitionsService.captureSnapshot(classIds);
        if (!snapshot.isEmpty()) {
            sheet.setFieldDefinitionsSnapshot(snapshot);
        } else if (template.getAssetSelectionMode() != AssetSelectionMode.EXPLICIT
                && template.getClassId() != null) {
            // A scoped template that resolved to no assets still freezes its own class's
            // schema, so an empty round renders the form it was meant to carry rather than
            // nothing at all. Unreachable for EXPLICIT, which has no class of its own.
            sheet.setFieldDefinitionsSnapshot(fieldDefinitionsService.captureSnapshot(template.getClassId()));
        }

        // The per-asset bands, frozen beside the definitions and for the same reason. Null when
        // no asset on this sheet overrides anything, which is the overwhelming majority.
        boolean filtered = template.getAssetSelectionMode() != AssetSelectionMode.NONE && template.getParameterRules() != null;
        if (filtered) {
            sheet.setFieldDefinitionsSnapshot(List.of());
        } else {
            sheet.setFieldOverridesSnapshot(fieldDefinitionsService.captureOverrides(assets, snapshot));
        }
        sheet.setEntrySchema(TemplateParameterPlan.resolve(snapshot, assets, template.getParameterRules(), null)
                .freeze(filtered));

        // The round's OWN questions — asked once per sheet rather than once per asset — frozen
        // beside the per-asset schema and for exactly the same reason: editing the template's
        // questions next month must not re-describe a round that has already been walked.
        // Switched-off ones are left out, which is what switching one off means. Left null when
        // the template asks none, so "no round-level form" and "raised before the feature
        // existed" look the same in the column, which they are.
        List<FieldDefinitionSnapshot> sheetQuestions = sheetFieldService.captureForTemplate(template.getId());
        if (!sheetQuestions.isEmpty()) {
            sheet.setSheetFieldDefinitionsSnapshot(sheetQuestions);
        }
        if (instructionBlocks != null) {
            List<FieldDefinitionSnapshot> layoutFields = snapshot != null && !snapshot.isEmpty()
                    ? snapshot : sheet.getFieldDefinitionsSnapshot();
            com.hnp.backendofflinefirst.domain.RoundLayout layout = instructionBlocks.freezeForRound(
                    com.hnp.backendofflinefirst.entity.InstructionBlock.OWNER_TEMPLATE, template.getId(),
                    sheetQuestions, layoutFields, assets);
            if (layout != null) {
                sheet.setLayoutSnapshot(layout);
            }
        }

        logSheetRepository.save(sheet);

        prepopulateEntries(sheet.getId(), assets);

        ActionSource source = origin == GenerationMode.SCHEDULED ? ActionSource.SERVER : ActionSource.WEB;
        actionLogger.record(sheet.getId(), LogSheetActionType.GENERATE, source,
                actorUserId, null, null, occurrenceAt, null);
        if (alreadyOverdue) {
            actionLogger.record(sheet.getId(), LogSheetActionType.EXPIRE, ActionSource.SERVER,
                    null, null, null, now, null);
        }
        log.info("Generated log sheet {} from template {} (origin={}, occurrenceAt={}, dueAt={}, overdue={})",
                sheet.getId(), template.getId(), origin, occurrenceAt, dueAt, alreadyOverdue);
        businessEventLogger.logSheetGenerated(sheet.getId(), template.getId(), template.getName(),
                origin != null ? origin.name() : null);
        return sheet;
    }

    /**
     * Scheduler entry point. Advances the template cursor from {@code nextRunAt} through due
     * occurrence boundaries.
     * <p>
     * {@code maxBackfill} controls catch-up after an outage (per template):
     * <ul>
     *   <li>{@code <= 0}: skip the entire backlog without creating sheets; park {@code nextRunAt}
     *       on the first future boundary. If only a single live occurrence is due (no backlog
     *       behind it), that one sheet is still generated.</li>
     *   <li>{@code > 0}: create up to that many missed occurrences (oldest first); any remainder
     *       is skipped and the cursor jumps to the next future boundary.</li>
     * </ul>
     */
    @Transactional
    public void runScheduled(LogSheetTemplate template, long now, int maxBackfill) {
        // The cursor as the row had it when this template was picked up. Everything below moves
        // `boundary`; this stays untouched, because the write at the end has to be able to insist
        // that nobody else moved the cursor meanwhile. See advanceCursorIfUnchanged.
        Long cursorWhenRead = template.getNextRunAt();

        RecurrenceUnit unit = template.getRecurrenceUnit();
        int every = template.getRecurrenceEvery() != null ? template.getRecurrenceEvery() : 1;
        long boundary = cursorWhenRead != null ? cursorWhenRead : now;

        if (maxBackfill <= 0) {
            boundary = resumeFromNowWithoutBackfill(template, unit, every, boundary, now);
        } else {
            int count = 0;
            while (boundary <= now && count < maxBackfill) {
                generateScheduledOccurrence(template, boundary, now);
                boundary = unit.advance(boundary, every, ZONE);
                count++;
            }
            if (boundary <= now) {
                // Outage longer than the cap: skip the remaining backlog to the next future boundary.
                while (boundary <= now) {
                    boundary = unit.advance(boundary, every, ZONE);
                }
                log.warn("Template {} exceeded back-fill cap ({}); skipped remaining missed runs",
                        template.getId(), maxBackfill);
            }
        }

        advanceCursor(template, cursorWhenRead, boundary, now);
    }

    /**
     * Claims this tick's work by moving the cursor, and refuses to keep it if somebody else got
     * there first.
     *
     * <p>A row count of 0 means another writer advanced the cursor while this tick was generating
     * — another instance of the application, or an administrator editing the schedule. Throwing
     * rolls this transaction back, so the rounds generated a moment ago are undone and the only
     * trace left is a WARN. That is the whole mechanism; there is no lock anywhere.
     *
     * <p>The in-memory template is updated <em>after</em> the row, so a caller that reads it next
     * (the scheduler's log line, the unit tests' assertions) sees what the database holds. It is
     * detached in production and {@code clearAutomatically} detaches it in any case, so these two
     * setters cannot turn into a second write.
     */
    private void advanceCursor(LogSheetTemplate template, Long cursorWhenRead, long boundary, long now) {
        int advanced = templateRepository.advanceCursorIfUnchanged(
                template.getId(), cursorWhenRead, boundary, now);
        if (advanced != 1) {
            throw new TemplateCursorMovedException(template.getId(), cursorWhenRead);
        }
        template.setLastRunAt(now);
        template.setNextRunAt(boundary);
    }

    /**
     * {@code maxBackfill <= 0}: do not materialize historical missed runs.
     * <ul>
     *   <li>If several occurrences are already due, skip all of them and leave the cursor on the
     *       first future boundary (resume from now onward).</li>
     *   <li>If exactly one occurrence is due (the live tick), generate that sheet.</li>
     * </ul>
     */
    private long resumeFromNowWithoutBackfill(LogSheetTemplate template, RecurrenceUnit unit,
                                              int every, long boundary, long now) {
        boolean skippedBacklog = false;
        // While the *next* boundary is also already due, the current one is pure backlog.
        while (unit.advance(boundary, every, ZONE) <= now) {
            boundary = unit.advance(boundary, every, ZONE);
            skippedBacklog = true;
        }
        if (skippedBacklog) {
            // Also drop the last past-due boundary; park on the first future slot.
            if (boundary <= now) {
                boundary = unit.advance(boundary, every, ZONE);
            }
            log.info("Template {} resumed schedule without back-fill; nextRunAt={}",
                    template.getId(), boundary);
            return boundary;
        }
        if (boundary <= now) {
            // Single live due occurrence — generate it even when back-fill is disabled.
            generateScheduledOccurrence(template, boundary, now);
            return unit.advance(boundary, every, ZONE);
        }
        return boundary;
    }

    private void generateScheduledOccurrence(LogSheetTemplate template, long occurrence, long now) {
        // «توقف تولید» of an event (V79): the round is not raised and the skipped occurrence is recorded.
        // The cursor moves on as usual, so nothing is raised later for the time that was held back.
        if (excuseEvents.holdsBack(template.getId(), template.getOperationalUnitId(), occurrence, now)) {
            log.info("Occurrence {} of template {} is held back by an excuse event", occurrence, template.getId());
            return;
        }
        try {
            generateAt(template, GenerationMode.SCHEDULED, null, occurrence, now);
        } catch (TemplateParameterPlan.InvalidSelection invalid) {
            // Selection is checked before the sheet or its entries are persisted.
            log.error("Skipped occurrence {} of template {}: {}", occurrence, template.getId(), invalid.getMessage());
        }
    }

    private Long computeDueAt(LogSheetTemplate template, long from) {
        Integer window = template.getCompletionWindowMinutes();
        if (window == null || window <= 0) return null;
        return from + window * 60_000L;
    }

    /**
     * Reports a sheet that is large, and reports louder when it is over the configured maximum.
     *
     * <p><b>It reports and generates. It never refuses.</b> The maximum is enforced where a
     * person can act on it — saving a template, creating a custom sheet — and this is not that
     * place. A {@code SCOPE} template re-resolves its hierarchy on every run, so a template that
     * was well within the limit when it was saved crosses it the day the plant grows, with
     * nobody having edited anything. Refusing here would mean the round silently does not
     * happen; the shift finds no work and there is nothing to look at but an absence.
     *
     * <p>So the warning is the product. It names the template, so whoever reads the log knows
     * which scope to narrow.
     */
    private void warnIfSheetIsLarge(LogSheetTemplate template, int assetCount) {
        if (sizeLimits.exceedsMax(assetCount)) {
            log.warn("Template {} generated a sheet of {} assets, over the configured maximum of {} "
                            + "— generated anyway, because skipping a scheduled round is worse than a "
                            + "large one. Narrow the template's scope, or raise "
                            + "app.log-sheets.max-assets-per-sheet.",
                    template.getId(), assetCount, sizeLimits.max());
        } else if (sizeLimits.deservesWarning(assetCount)) {
            log.warn("Template {} generated a sheet of {} assets (warning threshold {}).",
                    template.getId(), assetCount, sizeLimits.warnAt());
        }
    }

    /** Creates one empty entry per already-resolved asset of the generated sheet. */
    private void prepopulateEntries(Long logSheetId, List<AssetEntry> assets) {
        if (assets.isEmpty()) return;

        Set<Long> subFunctionIds = assets.stream()
                .map(AssetEntry::getSubFunctionId)
                .filter(id -> id != null)
                .collect(Collectors.toSet());
        Map<Long, SubFunction> subFunctionsById = subFunctionIds.isEmpty()
                ? Map.of()
                : subFunctionRepository.findAllById(subFunctionIds).stream()
                        .collect(Collectors.toMap(SubFunction::getId, sf -> sf));

        List<LogSheetEntry> entries = new ArrayList<>(assets.size());
        for (AssetEntry asset : assets) {
            SubFunction sf = asset.getSubFunctionId() != null
                    ? subFunctionsById.get(asset.getSubFunctionId()) : null;
            LogSheetEntry entry = new LogSheetEntry();
            entry.setLogSheetId(logSheetId);
            entry.setAssetId(asset.getId());
            entry.setAssetName(asset.getAssetName());
            entry.setClassId(asset.getClassId());
            entry.setNfcTagId(AssetNfcSupport.effectiveNfcTag(asset, sf));
            // Copied verbatim: the chip serial belongs to the asset, never to the sub-function.
            entry.setNfcSerial(asset.getNfcSerial());
            if (sf != null) {
                entry.setSubFunctionCode(sf.getCode());
                entry.setSubFunctionTag(sf.getTag());
            }
            entry.setFormData(new HashMap<>());
            entries.add(entry);
        }
        logSheetEntryRepository.saveAll(entries);
    }

    /**
     * The assets a sheet generated right now would contain.
     * <p>SCOPE re-resolves the hierarchy every time, so assets added to the scope later
     * appear automatically. EXPLICIT returns the frozen hand-picked list instead — never
     * growing on its own — with only inactive assets filtered out.
     */
    public TemplateParameterPlan parameterPreview(LogSheetTemplate template,
            TemplateParameterRules rules, boolean editing) {
        List<AssetEntry> assets = resolveScopedAssets(template);
        var classIds = assets.stream().map(AssetEntry::getClassId).collect(Collectors.toSet());
        var previous = template.getParameterRules() == null ? TemplateParameterRules.all() : template.getParameterRules();
        return TemplateParameterPlan.resolve(fieldDefinitionsService.captureSnapshot(classIds), assets, rules,
                editing ? previous : null);
    }

    private List<AssetEntry> resolveScopedAssets(LogSheetTemplate template) {
        // NONE means it by intent, not by accident: the round carries only its own questions.
        if (template.getAssetSelectionMode() == AssetSelectionMode.NONE) {
            return List.of();
        }
        if (template.getAssetSelectionMode() == AssetSelectionMode.EXPLICIT) {
            return resolveExplicitAssets(template);
        }
        if (template.getScopeType() == null || template.getScopeId() == null || template.getClassId() == null) {
            return List.of();
        }
        return hierarchyService.findAssetsInScope(
                template.getScopeType(), template.getScopeId(), template.getClassId());
    }

    private List<AssetEntry> resolveExplicitAssets(LogSheetTemplate template) {
        if (template.getId() == null) {
            return List.of();
        }
        List<Long> assetIds = templateAssetRepository.findAssetIdsByTemplateId(template.getId());
        if (assetIds.isEmpty()) {
            return List.of();
        }
        // Inactive assets are skipped but their row is kept, so reactivating an asset
        // brings it back on the next run without re-editing the template.
        Map<Long, AssetEntry> activeById = assetEntryRepository.findActiveByIdIn(assetIds).stream()
                .collect(Collectors.toMap(AssetEntry::getId, a -> a));
        return assetIds.stream()
                .map(activeById::get)
                .filter(Objects::nonNull)
                .toList();
    }

    /** Lists assets that would be included when generating a sheet from this template (preview only). */
    public List<ScopedAssetPreviewRow> listAssetsInScope(LogSheetTemplate template) {
        List<AssetEntry> assets = resolveScopedAssets(template);
        if (assets.isEmpty()) return List.of();

        Set<Long> subFunctionIds = assets.stream()
                .map(AssetEntry::getSubFunctionId)
                .filter(id -> id != null)
                .collect(Collectors.toSet());
        Map<Long, SubFunction> subFunctionsById = subFunctionIds.isEmpty()
                ? Map.of()
                : subFunctionRepository.findAllById(subFunctionIds).stream()
                        .collect(Collectors.toMap(SubFunction::getId, sf -> sf));

        return assets.stream()
                .map(a -> {
                    SubFunction sf = a.getSubFunctionId() != null
                            ? subFunctionsById.get(a.getSubFunctionId()) : null;
                    return new ScopedAssetPreviewRow(
                            a.getId(),
                            a.getAssetCode(),
                            a.getAssetName(),
                            AssetNfcSupport.effectiveNfcTag(a, sf),
                            sf != null ? sf.getCode() : null,
                            sf != null ? sf.getTag() : null
                    );
                })
                .toList();
    }

    private String buildScopeSummary(LogSheetTemplate template) {
        // Neither an EXPLICIT nor a NONE template has a meaningful hierarchy scope — one's
        // assets are a hand-picked set and the other has none — so a scope string would
        // misrepresent the sheet.
        if (template.getAssetSelectionMode() == AssetSelectionMode.EXPLICIT
                || template.getAssetSelectionMode() == AssetSelectionMode.NONE) return null;
        if (template.getScopeType() == null || template.getScopeId() == null) return null;
        return template.getScopeType() + ":" + template.getScopeId();
    }

    /** Human-readable scope for display (hierarchy + asset class). */
    public String buildScopeDisplaySummary(LogSheetTemplate template) {
        return referenceLabelService.templateAssetSourceLabel(template.getAssetSelectionMode(),
                template.getScopeType(), template.getScopeId(), template.getClassId());
    }
}
