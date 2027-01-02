package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.LogSheetListFilter;
import com.hnp.backendofflinefirst.entity.*;
import com.hnp.backendofflinefirst.repository.*;
import com.hnp.backendofflinefirst.util.DateUtils;
import com.hnp.backendofflinefirst.ui.FaMessages;
import com.hnp.backendofflinefirst.util.ExcelUtils;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ExcelExportService {

    private final com.hnp.backendofflinefirst.util.LogSheetViewHelper excuseWords;
    private final AppSettingsService appSettingsService;
    private final DateUtils dateUtils;
    private final ReferenceLabelService labels;
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final UserRoleRepository userRoleRepository;
    private final OperationalUnitRepository operationalUnitRepository;
    private final LocationRepository locationRepository;
    private final LocationUnitRepository locationUnitRepository;
    private final PlantSystemRepository plantSystemRepository;
    private final MainFunctionRepository mainFunctionRepository;
    private final SubFunctionRepository subFunctionRepository;
    private final AssetClassRepository assetClassRepository;
    private final AssetAccessService assetAccessService;
    // Every master-data export mirrors the list page it belongs to. An export that
    // ignores the filter the screen applies is the same leak with a file attached,
    // and the easier one to miss: nobody looks at a spreadsheet and wonders which
    // rows were withheld.
    private final MasterDataScopeService masterDataScopeService;
    private final AssetEntryRepository assetEntryRepository;
    private final FieldDefinitionRepository fieldDefinitionRepository;
    private final LogSheetTemplateService logSheetTemplateService;
    private final TemplateCoverageService templateCoverageService;
    private final LogSheetAccessService logSheetAccessService;
    private final AssetReportService assetReportService;
    private final AssetParameterReportService assetParameterReportService;

    public void exportUsers(HttpServletResponse response) throws IOException {
        Map<Long, String> roleCodesByUser = roleCodesByUserId();
        List<String[]> rows = userRepository.findAll(exportPage()).getContent().stream()
                .map(u -> new String[]{
                        str(u.getId()),
                        u.getUsername(),
                        u.getPersonnelCode(),
                        u.getFullName(),
                        u.getNationalCode(),
                        u.getPhoneNumber(),
                        u.getNfcTagId(),
                        u.getShift(),
                        u.getAuthType() != null ? u.getAuthType().name() : UserAuthType.LOCAL.name(),
                        u.isActive() ? "true" : "false",
                        roleCodesByUser.getOrDefault(u.getId(), ""),
                        u.getOrgUnit(),
                        u.getOrgPosition(),
                        u.getEmail(),
                        u.isOtpEnabled() ? "true" : "false",
                        dateUtils.format(u.getCreatedAt()),
                        dateUtils.format(u.getUpdatedAt())
                })
                .toList();
        // orgUnit/orgPosition sit where the import template puts them — after roleCodes — so
        // the two layouts can be read side by side without counting columns.
        write(response, "users-export.xlsx", "users",
                new String[]{"id", "username", "personnelCode", "fullName", "nationalCode", "phoneNumber",
                        "nfcTag", "shift", "authType", "active", "roleCodes", "orgUnit", "orgPosition",
                        "email", "otpEnabled", "createdAt", "updatedAt"}, rows);
    }

    public void exportRoles(HttpServletResponse response) throws IOException {
        List<String[]> rows = roleRepository.findAll(exportPage()).getContent().stream()
                .map(r -> new String[]{
                        str(r.getId()),
                        r.getCode(),
                        r.getName(),
                        r.getDescription(),
                        r.isSystemRole() ? "true" : "false",
                        dateUtils.format(r.getCreatedAt()),
                        dateUtils.format(r.getUpdatedAt())
                })
                .toList();
        write(response, "roles-export.xlsx", "roles",
                new String[]{"id", "code", "name", "description", "systemRole", "createdAt", "updatedAt"}, rows);
    }

    public void exportOperationalUnits(HttpServletResponse response) throws IOException {
        List<OperationalUnit> units = operationalUnitRepository.findAll(exportPage()).getContent();
        Set<Long> parentIds = units.stream().map(OperationalUnit::getParentId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> codeById = loadUnitCodes(parentIds);
        for (OperationalUnit u : units) {
            if (u.getCode() != null) {
                codeById.putIfAbsent(u.getId(), u.getCode());
            }
        }
        List<String[]> rows = units.stream()
                .map(u -> new String[]{
                        str(u.getId()),
                        u.getCode(),
                        u.getName(),
                        u.getParentId() != null ? codeById.getOrDefault(u.getParentId(), str(u.getParentId())) : "",
                        dateUtils.format(u.getCreatedAt()),
                        dateUtils.format(u.getUpdatedAt())
                })
                .toList();
        write(response, "operational-units-export.xlsx", "operational-units",
                new String[]{"id", "code", "name", "parentCode", "createdAt", "updatedAt"}, rows);
    }

    public void exportLocations(HttpServletResponse response) throws IOException {
        List<Location> locations = masterDataScopeService.findVisibleLocations(null, exportPage()).getContent();
        Map<Long, String> locationCodes = loadLocationCodes(locations.stream().map(Location::getParentId).collect(Collectors.toSet()));
        for (Location l : locations) {
            if (l.getCode() != null) locationCodes.putIfAbsent(l.getId(), l.getCode());
        }
        // A location can be owned by several units — export their codes as one
        // comma-separated cell, which is exactly what the importer parses back.
        Map<Long, List<Long>> unitIdsByLocation = locationUnitRepository
                .findByLocationIdIn(locations.stream().map(Location::getId).toList()).stream()
                .collect(Collectors.groupingBy(LocationUnit::getLocationId,
                        Collectors.mapping(LocationUnit::getUnitId, Collectors.toList())));
        Map<Long, String> unitCodes = loadUnitCodes(
                unitIdsByLocation.values().stream().flatMap(List::stream).collect(Collectors.toSet()));
        List<String[]> rows = locations.stream()
                .map(l -> new String[]{
                        str(l.getId()),
                        l.getCode(),
                        l.getName(),
                        l.getNameFa(),
                        l.getParentId() != null ? locationCodes.getOrDefault(l.getParentId(), "") : "",
                        unitIdsByLocation.getOrDefault(l.getId(), List.of()).stream()
                                .map(id -> unitCodes.getOrDefault(id, ""))
                                .filter(c -> !c.isBlank())
                                .collect(Collectors.joining(", ")),
                        dateUtils.format(l.getCreatedAt())
                })
                .toList();
        write(response, "locations-export.xlsx", "locations",
                new String[]{"id", "code", "name", "nameFa", "parentCode", "unitCodes", "createdAt"}, rows);
    }

    public void exportPlantSystems(HttpServletResponse response) throws IOException {
        List<PlantSystem> systems = masterDataScopeService.findVisiblePlantSystems(null, exportPage()).getContent();
        Map<Long, String> systemCodes = loadPlantSystemCodes(systems.stream().map(PlantSystem::getParentId).collect(Collectors.toSet()));
        for (PlantSystem ps : systems) {
            if (ps.getCode() != null) systemCodes.putIfAbsent(ps.getId(), ps.getCode());
        }
        Map<Long, String> locationCodes = loadLocationCodes(systems.stream().map(PlantSystem::getLocationId).collect(Collectors.toSet()));
        List<String[]> rows = systems.stream()
                .map(ps -> new String[]{
                        str(ps.getId()),
                        ps.getCode(),
                        ps.getName(),
                        ps.getNameFa(),
                        ps.getParentId() != null ? systemCodes.getOrDefault(ps.getParentId(), "") : "",
                        ps.getLocationId() != null ? locationCodes.getOrDefault(ps.getLocationId(), "") : "",
                        dateUtils.format(ps.getCreatedAt())
                })
                .toList();
        write(response, "plant-systems-export.xlsx", "plant-systems",
                new String[]{"id", "code", "name", "nameFa", "parentSystemCode", "locationCode", "createdAt"}, rows);
    }

    public void exportMainFunctions(HttpServletResponse response) throws IOException {
        List<MainFunction> items = masterDataScopeService.findVisibleMainFunctions(null, exportPage()).getContent();
        Map<Long, String> mfCodes = loadMainFunctionCodes(items.stream().map(MainFunction::getParentId).collect(Collectors.toSet()));
        for (MainFunction mf : items) {
            if (mf.getCode() != null) mfCodes.putIfAbsent(mf.getId(), mf.getCode());
        }
        Map<Long, String> systemCodes = loadPlantSystemCodes(items.stream().map(MainFunction::getSystemId).collect(Collectors.toSet()));
        Map<Long, String> locationCodes = loadLocationCodes(items.stream().map(MainFunction::getLocationId).collect(Collectors.toSet()));
        List<String[]> rows = items.stream()
                .map(mf -> new String[]{
                        str(mf.getId()),
                        mf.getCode(),
                        mf.getName(),
                        mf.getNameFa(),
                        mf.getParentId() != null ? mfCodes.getOrDefault(mf.getParentId(), "") : "",
                        mf.getSystemId() != null ? systemCodes.getOrDefault(mf.getSystemId(), "") : "",
                        mf.getLocationId() != null ? locationCodes.getOrDefault(mf.getLocationId(), "") : "",
                        dateUtils.format(mf.getCreatedAt())
                })
                .toList();
        write(response, "main-functions-export.xlsx", "main-functions",
                new String[]{"id", "code", "name", "nameFa", "parentMainFunctionCode", "systemCode", "locationCode", "createdAt"}, rows);
    }

    public void exportSubFunctions(HttpServletResponse response) throws IOException {
        List<SubFunction> items = masterDataScopeService.findVisibleSubFunctions(null, exportPage()).getContent();
        Map<Long, String> sfCodes = loadSubFunctionCodes(items.stream().map(SubFunction::getParentId).collect(Collectors.toSet()));
        for (SubFunction sf : items) {
            if (sf.getCode() != null) sfCodes.putIfAbsent(sf.getId(), sf.getCode());
        }
        Map<Long, String> mfCodes = loadMainFunctionCodes(items.stream().map(SubFunction::getMainFunctionId).collect(Collectors.toSet()));
        Map<Long, String> systemCodes = loadPlantSystemCodes(items.stream().map(SubFunction::getSystemId).collect(Collectors.toSet()));
        Map<Long, String> locationCodes = loadLocationCodes(items.stream().map(SubFunction::getLocationId).collect(Collectors.toSet()));
        List<String[]> rows = items.stream()
                .map(sf -> new String[]{
                        str(sf.getId()),
                        sf.getCode(),
                        sf.getName(),
                        sf.getNameFa(),
                        sf.getTag(),
                        sf.getParentId() != null ? sfCodes.getOrDefault(sf.getParentId(), "") : "",
                        sf.getMainFunctionId() != null ? mfCodes.getOrDefault(sf.getMainFunctionId(), "") : "",
                        sf.getSystemId() != null ? systemCodes.getOrDefault(sf.getSystemId(), "") : "",
                        sf.getLocationId() != null ? locationCodes.getOrDefault(sf.getLocationId(), "") : "",
                        dateUtils.format(sf.getCreatedAt())
                })
                .toList();
        write(response, "sub-functions-export.xlsx", "sub-functions",
                new String[]{"id", "code", "name", "nameFa", "tag", "parentSubFunctionCode", "mainFunctionCode", "systemCode", "locationCode", "createdAt"}, rows);
    }

    public void exportAssetClasses(HttpServletResponse response) throws IOException {
        List<AssetClass> classes = assetClassRepository.findAll(exportPage()).getContent();
        // The parent by NAME, not by id: an export is read by a person, and a bare id tells
        // them nothing about which class a sub-class inherits from.
        Map<Long, String> namesById = classes.stream()
                .collect(Collectors.toMap(AssetClass::getId, AssetClass::getName, (a, b) -> a));
        List<String[]> rows = classes.stream()
                .map(ac -> new String[]{
                        str(ac.getId()),
                        ac.getName(),
                        ac.getParentId() == null ? "" : namesById.getOrDefault(ac.getParentId(),
                                String.valueOf(ac.getParentId())),
                        dateUtils.format(ac.getCreatedAt()),
                        dateUtils.format(ac.getUpdatedAt())
                })
                .toList();
        write(response, "asset-classes-export.xlsx", "asset-classes",
                new String[]{"id", "name", "parentClassName", "createdAt", "updatedAt"}, rows);
    }

    public void exportAssetEntries(String q, Long classId, boolean liveAlarmOnly,
                                   com.hnp.backendofflinefirst.domain.AssetOwnSettingFilter own,
                                   HttpServletResponse response) throws IOException {
        // Scoped, like the list page it mirrors. An export that ignores the filter the screen
        // applies is the same leak with a file attached — and the easier one to miss, because
        // nobody looks at a spreadsheet and asks which rows were withheld.
        List<AssetEntry> entries = assetAccessService.findVisibleFiltered(q, classId, liveAlarmOnly, own, exportPage())
                .getContent();
        Map<Long, String> sfCodes = loadSubFunctionCodes(entries.stream().map(AssetEntry::getSubFunctionId).collect(Collectors.toSet()));
        Set<Long> classIds = entries.stream().map(AssetEntry::getClassId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> classNames = classIds.isEmpty() ? Map.of()
                : assetClassRepository.findAllById(classIds).stream()
                        .collect(Collectors.toMap(AssetClass::getId, AssetClass::getName, (a, b) -> a));
        List<String[]> rows = entries.stream()
                .map(ae -> new String[]{
                        str(ae.getId()),
                        ae.getAssetCode(),
                        ae.getNfcTagId(),
                        ae.getNfcSerial(),
                        ae.getAssetName(),
                        ae.getAssetNameFa(),
                        ae.getSubFunctionId() != null ? sfCodes.getOrDefault(ae.getSubFunctionId(), "") : "",
                        ae.getClassId() != null ? classNames.getOrDefault(ae.getClassId(), "") : "",
                        ae.isActive() ? "true" : "false",
                        // Which assets have left their class behind. An engineer adding a field
                        // to a class needs to be able to find the ones it will not reach, and
                        // the export is where a plant-wide answer is read.
                        ae.getFieldSource() == null ? "INHERIT" : ae.getFieldSource(),
                        dateUtils.format(ae.getCreatedAt())
                })
                .toList();
        write(response, "asset-entries-export.xlsx", "asset-entries",
                new String[]{"id", "assetCode", "nfcTagId", "nfcSerial", "assetName", "assetNameFa", "subFunctionCode", "className", "active", "fieldSource", "createdAt"}, rows);
    }

    /**
     * The parameter history the report is showing. Scope is checked inside
     * {@link AssetParameterReportService#valueHistoryForExport} before any row is read.
     */
    public void exportAssetParameterHistory(Long assetId, String fieldKey, Long from, Long to,
                                             com.hnp.backendofflinefirst.domain.ReadingSource source,
                                             HttpServletResponse response) throws IOException {
        int max = appSettingsService.getExcelExportMaxRows();
        List<String[]> rows = assetParameterReportService.valueHistoryForExport(assetId, fieldKey, from, to, source, max)
                .stream()
                .map(row -> new String[]{
                        row.recordedAtLabel(),
                        row.fieldLabel(),
                        row.fieldKey(),
                        row.displayValue(),
                        row.unit() == null ? "" : row.unit(),
                        severityFa(row.severity()),
                        row.disabled() ? "غیرفعال" : "",
                        row.templateName() == null ? "" : row.templateName(),
                        row.operatorName() == null ? "" : row.operatorName(),
                        str(row.logSheetId()),
                        row.fromForm() ? "فرم" : "لاگ‌شیت",
                        str(row.formSubmissionId())
                })
                .toList();
        // The two source columns are last, so a sheet built on the earlier column positions
        // still reads; «قالب» holds the form's title on a filing's row.
        write(response, "parameter-history.xlsx", "history",
                new String[]{"زمان", "پارامتر", "کلید", "مقدار", "واحد", "وضعیت", "پارامتر غیرفعال",
                        "قالب", "اپراتور", "شناسه لاگ‌شیت", "منبع", "شناسه فرم"}, rows);
    }

    private static String severityFa(com.hnp.backendofflinefirst.domain.FieldValidationSeverity severity) {
        if (severity == null) {
            return "";
        }
        return switch (severity) {
            case DANGER -> "خطر";
            case WARNING -> "هشدار";
            case OK -> "عادی";
        };
    }

    public void exportAssetInventoryReport(HttpServletResponse response) throws IOException {
        int max = appSettingsService.getExcelExportMaxRows();
        List<String[]> rows = assetReportService.buildAssetInventoryForExport(max).stream()
                .map(row -> new String[]{
                        row.getAssetCode(),
                        row.getAssetName(),
                        row.getNfcTagId(),
                        row.getLocationCode(),
                        row.getSystemCode(),
                        row.getMainFunctionCode(),
                        row.getSubFunctionCode(),
                        row.getClassName()
                })
                .toList();
        write(response, "asset-inventory-report.xlsx", "asset-inventory",
                new String[]{"assetCode", "assetName", "nfcTagId", "locationCode", "systemCode",
                        "mainFunctionCode", "subFunctionCode", "className"}, rows);
    }

    public void exportFieldDefinitions(Long classId, HttpServletResponse response) throws IOException {
        String className = assetClassRepository.findById(classId).map(AssetClass::getName).orElse(String.valueOf(classId));
        List<String[]> rows = fieldDefinitionRepository.findByClassIdOrderByIdDesc(classId).stream()
                .map(fd -> new String[]{
                        str(fd.getId()),
                        str(fd.getOrder()),
                        fd.getKey(),
                        fd.getLabel(),
                        fd.getDataType(),
                        fd.getUnit(),
                        fd.isRequired() ? "true" : "false",
                        fd.getHelpText() == null ? "" : fd.getHelpText()
                })
                .toList();
        write(response, "fields-" + className + "-export.xlsx", "fields",
                new String[]{"id", "order", "key", "label", "dataType", "unit", "required", "helpText"}, rows);
    }

    /** The list as the page shows it: the same search and the same «تجهیز غیرفعال» filter. */
    public void exportLogSheetTemplates(String q, boolean retiredOnly, HttpServletResponse response) throws IOException {
        List<LogSheetTemplate> templates = (retiredOnly
                ? logSheetTemplateService.findVisibleWithRetiredAssets(q, exportPage())
                : logSheetTemplateService.findVisible(q, exportPage())).getContent();
        var retired = templateCoverageService.retiredByTemplate(templates.stream().map(LogSheetTemplate::getId).toList());
        List<String[]> rows = templates.stream()
                .map(t -> new String[]{
                        str(t.getId()),
                        t.getName(),
                        t.getAssetSelectionMode() != null ? t.getAssetSelectionMode().name() : "",
                        // EXPLICIT templates carry no scope/class — these columns stay blank for them.
                        t.getScopeType() != null ? t.getScopeType() : "",
                        labels.scopeLabel(t.getScopeType(), t.getScopeId()),
                        labels.assetClassLabel(t.getClassId()),
                        labels.operationalUnitLabel(t.getOperationalUnitId()),
                        bool(t.getActive()),
                        t.getGenerationMode() != null ? t.getGenerationMode().name() : "",
                        bool(t.getScheduleActive()),
                        str(t.getRecurrenceEvery()),
                        t.getRecurrenceUnit() != null ? t.getRecurrenceUnit().name() : "",
                        str(t.getCompletionWindowMinutes()),
                        dateUtils.format(t.getNextRunAt()),
                        retired.getOrDefault(t.getId(), List.of()).stream()
                                .map(LogSheetTemplateAssetRepository.RetiredMember::getAssetCode).collect(Collectors.joining("، "))
                })
                .toList();
        write(response, "log-sheet-templates-export.xlsx", "templates",
                new String[]{"id", "name", "assetSelectionMode", "scopeType", "scopeLabel", "assetClass", "operationalUnit", "active", "generationMode",
                        "scheduleActive", "recurrenceEvery", "recurrenceUnit", "completionWindowMinutes", "nextRunAt", "inactiveAssets"}, rows);
    }

    /**
     * The log-sheet list as a file, narrowed by the same filter the page used.
     *
     * <p>{@code completedAt} is here because the list shows it: an export that omits a column
     * somebody can see on screen gets reported as missing data, and «when was this finished» is
     * the question the file is usually opened to answer.
     */
    public void exportLogSheets(LogSheetListFilter filter, HttpServletResponse response) throws IOException {
        // One over the ceiling, so ExcelUtils can say the file was cut. Names in two queries for
        // the whole file, never two per row.
        List<LogSheetAccessService.ExportRow> sheets = logSheetAccessService.findVisibleForExport(
                filter, Math.max(1, appSettingsService.getExcelExportMaxRows()) + 1);
        Map<Long, String> unitNames = labels.operationalUnitLabelsFor(
                sheets.stream().map(LogSheetAccessService.ExportRow::operationalUnitId).toList());
        Map<Long, String> userNames = labels.userDisplayNamesFor(
                sheets.stream().map(LogSheetAccessService.ExportRow::assigneeUserId).toList());
        List<String[]> rows = sheets.stream()
                .map(ls -> new String[]{
                        str(ls.id()),
                        ls.templateName(),
                        ls.operationalUnitId() == null ? "—" : unitNames.get(ls.operationalUnitId()),
                        ls.scopeSummary(),
                        ls.status() != null ? ls.status().name() : "",
                        ls.assigneeUserId() == null ? "—" : userNames.get(ls.assigneeUserId()),
                        dateUtils.format(ls.dueAt()),
                        dateUtils.format(ls.completedAt()),
                        dateUtils.format(ls.createdAt()),
                        // The frozen name (V19). Appended rather than inserted, so a sheet
                        // somebody already reads by column position keeps its columns.
                        ls.categoryName(),
                        excuseWords.excuseLabel(ls.excuseKind(), ls.excuseState())
                })
                .toList();
        write(response, "log-sheets-export.xlsx", "log-sheets",
                new String[]{"id", "templateName", "operationalUnit", "scopeSummary", "status", "assignee",
                        "dueAt", "completedAt", "createdAt", "category", "excuse"}, rows);
    }

    public void exportMyInbox(Long userId, HttpServletResponse response) throws IOException {
        List<String[]> rows = new ArrayList<>();
        logSheetAccessService.findAssignedTo(userId).forEach(ls ->
                rows.add(inboxRow("assigned", ls)));
        logSheetAccessService.findAvailablePool(userId).forEach(ls ->
                rows.add(inboxRow("available", ls)));
        write(response, "my-inbox-export.xlsx", "inbox",
                new String[]{"listType", "id", "templateName", "scopeSummary", "status", "dueAt", "createdAt"}, rows);
    }

    private String[] inboxRow(String listType, LogSheet ls) {
        return new String[]{
                listType,
                str(ls.getId()),
                ls.getTemplateName(),
                ls.getScopeSummary(),
                ls.getStatus() != null ? ls.getStatus().name() : "",
                dateUtils.format(ls.getDueAt()),
                dateUtils.format(ls.getCreatedAt())
        };
    }

    private Map<Long, String> roleCodesByUserId() {
        Map<Long, String> roleCodeById = roleRepository.findAll().stream()
                .collect(Collectors.toMap(Role::getId, Role::getCode));
        Map<Long, List<String>> codes = new HashMap<>();
        for (UserRole ur : userRoleRepository.findAll()) {
            String code = roleCodeById.get(ur.getRoleId());
            if (code != null) {
                codes.computeIfAbsent(ur.getUserId(), k -> new ArrayList<>()).add(code);
            }
        }
        return codes.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> String.join(",", e.getValue())));
    }

    private Pageable exportPage() {
        int max = appSettingsService.getExcelExportMaxRows();
        // +1 so ExcelUtils can detect truncation without loading the full table
        return PageRequest.of(0, Math.max(1, max) + 1, Sort.by(Sort.Direction.DESC, "id"));
    }

    private Map<Long, String> loadLocationCodes(Set<Long> ids) {
        if (ids == null || ids.isEmpty()) return new HashMap<>();
        return locationRepository.findAllById(ids).stream()
                .filter(l -> l.getCode() != null)
                .collect(Collectors.toMap(Location::getId, Location::getCode, (a, b) -> a, HashMap::new));
    }

    private Map<Long, String> loadUnitCodes(Set<Long> ids) {
        if (ids == null || ids.isEmpty()) return new HashMap<>();
        return operationalUnitRepository.findAllById(ids).stream()
                .filter(u -> u.getCode() != null)
                .collect(Collectors.toMap(OperationalUnit::getId, OperationalUnit::getCode, (a, b) -> a, HashMap::new));
    }

    private Map<Long, String> loadPlantSystemCodes(Set<Long> ids) {
        if (ids == null || ids.isEmpty()) return new HashMap<>();
        return plantSystemRepository.findAllById(ids).stream()
                .filter(ps -> ps.getCode() != null)
                .collect(Collectors.toMap(PlantSystem::getId, PlantSystem::getCode, (a, b) -> a, HashMap::new));
    }

    private Map<Long, String> loadMainFunctionCodes(Set<Long> ids) {
        if (ids == null || ids.isEmpty()) return new HashMap<>();
        return mainFunctionRepository.findAllById(ids).stream()
                .filter(mf -> mf.getCode() != null)
                .collect(Collectors.toMap(MainFunction::getId, MainFunction::getCode, (a, b) -> a, HashMap::new));
    }

    private Map<Long, String> loadSubFunctionCodes(Set<Long> ids) {
        if (ids == null || ids.isEmpty()) return new HashMap<>();
        return subFunctionRepository.findAllById(ids).stream()
                .filter(sf -> sf.getCode() != null)
                .collect(Collectors.toMap(SubFunction::getId, SubFunction::getCode, (a, b) -> a, HashMap::new));
    }

    /**
     * The asset history timeline as the page shows it (2026-12-13): the same events, source and
     * cap. The caller has already checked reporting scope on the asset.
     */
    public void exportAssetHistory(List<AssetHistoryViewService.HistoryEvent> events,
                                   HttpServletResponse response) throws IOException {
        List<String[]> rows = events.stream()
                .map(e -> new String[]{
                        dateUtils.format(e.changedAt()),
                        switch (e.kind()) {
                            case STATUS -> "وضعیت عملیاتی";
                            case ACTIVATION -> "فعال‌سازی";
                            case FORM -> "قرائت از فرم";
                        },
                        e.fromForm() ? "فرم" : e.fromLogSheet() ? "لاگ‌شیت" : "دستی",
                        e.oldValue() == null ? "" : e.oldValue(),
                        e.newValue() == null ? "" : e.newValue(),
                        e.changeType() == null ? "" : e.changeType(),
                        e.logSheetTitle() == null ? "" : e.logSheetTitle(),
                        str(e.logSheetId()),
                        str(e.formSubmissionId()),
                        e.fieldKey() == null ? "" : e.fieldKey(),
                        e.actorName() == null ? "" : e.actorName(),
                        e.reverted() ? "بله" : "",
                        str(e.requestId())
                })
                .toList();
        write(response, "asset-history.xlsx", "history",
                new String[]{"زمان", "نوع رویداد", "منبع", "مقدار قبلی", "مقدار جدید", "نوع تغییر",
                        "لاگ‌شیت / فرم", "شناسه لاگ‌شیت", "شناسه فرم", "فیلد", "کاربر",
                        "بعداً بازگردانده شد", "شناسه درخواست"}, rows);
    }

    private void write(HttpServletResponse response, String filename, String sheetName,
                       String[] headers, List<String[]> rows) throws IOException {
        int max = appSettingsService.getExcelExportMaxRows();
        ExcelUtils.writeWorkbook(response, filename, sheetName, headers, rows, max,
                FaMessages.exportTruncated(max));
    }

    private static String str(Object o) {
        return o != null ? String.valueOf(o) : "";
    }

    private static String bool(Boolean b) {
        return Boolean.TRUE.equals(b) ? "true" : "false";
    }
}
