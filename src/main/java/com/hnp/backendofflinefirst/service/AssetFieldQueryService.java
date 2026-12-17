package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AssetFieldResolver;
import com.hnp.backendofflinefirst.domain.AssetValues;
import com.hnp.backendofflinefirst.domain.FieldCaptureSupport;
import com.hnp.backendofflinefirst.domain.FieldSource;
import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LikePatterns;
import com.hnp.backendofflinefirst.repository.PlantWideAssetSearchQuery;
import com.hnp.backendofflinefirst.repository.ScopeTemplateAssetQuery;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Which equipment an asset field may name. Hierarchy coverage is the caller's location
 * tree. Template coverage is the active assets of every template in the caller's units,
 * both the frozen explicit list and a scope walk, in asset-id order. The two are not the
 * same set. A scope is not loaded whole to answer either question.
 *
 * <p>{@code unitIds == null} means the caller is not unit-scoped. An empty set means no
 * units, and both arms return nothing.
 *
 * <p>A field marked {@code onlineAssetSearchScope = ALL_ACTIVE} (V56) replaces both arms with
 * every active asset in the plant for a search term of two or more characters, for a scan
 * resolved by the server and for the stamp on every write. The directory and an empty-term
 * listing keep the field's coverage: the plant is never paged to a tablet.
 */
@Service
@RequiredArgsConstructor
public class AssetFieldQueryService {

    public static final int SEARCH_LIMIT = 20;
    /** A directory page when the caller names no size, and the most a search may ask for. */
    public static final int DIRECTORY_LIMIT = 100;
    /**
     * The most a directory page may ask for (2026-12-13). The tablet asks for 500: a unit of
     * 7,316 assets took 74 sequential requests at 100, and every request pays the scope CTE,
     * authentication and a round trip; the SQL of a 500-row page costs about the same as a
     * 100-row one (docs/performance.md). A search stays at {@link #DIRECTORY_LIMIT}.
     */
    public static final int DIRECTORY_MAX = 500;

    private final AssetEntryRepository assetEntryRepository;
    private final ScopeTemplateAssetQuery scopeTemplateAssets;
    private final FieldDefinitionRepository fieldDefinitionRepository;
    private final LogSheetFieldDefinitionsService fieldDefinitionsService;
    private final PlantWideAssetSearchQuery plantWideSearch;

    public String directoryRevision() { return assetEntryRepository.directoryRevision(); }

    public record AssetHit(long assetId, String code, String label, String tag,
                           Long classId, Long positionId) {}

    /**
     * What the tablet needs to fill one parameter without the site server.
     * {@code validation} keeps only the parts a reading uses: options and which of them
     * are a warning or a danger, and the warning and danger bands. The flat bounds stay
     * so a directory downloaded before {@code validation} was added still shows a range.
     */
    public record ParameterBrief(String key, String label, String dataType, String unit,
                                 Double warningMin, Double warningMax,
                                 Double dangerMin, Double dangerMax,
                                 Map<String, Object> validation) {}

    /**
     * One parameter an asset-parameter line may name. {@code validation} is this asset's
     * effective band: the class definition with the asset's own override laid on top.
     */
    public record ClassParameter(String key, String label, String dataType, String unit,
                                 Map<String, Object> validation, Long definitionId) {

        /** A catalogue row whose definition id is not needed. Alarm samples need the id. */
        public ClassParameter(String key, String label, String dataType, String unit,
                              Map<String, Object> validation) {
            this(key, label, dataType, unit, validation, null);
        }
    }

    /** The header field a line group names, reduced to what coverage and type need. */
    public record HeaderField(String dataType, Map<String, Object> validation) {}

    /**
     * {@code definitions} is one brief list per class id. {@code assetDefinitions} is present
     * only for an asset whose own bands or field list differ from that class, keyed by asset
     * id, so a class id and an asset id can never overwrite each other.
     */
    public record DirectoryPage(List<AssetHit> assets, Map<Long, List<ParameterBrief>> definitions,
                                long nextAfterId, boolean hasMore,
                                Map<Long, List<ParameterBrief>> assetDefinitions) {
        public DirectoryPage(List<AssetHit> assets, Map<Long, List<ParameterBrief>> definitions,
                             long nextAfterId, boolean hasMore) {
            this(assets, definitions, nextAfterId, hasMore, Map.of());
        }
    }

    /** Class briefs plus the assets on this page whose effective parameters differ. */
    record DefinitionIndex(Map<Long, List<ParameterBrief>> classDefinitions,
                           Map<Long, List<ParameterBrief>> assetDefinitions) {
    }

    @Transactional(readOnly = true)
    public List<AssetHit> search(String dataType, Map<String, Object> validation,
                                 Set<Long> unitIds, String q, int limit) {
        if (!AssetValues.isAssetField(dataType)) {
            return List.of();
        }
        int size = clamp(limit, SEARCH_LIMIT);
        String term = q == null ? "" : q.trim();
        if (FieldCaptureSupport.searchesAllActiveOnline(dataType, validation)
                && PlantWideAssetSearchQuery.isPlantWideTerm(term)) {
            return plantWideSearch.search(term, size).stream()
                    .map(row -> new AssetHit(row.assetId(), row.code(), row.name(), row.tag(),
                            row.classId(), row.positionId()))
                    .toList();
        }
        Map<Long, AssetEntry> hits = new LinkedHashMap<>();
        if (FieldCaptureSupport.includesHierarchy(validation)) {
            addAll(hits, hierarchySearch(unitIds, term, size));
        }
        if (FieldCaptureSupport.includesTemplates(validation)) {
            addAll(hits, templateSearch(unitIds, term, size));
        }
        return toHits(hits.values(), size);
    }

    @Transactional(readOnly = true)
    public DirectoryPage directory(String dataType, Map<String, Object> validation,
                                   Set<Long> unitIds, long afterId, int limit) {
        if (!FieldCaptureSupport.offlineAsset(dataType, validation)) {
            return new DirectoryPage(List.of(), Map.of(), afterId, false, Map.of());
        }
        int size = clamp(limit, DIRECTORY_LIMIT, DIRECTORY_MAX);
        List<List<AssetEntry>> arms = new ArrayList<>();
        if (FieldCaptureSupport.includesHierarchy(validation)) {
            arms.add(hierarchyPage(unitIds, afterId, size));
        }
        if (FieldCaptureSupport.includesTemplates(validation) && hasUnits(unitIds)) {
            boolean unrestricted = unitIds == null;
            Collection<Long> units = unitArgs(unitIds);
            arms.add(assetEntryRepository.pageActiveOnExplicitTemplatesAfter(
                    unrestricted, units, afterId, PageRequest.of(0, size)));
            arms.add(assetsInOrder(scopeTemplateAssets.pageIds(unrestricted, units, afterId, size)));
        }
        DirectorySlice slice = firstPage(arms, size);
        List<AssetHit> assets = toHits(slice.assets(), size);
        long next = assets.isEmpty() ? afterId : assets.get(assets.size() - 1).assetId();
        DefinitionIndex definitions = FieldCaptureSupport.includeDefinitions(validation)
                ? definitionsFor(slice.assets())
                : new DefinitionIndex(Map.of(), Map.of());
        return new DirectoryPage(assets, definitions.classDefinitions(), next, slice.hasMore(),
                definitions.assetDefinitions());
    }

    @Transactional(readOnly = true)
    public boolean covers(String dataType, Map<String, Object> validation,
                          Set<Long> unitIds, AssetEntry asset) {
        if (asset == null || !asset.isActive() || !AssetValues.isAssetField(dataType)) {
            return false;
        }
        if (FieldCaptureSupport.searchesAllActiveOnline(dataType, validation)) {
            return true;
        }
        if (FieldCaptureSupport.includesHierarchy(validation) && inHierarchy(unitIds, asset)) {
            return true;
        }
        return FieldCaptureSupport.includesTemplates(validation) && onTemplate(unitIds, asset);
    }

    @Transactional(readOnly = true)
    public AssetEntry resolve(String dataType, Map<String, Object> validation,
                              Set<Long> unitIds, AssetValues.Incoming incoming) {
        if (incoming == null || incoming.isBlank()) {
            return null;
        }
        AssetEntry asset = null;
        if (incoming.assetId() != null) {
            asset = assetEntryRepository.findById(incoming.assetId()).orElse(null);
        } else if (incoming.rawTag() != null) {
            asset = assetEntryRepository.findByNfcTagIdIgnoreCase(incoming.rawTag()).orElse(null);
        } else if (incoming.rawCode() != null) {
            asset = assetEntryRepository.findFirstByAssetCodeIgnoreCase(incoming.rawCode()).orElse(null);
        }
        return covers(dataType, validation, unitIds, asset) ? asset : null;
    }

    private List<AssetEntry> hierarchySearch(Set<Long> unitIds, String term, int size) {
        if (unitIds != null && unitIds.isEmpty()) {
            return List.of();
        }
        List<AssetEntry> rows = unitIds == null
                ? (term.isEmpty()
                    ? assetEntryRepository.pageActiveAfter(0, PageRequest.of(0, size))
                    : assetEntryRepository.search(LikePatterns.escape(term), PageRequest.of(0, size)).getContent())
                : (term.isEmpty()
                    ? assetEntryRepository.pageActiveVisibleAfter(unitIds, 0, PageRequest.of(0, size))
                    : assetEntryRepository.searchVisibleByUnitIds(unitIds, LikePatterns.escape(term), PageRequest.of(0, size)).getContent());
        return activeOnly(rows);
    }

    private List<AssetEntry> hierarchyPage(Set<Long> unitIds, long afterId, int size) {
        if (unitIds != null && unitIds.isEmpty()) {
            return List.of();
        }
        if (unitIds == null) {
            return assetEntryRepository.pageActiveAfter(afterId, PageRequest.of(0, size));
        }
        return assetEntryRepository.pageActiveVisibleAfter(unitIds, afterId, PageRequest.of(0, size));
    }

    private List<AssetEntry> templateSearch(Set<Long> unitIds, String term, int size) {
        if (!hasUnits(unitIds)) {
            return List.of();
        }
        boolean unrestricted = unitIds == null;
        Collection<Long> units = unitArgs(unitIds);
        String q = term.isEmpty() ? "" : term;
        Map<Long, AssetEntry> hits = new LinkedHashMap<>();
        addAll(hits, assetEntryRepository.searchActiveOnExplicitTemplates(
                unrestricted, units, LikePatterns.escape(q), PageRequest.of(0, size)));
        if (hits.size() < size) {
            addAll(hits, scopeTemplateAssets.search(unrestricted, units, q, size - hits.size()));
        }
        return List.copyOf(hits.values());
    }

    private boolean inHierarchy(Set<Long> unitIds, AssetEntry asset) {
        if (unitIds == null) {
            return true;
        }
        if (unitIds.isEmpty() || asset.getId() == null) {
            return false;
        }
        return assetEntryRepository.findVisibleByIdAndUnitIds(unitIds, asset.getId()).isPresent();
    }

    private boolean onTemplate(Set<Long> unitIds, AssetEntry asset) {
        if (!hasUnits(unitIds) || asset.getId() == null) {
            return false;
        }
        boolean unrestricted = unitIds == null;
        Collection<Long> units = unitArgs(unitIds);
        if (assetEntryRepository.existsActiveOnExplicitTemplates(unrestricted, units, asset.getId())) {
            return true;
        }
        return scopeTemplateAssets.contains(unrestricted, units, asset.getId());
    }

    private static boolean hasUnits(Set<Long> unitIds) {
        return unitIds == null || !unitIds.isEmpty();
    }

    /** A dummy id keeps {@code IN (:unitIds)} legal when the caller is not unit-scoped. */
    private static Collection<Long> unitArgs(Set<Long> unitIds) {
        return unitIds == null ? List.of(-1L) : unitIds;
    }

    private List<AssetEntry> assetsInOrder(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        Map<Long, AssetEntry> byId = new LinkedHashMap<>();
        for (AssetEntry asset : assetEntryRepository.findAllById(ids)) {
            if (asset.getId() != null) {
                byId.put(asset.getId(), asset);
            }
        }
        List<AssetEntry> ordered = new ArrayList<>();
        for (Long id : ids) {
            AssetEntry asset = byId.get(id);
            if (asset != null) {
                ordered.add(asset);
            }
        }
        return ordered;
    }

    /**
     * The next page across arms that are each already the next {@code size} ids of that arm.
     * Taking the lowest ids is complete: anything an arm did not return sorts at or after
     * that arm's own last id, which cannot precede the page cut.
     */
    record DirectorySlice(List<AssetEntry> assets, boolean hasMore) {
    }

    static DirectorySlice firstPage(List<List<AssetEntry>> arms, int size) {
        Map<Long, AssetEntry> byId = new TreeMap<>();
        boolean armFull = false;
        if (arms != null) {
            for (List<AssetEntry> arm : arms) {
                if (arm == null) {
                    continue;
                }
                if (arm.size() >= size) {
                    armFull = true;
                }
                for (AssetEntry asset : arm) {
                    if (asset != null && asset.getId() != null && asset.isActive()) {
                        byId.putIfAbsent(asset.getId(), asset);
                    }
                }
            }
        }
        List<AssetEntry> page = new ArrayList<>();
        for (AssetEntry asset : byId.values()) {
            if (page.size() == size) {
                break;
            }
            page.add(asset);
        }
        return new DirectorySlice(List.copyOf(page), armFull || byId.size() > size);
    }

    /**
     * One brief per class on this page, including fields inherited from a parent class.
     * Keyed by the equipment's class id. A parent field left under the parent's id would be
     * invisible to an asset of the sub-class. An asset whose own override changes that list
     * is returned separately, under its asset id.
     */
    private DefinitionIndex definitionsFor(List<AssetEntry> assets) {
        Set<Long> classIds = new LinkedHashSet<>();
        for (AssetEntry asset : assets) {
            if (asset.getClassId() != null) {
                classIds.add(asset.getClassId());
            }
        }
        if (classIds.isEmpty()) {
            return new DefinitionIndex(Map.of(), Map.of());
        }
        return definitionIndex(fieldDefinitionsService.flattenedByClass(classIds), assets);
    }

    /**
     * Class briefs for every class on the page, and a separate list for each asset whose
     * effective parameters differ. The two maps stay apart: an asset id and a class id are
     * different sequences and can share a number.
     */
    static DefinitionIndex definitionIndex(Map<Long, List<FieldDefinition>> byClass, List<AssetEntry> assets) {
        Map<Long, List<ParameterBrief>> classes = new LinkedHashMap<>();
        if (byClass != null) {
            for (Map.Entry<Long, List<FieldDefinition>> entry : byClass.entrySet()) {
                List<ParameterBrief> briefs = briefsOf(entry.getValue());
                if (!briefs.isEmpty()) {
                    classes.put(entry.getKey(), briefs);
                }
            }
        }
        Map<Long, List<ParameterBrief>> own = new LinkedHashMap<>();
        if (assets != null) {
            for (AssetEntry asset : assets) {
                if (asset == null || asset.getId() == null || asset.getClassId() == null) {
                    continue;
                }
                List<FieldDefinition> classFields = byClass == null
                        ? List.of() : byClass.getOrDefault(asset.getClassId(), List.of());
                List<ParameterBrief> effective = briefsOf(AssetFieldResolver.applyAssetOverrides(
                        classFields, FieldSource.from(asset.getFieldSource()),
                        asset.getFieldOverrides(), asset.getClassId()));
                if (!effective.equals(classes.getOrDefault(asset.getClassId(), List.of()))) {
                    own.put(asset.getId(), effective);
                }
            }
        }
        return new DefinitionIndex(classes, own);
    }

    private static List<ParameterBrief> briefsOf(List<FieldDefinition> fields) {
        if (fields == null || fields.isEmpty()) {
            return List.of();
        }
        List<ParameterBrief> briefs = new ArrayList<>();
        for (FieldDefinition field : fields) {
            if (field == null || field.isDeleted() || field.getKey() == null || field.getKey().isBlank()) {
                continue;
            }
            FieldValidationSupport.NumericRange warning = FieldValidationSupport.warningRange(field.getValidation());
            FieldValidationSupport.NumericRange danger = FieldValidationSupport.dangerRange(field.getValidation());
            briefs.add(new ParameterBrief(
                    field.getKey(), field.getLabel(), field.getDataType(), field.getUnit(),
                    warning == null ? null : warning.min(), warning == null ? null : warning.max(),
                    danger == null ? null : danger.min(), danger == null ? null : danger.max(),
                    fillValidation(field.getValidation())));
        }
        return List.copyOf(briefs);
    }

    /** Options for a choice, bands for a number. Anything else in the class validation stays on the server. */
    private static Map<String, Object> fillValidation(Map<String, Object> validation) {
        if (validation == null || validation.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (String key : List.of("options", "warningOptions", "dangerOptions", "allowCustom",
                "warning", "danger", "conditions", "entryRange", "integerOnly")) {
            Object value = validation.get(key);
            if (value != null) {
                out.put(key, value);
            }
        }
        return out.isEmpty() ? Map.of() : out;
    }

    private static List<AssetEntry> activeOnly(List<AssetEntry> rows) {
        List<AssetEntry> out = new ArrayList<>();
        for (AssetEntry row : rows) {
            if (row.isActive()) {
                out.add(row);
            }
        }
        return out;
    }

    private static void addAll(Map<Long, AssetEntry> hits, Collection<AssetEntry> rows) {
        for (AssetEntry row : rows) {
            if (row.getId() != null && row.isActive()) {
                hits.putIfAbsent(row.getId(), row);
            }
        }
    }

    private static List<AssetHit> toHits(Collection<AssetEntry> rows, int size) {
        List<AssetHit> hits = new ArrayList<>();
        for (AssetEntry row : rows) {
            if (hits.size() >= size) {
                break;
            }
            hits.add(new AssetHit(row.getId(), row.getAssetCode(), row.getAssetName(), row.getNfcTagId(),
                    row.getClassId(), row.getSubFunctionId()));
        }
        return hits;
    }

    /** Active parameters of one class, in the author's order. Deleted definitions are omitted. */
    @Transactional(readOnly = true)
    public List<ClassParameter> classParameters(Long classId) {
        if (classId == null) {
            return List.of();
        }
        List<FieldDefinition> defs = new ArrayList<>(fieldDefinitionRepository.findByClassId(classId));
        defs.sort(java.util.Comparator
                .comparing((FieldDefinition def) -> def.getOrder() == null ? Integer.MAX_VALUE : def.getOrder())
                .thenComparing(def -> def.getId() == null ? Long.MAX_VALUE : def.getId()));
        return toParameters(defs);
    }

    private static List<ClassParameter> toParameters(List<FieldDefinition> defs) {
        if (defs == null || defs.isEmpty()) {
            return List.of();
        }
        List<ClassParameter> out = new ArrayList<>();
        for (FieldDefinition def : defs) {
            if (def == null || def.isDeleted() || def.getKey() == null || def.getKey().isBlank()) {
                continue;
            }
            // Every caller is a form's asset-parameter line, where the operator TYPES one
            // parameter's value. A calculated parameter (roadmap §64) is computed from the same
            // entry's operands, which a line row does not have — offered here, it could only ever
            // be a hand-typed number stored as the server's arithmetic (and an alarm sample).
            if (com.hnp.backendofflinefirst.domain.CalculationSpec.isCalculated(def)) {
                continue;
            }
            out.add(new ClassParameter(def.getKey(), def.getLabel(), def.getDataType(), def.getUnit(),
                    def.getValidation() == null ? Map.of() : def.getValidation(), def.getId()));
        }
        return List.copyOf(out);
    }

    /**
     * Parameters the operator may pick on an asset-parameter group. An asset the caller
     * cannot see, or a group that is not bound to an asset field, is an empty catalogue.
     */
    @Transactional(readOnly = true)
    public List<ClassParameter> parametersForLine(String groupDataType,
                                                  Map<String, Object> groupValidation,
                                                  HeaderField header,
                                                  Long assetId,
                                                  Set<Long> unitIds) {
        if (!LineGroups.isLines(groupDataType) || !LineGroups.isAssetParameters(groupValidation)
                || header == null || !AssetValues.isAssetField(header.dataType()) || assetId == null) {
            return List.of();
        }
        AssetEntry asset = resolve(header.dataType(), header.validation(), unitIds,
                AssetValues.parse("id:" + assetId));
        if (asset == null) {
            return List.of();
        }
        return parametersOf(asset);
    }

    /** This asset's fillable parameters, including its own warning and danger bands. */
    public List<ClassParameter> parametersOf(AssetEntry asset) {
        return toParameters(fieldDefinitionsService.liveForAsset(asset));
    }

    /** As {@link #parametersOf}, for a stored answer whose header only still has the asset id. */
    @Transactional(readOnly = true)
    public List<ClassParameter> parametersOfAsset(Long assetId) {
        if (assetId == null) {
            return List.of();
        }
        return assetEntryRepository.findById(assetId).map(this::parametersOf).orElse(List.of());
    }

    private static int clamp(int limit, int fallback) {
        return clamp(limit, fallback, DIRECTORY_LIMIT);
    }

    private static int clamp(int limit, int fallback, int max) {
        if (limit <= 0) {
            return fallback;
        }
        return Math.min(limit, max);
    }
}
