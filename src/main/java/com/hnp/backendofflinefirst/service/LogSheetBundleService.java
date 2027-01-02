package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AssetSelectionMode;
import com.hnp.backendofflinefirst.dto.AttachmentDto;
import com.hnp.backendofflinefirst.dto.LogSheetBundleDto;
import com.hnp.backendofflinefirst.dto.LogSheetContextDto;
import com.hnp.backendofflinefirst.dto.LogSheetEntryDto;
import com.hnp.backendofflinefirst.dto.NfcFaultReportDto;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetReadingDecision;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.entity.LogSheetTemplate;
import com.hnp.backendofflinefirst.entity.MainFunction;
import com.hnp.backendofflinefirst.entity.PlantSystem;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.mapper.LogSheetEntryMapper;
import com.hnp.backendofflinefirst.mapper.NfcFaultReportMapper;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LocationRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateRepository;
import com.hnp.backendofflinefirst.repository.MainFunctionRepository;
import com.hnp.backendofflinefirst.repository.NfcFaultReportRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.repository.PlantSystemRepository;
import com.hnp.backendofflinefirst.repository.SubFunctionRepository;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import com.hnp.backendofflinefirst.excuse.dto.ExcuseDtos;
import com.hnp.backendofflinefirst.excuse.service.RoundExcuses;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Builds self-contained mobile payloads for individual log sheets, including
 * entries and the minimal hierarchy / field-definition slice needed offline.
 */
@Service
@RequiredArgsConstructor
public class LogSheetBundleService {

    private final LogSheetAccessService logSheetAccessService;
    private final LookupGrantService lookupGrantService;
    private final com.hnp.backendofflinefirst.repository.LookupListRepository lookupListRepository;
    private final LogSheetEntryRepository logSheetEntryRepository;
    private final LogSheetTemplateRepository templateRepository;
    private final AssetHierarchyService hierarchyService;
    private final SubFunctionRepository subFunctionRepository;
    private final MainFunctionRepository mainFunctionRepository;
    private final PlantSystemRepository plantSystemRepository;
    private final LocationRepository locationRepository;
    private final AssetEntryRepository assetEntryRepository;
    private final AssetClassRepository assetClassRepository;
    private final LogSheetFieldDefinitionsService fieldDefinitionsService;
    /** The round's own questions — resolved, never read straight off the column. */
    private final LogSheetFieldService sheetFieldService;
    private final ReferenceLabelService referenceLabelService;
    private final RoundExcuses roundExcuses;
    private final NfcFaultReportRepository nfcFaultReportRepository;
    private final AttachmentService attachmentService;
    private final UserRepository userRepository;
    private final SignatureVerificationService signatureVerificationService;
    private final ParameterSampleHistory parameterSampleHistory;
    private final AssetCardService assetCardService;
    private final ReferenceDocumentService referenceDocumentService;
    private final TabletVisibility tabletVisibility;
    private final RejectedReadings rejectedReadings;
    /** Null in a unit test that builds this service without the instruction store. */
    private final InstructionBlockService instructionBlocks;

    @Transactional(readOnly = true)
    public LogSheetBundleDto buildFullBundle(Long logSheetId) {
        LogSheet sheet = logSheetAccessService.requireVisibleLogSheet(logSheetId);
        return buildFullBundle(sheet);
    }

    @Transactional(readOnly = true)
    public LogSheetBundleDto buildFullBundle(LogSheet sheet, String clientFeatures) {
        LogSheetBundleDto bundle = buildFullBundle(sheet);
        requireCapableTablet(clientFeatures, bundle.getLayout() != null, sheet);
        return bundle;
    }

    /**
     * Refuses to start a round the tablet would show without its safety text, or with a
     * dependent field asked of everybody. Called before claim
     * so a refusal does not take the round out of the pool.
     */
    public void requireLayoutClient(LogSheet sheet, String clientFeatures) {
        if (instructionBlocks == null || sheet == null) {
            return;
        }
        requireCapableTablet(clientFeatures,
                instructionBlocks.present(sheet, sheetFieldService.resolveForSheet(sheet)) != null, sheet);
    }

    private void requireCapableTablet(String clientFeatures, boolean hasInstruction, LogSheet sheet) {
        if (!canShow(clientFeatures, hasInstruction, sheet)) {
            throw new com.hnp.backendofflinefirst.domain.ClientUpgradeRequiredException(
                    "This round needs a newer app.");
        }
    }

    private boolean canShow(String clientFeatures, boolean hasInstruction, LogSheet sheet) {
        // Asked last: only an app that does not know dependent fields pays for looking.
        boolean hasDependentField = !com.hnp.backendofflinefirst.domain.ClientFeatures.supportsConditional(clientFeatures)
                && (com.hnp.backendofflinefirst.domain.FieldDependencies.any(sheetFieldService.resolveForSheet(sheet))
                || fieldDefinitionsService.hasDependentField(sheet));
        return com.hnp.backendofflinefirst.domain.ClientFeatures.canShow(clientFeatures, hasInstruction, hasDependentField);
    }

    /**
     * An assigned round as the inbox sends it: whole, or — to an app that would show it without its safety
     * text or ask a dependent field of everybody — only that it is assigned and needs a newer app (issue
     * R-81). Left out, it would read as taken away from the operator, and work held for it as orphaned.
     */
    @Transactional(readOnly = true)
    public LogSheetBundleDto buildForInbox(LogSheet sheet, String clientFeatures, boolean readsItsSchema) {
        boolean everyFeature = com.hnp.backendofflinefirst.domain.ClientFeatures.supportsLayout(clientFeatures)
                && com.hnp.backendofflinefirst.domain.ClientFeatures.supportsConditional(clientFeatures);
        if (readsItsSchema && (everyFeature || canShow(clientFeatures, instructionBlocks != null
                && instructionBlocks.present(sheet, sheetFieldService.resolveForSheet(sheet)) != null, sheet))) {
            return buildFullBundle(sheet);
        }
        return LogSheetBundleDto.builder().upgradeRequired(true).sheet(headerOnly(sheet)).entries(List.of()).build();
    }

    /**
     * What the list of rounds shows, and a parameter schema of a version no app reads: an app built before
     * {@code upgradeRequired} refuses such a bundle and leaves what it holds of the round alone.
     */
    private static LogSheet headerOnly(LogSheet sheet) {
        LogSheet header = new LogSheet();
        header.setId(sheet.getId());
        header.setRoundKey(sheet.getRoundKey());
        header.setTemplateId(sheet.getTemplateId());
        header.setTemplateName(sheet.getTemplateName());
        header.setScopeSummary(sheet.getScopeSummary());
        header.setOperationalUnitId(sheet.getOperationalUnitId());
        header.setStatus(sheet.getStatus());
        header.setAssignmentType(sheet.getAssignmentType());
        header.setAssigneeUserId(sheet.getAssigneeUserId());
        header.setOperatorName(sheet.getOperatorName());
        header.setDueAt(sheet.getDueAt());
        header.setScanMode(sheet.getScanMode());
        header.setCreatedAt(sheet.getCreatedAt());
        header.setUpdatedAt(sheet.getUpdatedAt());
        header.setEntrySchema(new com.hnp.backendofflinefirst.domain.IssuedEntrySchema(0, false, List.of(), Map.of()));
        return header;
    }

    /** One read-only transaction, so a round is read on one connection instead of one per part. */
    @Transactional(readOnly = true)
    public LogSheetBundleDto buildFullBundle(LogSheet sheet) {
        List<LogSheetEntry> rawEntries = logSheetEntryRepository.findByLogSheetId(sheet.getId());
        Map<Long, LogSheetReadingDecision> rejected = rejectedReadings.of(sheet.getId(), rawEntries);
        Map<Long, String> fillerNames = resolveUserNames(java.util.stream.Stream.concat(
                rawEntries.stream().map(LogSheetEntry::getFilledByUserId),
                rejected.values().stream().map(LogSheetReadingDecision::getDecidedByUserId)));
        boolean showsHistory = tabletVisibility.showsAssetHistory();
        Map<Long, Map<String, String>> previousByAsset = showsHistory
                ? previousReadings(rawEntries, sheet.getId()) : java.util.Collections.emptyMap();
        Set<Long> assetIds = rawEntries.stream().map(LogSheetEntry::getAssetId).filter(Objects::nonNull).collect(Collectors.toSet());
        List<AssetEntry> assets = assetIds.isEmpty() ? List.of()
                : sortedById(assetEntryRepository.findAllById(assetIds), AssetEntry::getId);
        Map<Long, com.hnp.backendofflinefirst.dto.AssetCardDto> cards = assetCardService == null
                ? Map.of() : assetCardService.cardsOf(assets, sheet.getId(), showsHistory);
        List<LogSheetEntryDto> entries = rawEntries.stream()
                .map(entry -> {
                    LogSheetEntryDto dto = LogSheetEntryMapper.toDto(entry);
                    dto.setFilledByName(entry.getFilledByUserId() == null
                            ? null : fillerNames.get(entry.getFilledByUserId()));
                    Map<String, String> previous = previousByAsset.get(entry.getAssetId());
                    if (previous != null && !previous.isEmpty()) {
                        dto.setPreviousReadings(previous);
                    }
                    LogSheetReadingDecision rejection = rejected.get(entry.getId());
                    if (rejection != null) {
                        dto.setRejection(new LogSheetEntryDto.Rejection(rejection.getDecidedAt(),
                                fillerNames.get(rejection.getDecidedByUserId()), rejection.getReason()));
                    }
                    dto.setAssetCard(entry.getAssetId() == null ? null : cards.get(entry.getAssetId()));
                    return dto;
                })
                .toList();
        List<FieldDefinition> questions = sheetFieldService.resolveForSheet(sheet);
        LogSheetContextDto context = buildContext(sheet, rawEntries, assets, questions);
        List<NfcFaultReportDto> nfcFaultReports = nfcFaultReportRepository
                .findByLogSheetIdOrderByCreatedAtDesc(sheet.getId()).stream()
                .map(NfcFaultReportMapper::toDto)
                .toList();
        // The live round's files only: a void's evidence (V15), or a photo only kept (refused) work
        // names, is the departed operator's, and the tablet now holding this round must not see it
        // as part of its own.
        List<AttachmentDto> attachments = attachmentService.liveRoundFiles(
                        sheet, attachmentService.findForLogSheet(sheet.getId()), rawEntries).stream()
                .map(AttachmentDto::from)
                .toList();

        com.hnp.backendofflinefirst.domain.RoundLayout layout = instructionBlocks == null
                ? null
                : instructionBlocks.present(sheet, questions);
        return LogSheetBundleDto.builder()
                .sheet(sheet)
                .entries(entries)
                .context(context)
                .nfcFaultReports(nfcFaultReports)
                .attachments(attachments)
                .signatureStates(signatureVerificationService.statesFor(sheet, rawEntries))
                // Empty, never absent: a tablet keeps the list it has when the bundle carries none.
                .referenceDocuments(tabletVisibility.showsDocuments()
                        ? referenceDocumentService.forRound(sheet, rawEntries) : List.of())
                .layout(layout)
                .excuse(currentExcuse(sheet))
                .build();
    }

    /** The round's own columns say whether there is one, so a round without an excuse costs no query. */
    private ExcuseDtos.Current currentExcuse(LogSheet sheet) {
        return sheet.getExcuseState() == null ? null
                : roundExcuses.current(sheet.getId()).map(excuse -> new ExcuseDtos.Current(
                        excuse.getKind().name(), excuse.getState().name(), excuse.getReason().name(),
                        excuse.getReason().label(), excuse.getComment(), excuse.getRequestedAt(),
                        excuse.getDecisionComment(), excuse.getDecidedAt())).orElse(null);
    }

    /**
     * Display names for whoever filled these entries or rejected a reading, in one query.
     *
     * <p>One lookup for the whole sheet rather than one per entry: a round carries up to a few
     * dozen assets and the bundle is fetched on every sync, so a per-row lookup would be a few
     * dozen queries per sheet per tablet.
     *
     * <p>Falls back to the username when the account has no full name, and omits an account
     * that no longer exists — the device then shows the row as filled by nobody, which is the
     * truth once the user is gone.
     */
    private Map<Long, String> resolveUserNames(java.util.stream.Stream<Long> userIds) {
        Set<Long> ids = userIds.filter(Objects::nonNull).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> names = new HashMap<>();
        for (User user : userRepository.findAllById(ids)) {
            String label = user.getFullName() != null && !user.getFullName().isBlank()
                    ? user.getFullName()
                    : user.getUsername();
            names.put(user.getId(), label);
        }
        return names;
    }

    /**
     * One lookup for every asset on the round. The current sheet is excluded so a finished
     * round does not describe its own answer as the previous one. Empty when the history
     * service is absent (a unit test that does not exercise this) or no asset has an id.
     */
    private Map<Long, Map<String, String>> previousReadings(List<LogSheetEntry> entries, Long sheetId) {
        if (parameterSampleHistory == null) {
            return Map.of();
        }
        List<Long> assetIds = entries.stream()
                .map(LogSheetEntry::getAssetId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, Map<String, String>> found = parameterSampleHistory.displayByAsset(
                assetIds, Long.MAX_VALUE, sheetId);
        return found == null ? Map.of() : found;
    }

    public LogSheetBundleDto buildMetadataOnly(LogSheet sheet) {
        return LogSheetBundleDto.builder()
                .sheet(sheet)
                .entries(List.of())
                .context(null)
                .build();
    }

    private LogSheetContextDto buildContext(LogSheet sheet, List<LogSheetEntry> rawEntries,
                                            List<AssetEntry> assetEntries, List<FieldDefinition> questions) {
        LogSheetTemplate template = sheet.getTemplateId() != null
                ? templateRepository.findById(sheet.getTemplateId()).orElse(null)
                : null;

        // Prefer SFs of assets actually on the sheet (matches generation/class filter).
        // Fall back to full template scope only for empty sheets so hierarchy labels still work.
        Set<Long> subFunctionIds = resolveSubFunctionIds(template, assetEntries);
        List<SubFunction> subFunctions = subFunctionIds.isEmpty()
                ? List.of()
                : sortedById(subFunctionRepository.findAllById(subFunctionIds), SubFunction::getId);

        Set<Long> mainFunctionIds = new HashSet<>();
        Set<Long> systemIds = new HashSet<>();
        Set<Long> locationIds = new HashSet<>();
        collectHierarchyIds(subFunctions, mainFunctionIds, systemIds, locationIds);
        if (template != null) {
            addScopeAnchorIds(template, mainFunctionIds, systemIds, locationIds);
        }
        // Reused below rather than re-read: the walk has already loaded every one of these.
        Map<Long, Location> locationsById = expandLocationAncestors(locationIds);

        List<MainFunction> mainFunctions = mainFunctionIds.isEmpty()
                ? List.of()
                : sortedById(mainFunctionRepository.findAllById(mainFunctionIds), MainFunction::getId);
        List<PlantSystem> plantSystems = systemIds.isEmpty()
                ? List.of()
                : sortedById(plantSystemRepository.findAllById(systemIds), PlantSystem::getId);
        // Every id in `locationIds` was loaded by the ancestor walk, so this is a lookup rather
        // than a query. An id missing from the map would mean a dangling parent reference; it is
        // skipped rather than re-fetched, because a second query here would put back the N+1 the
        // walk exists to avoid and would return nothing anyway.
        List<Location> locations = locationIds.isEmpty()
                ? List.of()
                : sortedById(locationIds.stream()
                        .map(locationsById::get)
                        .filter(Objects::nonNull)
                        .toList(), Location::getId);

        Set<Long> classIds = rawEntries.stream()
                .map(LogSheetEntry::getClassId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (template != null && template.getClassId() != null) {
            classIds.add(template.getClassId());
        }

        List<AssetClass> assetClasses = classIds.isEmpty()
                ? List.of()
                : sortedById(assetClassRepository.findAllById(classIds), AssetClass::getId);
        List<FieldDefinition> fieldDefinitions = classIds.isEmpty() || (sheet.getEntrySchema() != null && sheet.getEntrySchema().filtered())
                ? List.of()
                : fieldDefinitionsService.resolveForBundle(sheet, classIds);

        String scopeDisplayLabel = template != null
                ? referenceLabelService.templateAssetSourceLabel(template.getAssetSelectionMode(),
                        template.getScopeType(), template.getScopeId(), template.getClassId())
                : sheet.getScopeSummary();

        return LogSheetContextDto.builder()
                .locations(locations)
                .plantSystems(plantSystems)
                .mainFunctions(mainFunctions)
                .subFunctions(subFunctions)
                .assetEntries(assetEntries)
                .assetClasses(assetClasses)
                .fieldDefinitions(fieldDefinitions)
                .scopeDisplayLabel(scopeDisplayLabel)
                // A custom sheet's questions are live until the first answer freezes them; the
                // column is null until then, so the tablet must be sent the resolved list.
                .sheetFieldDefinitions(questions)
                // Which reference lists the device must hold for this round (roadmap §31). Read
                // from the round's frozen definitions, with the revision each list is at now.
                .requiredLookups(lookupGrantService.requiredLists(sheet, questions).stream()
                        .map(list -> new LogSheetContextDto.RequiredLookup(
                                list.getCode(), list.getName(), listRepositoryRevision(list)))
                        .toList())
                .build();
    }

    /** A fresh read: the entity's revision is mapped read-only and may be stale in this transaction. */
    private long listRepositoryRevision(com.hnp.backendofflinefirst.entity.LookupList list) {
        return lookupListRepository.currentRevision(list.getId());
    }

    private Set<Long> resolveSubFunctionIds(LogSheetTemplate template, List<AssetEntry> assetEntries) {
        Set<Long> fromAssets = assetEntries.stream()
                .map(AssetEntry::getSubFunctionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(HashSet::new));
        if (!fromAssets.isEmpty()) {
            return fromAssets;
        }
        // The fallback below is a kindness for a round that is empty BY ACCIDENT — so hierarchy
        // labels still render while somebody works out why nothing resolved. A NONE template is
        // empty by intent, and the fallback would then ship the whole scope's sub-functions,
        // their main functions, systems and every location ancestor to a round that shows none
        // of them — on every bundle fetch, from every tablet, on every sync.
        if (template != null && template.getAssetSelectionMode() == AssetSelectionMode.NONE) {
            return Set.of();
        }
        if (template == null
                || template.getScopeType() == null
                || template.getScopeId() == null) {
            return Set.of();
        }
        return hierarchyService.subFunctionIdsInScope(template.getScopeType(), template.getScopeId());
    }

    private void collectHierarchyIds(
            List<SubFunction> subFunctions,
            Set<Long> mainFunctionIds,
            Set<Long> systemIds,
            Set<Long> locationIds) {
        for (SubFunction subFunction : subFunctions) {
            if (subFunction.getMainFunctionId() != null) {
                mainFunctionIds.add(subFunction.getMainFunctionId());
            }
            if (subFunction.getSystemId() != null) {
                systemIds.add(subFunction.getSystemId());
            }
            if (subFunction.getLocationId() != null) {
                locationIds.add(subFunction.getLocationId());
            }
        }
    }

    private void addScopeAnchorIds(
            LogSheetTemplate template,
            Set<Long> mainFunctionIds,
            Set<Long> systemIds,
            Set<Long> locationIds) {
        String scopeType = template.getScopeType();
        Long scopeId = template.getScopeId();
        if (scopeType == null || scopeId == null) {
            return;
        }
        switch (scopeType) {
            case AssetHierarchyService.SCOPE_LOCATION -> locationIds.add(scopeId);
            case AssetHierarchyService.SCOPE_SYSTEM -> {
                systemIds.addAll(hierarchyService.descendantSystemIds(scopeId));
                plantSystemRepository.findById(scopeId)
                        .map(PlantSystem::getLocationId)
                        .ifPresent(locationIds::add);
            }
            case AssetHierarchyService.SCOPE_MAIN_FUNCTION -> {
                mainFunctionIds.addAll(hierarchyService.descendantMainFunctionIds(scopeId));
                mainFunctionRepository.findById(scopeId).ifPresent(mainFunction -> {
                    if (mainFunction.getSystemId() != null) {
                        systemIds.add(mainFunction.getSystemId());
                    }
                    if (mainFunction.getLocationId() != null) {
                        locationIds.add(mainFunction.getLocationId());
                    }
                });
            }
            case AssetHierarchyService.SCOPE_SUB_FUNCTION ->
                    subFunctionRepository.findById(scopeId).ifPresent(sf -> {
                        if (sf.getMainFunctionId() != null) {
                            mainFunctionIds.add(sf.getMainFunctionId());
                        }
                        if (sf.getSystemId() != null) {
                            systemIds.add(sf.getSystemId());
                        }
                        if (sf.getLocationId() != null) {
                            locationIds.add(sf.getLocationId());
                        }
                    });
            default -> { /* ignore unknown scope types */ }
        }
    }

    /**
     * Walks a location set up to its roots, and returns every row it loaded on the way.
     *
     * <h2>One query per depth level, not one per location</h2>
     *
     * <p>This used to call {@code findById} for each id in turn and then throw the rows away, so
     * the caller re-read the identical set with {@code findAllById} immediately afterwards. The
     * query count grew with the number of distinct locations multiplied by the depth of the
     * tree — on a sheet whose assets are spread across a plant, and on every bundle fetch, from
     * every tablet syncing at shift change.
     *
     * <p>Now each level is one {@code findAllById} and the rows are handed back, which removes
     * the caller's second read as well. Depth is what remains, and a location tree is a handful
     * of levels deep.
     *
     * <p>{@code locationIds.add(parentId)} is still what terminates the walk: a parent already in
     * the set is not queued again, so a cycle — which the hierarchy forbids but a bad import
     * could still produce — cannot spin here.
     *
     * @param locationIds mutated in place to include every ancestor
     * @return every location row loaded, keyed by id, so the caller need not re-read them
     */
    private Map<Long, Location> expandLocationAncestors(Set<Long> locationIds) {
        Map<Long, Location> loaded = new HashMap<>();
        Set<Long> pending = new HashSet<>(locationIds);
        while (!pending.isEmpty()) {
            Set<Long> nextLevel = new HashSet<>();
            for (Location location : locationRepository.findAllById(pending)) {
                loaded.put(location.getId(), location);
                Long parentId = location.getParentId();
                if (parentId != null && locationIds.add(parentId)) {
                    nextLevel.add(parentId);
                }
            }
            pending = nextLevel;
        }
        return loaded;
    }

    private <T> List<T> sortedById(Iterable<T> items, Function<T, Long> idExtractor) {
        return java.util.stream.StreamSupport.stream(items.spliterator(), false)
                .sorted(java.util.Comparator.comparing(
                        item -> idExtractor.apply(item) != null ? idExtractor.apply(item) : 0L))
                .toList();
    }
}
