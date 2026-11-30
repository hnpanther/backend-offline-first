package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AssetSelectionMode;
import com.hnp.backendofflinefirst.domain.AssetValues;
import com.hnp.backendofflinefirst.domain.FieldCaptureSupport;
import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.LogSheetTemplate;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Which equipment an asset field may name. Hierarchy coverage is the caller's location
 * tree. Template coverage is the active assets of templates in the caller's units, both
 * the frozen explicit list and a scope walk. The two are not the same set.
 *
 * <p>{@code unitIds == null} means the caller is not unit-scoped. An empty set means no
 * units, and both arms return nothing.
 */
@Service
@RequiredArgsConstructor
public class AssetFieldQueryService {

    public static final int SEARCH_LIMIT = 20;
    public static final int DIRECTORY_LIMIT = 100;

    private final AssetEntryRepository assetEntryRepository;
    private final LogSheetTemplateRepository templateRepository;
    private final FieldDefinitionRepository fieldDefinitionRepository;
    private final LogSheetFieldDefinitionsService fieldDefinitionsService;
    private final AssetHierarchyService hierarchyService;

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
                                 Map<String, Object> validation) {}

    /** The header field a line group names, reduced to what coverage and type need. */
    public record HeaderField(String dataType, Map<String, Object> validation) {}

    public record DirectoryPage(List<AssetHit> assets, Map<Long, List<ParameterBrief>> definitions,
                                long nextAfterId, boolean hasMore) {}

    @Transactional(readOnly = true)
    public List<AssetHit> search(String dataType, Map<String, Object> validation,
                                 Set<Long> unitIds, String q, int limit) {
        if (!AssetValues.isAssetField(dataType)) {
            return List.of();
        }
        int size = clamp(limit, SEARCH_LIMIT);
        String term = q == null ? "" : q.trim();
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
            return new DirectoryPage(List.of(), Map.of(), afterId, false);
        }
        int size = clamp(limit, DIRECTORY_LIMIT);
        Map<Long, AssetEntry> hits = new LinkedHashMap<>();
        boolean more = false;
        if (FieldCaptureSupport.includesHierarchy(validation)) {
            more |= addPage(hits, hierarchyPage(unitIds, afterId, size), size);
        }
        if (FieldCaptureSupport.includesTemplates(validation)) {
            List<Long> templateIds = explicitTemplateIds(templatesFor(unitIds));
            if (!templateIds.isEmpty()) {
                more |= addPage(hits, assetEntryRepository.pageActiveOnTemplatesAfter(
                        templateIds, afterId, PageRequest.of(0, size)), size);
            }
            more |= addPage(hits, scopeAssetsAfter(unitIds, afterId, size), size);
        }
        List<AssetHit> assets = toHits(hits.values(), size);
        long next = assets.isEmpty() ? afterId : assets.get(assets.size() - 1).assetId();
        Map<Long, List<ParameterBrief>> definitions = FieldCaptureSupport.includeDefinitions(validation)
                ? definitionsFor(assets) : Map.of();
        return new DirectoryPage(assets, definitions, next, more || hits.size() > size);
    }

    @Transactional(readOnly = true)
    public boolean covers(String dataType, Map<String, Object> validation,
                          Set<Long> unitIds, AssetEntry asset) {
        if (asset == null || !asset.isActive() || !AssetValues.isAssetField(dataType)) {
            return false;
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
                    : assetEntryRepository.search(term, PageRequest.of(0, size)).getContent())
                : (term.isEmpty()
                    ? assetEntryRepository.pageActiveVisibleAfter(unitIds, 0, PageRequest.of(0, size))
                    : assetEntryRepository.searchVisibleByUnitIds(unitIds, term, PageRequest.of(0, size)).getContent());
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
        List<LogSheetTemplate> templates = templatesFor(unitIds);
        List<Long> explicit = explicitTemplateIds(templates);
        Map<Long, AssetEntry> hits = new LinkedHashMap<>();
        if (!explicit.isEmpty()) {
            String q = term.isEmpty() ? "" : term;
            addAll(hits, assetEntryRepository.searchActiveOnTemplates(explicit, q, PageRequest.of(0, size)));
        }
        String needle = term.toLowerCase(Locale.ROOT);
        for (LogSheetTemplate template : templates) {
            if (template.getAssetSelectionMode() != AssetSelectionMode.SCOPE) {
                continue;
            }
            for (AssetEntry asset : hierarchyService.findAssetsInScope(
                    template.getScopeType(), template.getScopeId(), template.getClassId())) {
                if (asset.isActive() && matches(asset, needle)) {
                    hits.putIfAbsent(asset.getId(), asset);
                }
                if (hits.size() >= size) {
                    return List.copyOf(hits.values());
                }
            }
        }
        return List.copyOf(hits.values());
    }

    private List<AssetEntry> scopeAssetsAfter(Set<Long> unitIds, long afterId, int size) {
        List<AssetEntry> out = new ArrayList<>();
        for (LogSheetTemplate template : templatesFor(unitIds)) {
            if (template.getAssetSelectionMode() != AssetSelectionMode.SCOPE) {
                continue;
            }
            for (AssetEntry asset : hierarchyService.findAssetsInScope(
                    template.getScopeType(), template.getScopeId(), template.getClassId())) {
                if (asset.isActive() && asset.getId() != null && asset.getId() > afterId) {
                    out.add(asset);
                }
                if (out.size() >= size) {
                    return out;
                }
            }
        }
        out.sort((a, b) -> Long.compare(a.getId(), b.getId()));
        return out.size() > size ? out.subList(0, size) : out;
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
        for (LogSheetTemplate template : templatesFor(unitIds)) {
            if (template.getAssetSelectionMode() == AssetSelectionMode.EXPLICIT && template.getId() != null) {
                if (assetEntryRepository.findActiveOnTemplates(List.of(template.getId()), asset.getId()).isPresent()) {
                    return true;
                }
            }
            if (template.getAssetSelectionMode() == AssetSelectionMode.SCOPE
                    && asset.getClassId() != null
                    && asset.getClassId().equals(template.getClassId())) {
                boolean named = hierarchyService.findAssetsInScope(
                                template.getScopeType(), template.getScopeId(), template.getClassId())
                        .stream().anyMatch(row -> asset.getId().equals(row.getId()));
                if (named) {
                    return true;
                }
            }
        }
        return false;
    }

    private List<LogSheetTemplate> templatesFor(Set<Long> unitIds) {
        if (unitIds != null && unitIds.isEmpty()) {
            return List.of();
        }
        if (unitIds == null) {
            return templateRepository.findAll(PageRequest.of(0, 200)).getContent();
        }
        return templateRepository.findByOperationalUnitIdInOrderByIdDesc(unitIds);
    }

    private static List<Long> explicitTemplateIds(List<LogSheetTemplate> templates) {
        List<Long> ids = new ArrayList<>();
        for (LogSheetTemplate template : templates) {
            if (template.getId() != null && template.getAssetSelectionMode() == AssetSelectionMode.EXPLICIT) {
                ids.add(template.getId());
            }
        }
        return ids;
    }

    /**
     * One brief per class on this page, including fields inherited from a parent class.
     * Keyed by the equipment's class id. A parent field left under the parent's id would be
     * invisible to an asset of the sub-class.
     */
    private Map<Long, List<ParameterBrief>> definitionsFor(List<AssetHit> assets) {
        Set<Long> classIds = new LinkedHashSet<>();
        for (AssetHit hit : assets) {
            if (hit.classId() != null) {
                classIds.add(hit.classId());
            }
        }
        if (classIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<ParameterBrief>> out = new LinkedHashMap<>();
        for (Map.Entry<Long, List<FieldDefinition>> entry : fieldDefinitionsService.flattenedByClass(classIds).entrySet()) {
            List<ParameterBrief> briefs = new ArrayList<>();
            for (FieldDefinition field : entry.getValue()) {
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
            if (!briefs.isEmpty()) {
                out.put(entry.getKey(), briefs);
            }
        }
        return out;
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

    private static boolean matches(AssetEntry asset, String needle) {
        return contains(asset.getAssetCode(), needle)
                || contains(asset.getAssetName(), needle)
                || contains(asset.getNfcTagId(), needle);
    }

    private static boolean contains(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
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

    private static boolean addPage(Map<Long, AssetEntry> hits, List<AssetEntry> rows, int size) {
        addAll(hits, rows);
        return rows.size() >= size;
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
            out.add(new ClassParameter(def.getKey(), def.getLabel(), def.getDataType(), def.getUnit(),
                    def.getValidation() == null ? Map.of() : def.getValidation()));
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
        if (limit <= 0) {
            return fallback;
        }
        return Math.min(limit, DIRECTORY_LIMIT);
    }
}
