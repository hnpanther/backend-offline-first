package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldCaptureSupport;
import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.domain.LookupValues;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormField;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LookupList;
import com.hnp.backendofflinefirst.repository.FormFieldRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LookupListRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Which reference lists a round or a fillable ad-hoc form draws from, and which a user may
 * therefore hold (roadmap §31 Phase 2 + V29 carrier 3).
 *
 * <h2>The rule</h2>
 *
 * <p>A list leaves the server only for a reason that can be named:
 * <ul>
 *   <li>a round assigned to this user, still open, draws from it; <b>or</b></li>
 *   <li>an active form this user may FILL draws from it (union leased at login / bootstrap).</li>
 * </ul>
 * When neither applies, the grant ends and the device drops its copy at the next sync.
 */
@Service
@RequiredArgsConstructor
public class LookupGrantService {

    private final LogSheetFieldService sheetFieldService;
    private final LogSheetFieldDefinitionsService fieldDefinitionsService;
    private final LogSheetEntryRepository entryRepository;
    private final LogSheetAccessService logSheetAccessService;
    private final LookupListRepository listRepository;
    private final FormAccessService formAccessService;
    private final FormFieldRepository formFieldRepository;

    /** Lower-cased codes of every list this round's fields and questions draw from. */
    @Transactional(readOnly = true)
    public Set<String> listsReferencedBy(LogSheet sheet) {
        return sheet == null ? new LinkedHashSet<>() : listsReferencedBy(sheet, sheetFieldService.resolveForSheet(sheet));
    }

    private Set<String> listsReferencedBy(LogSheet sheet, List<FieldDefinition> questions) {
        Set<String> out = new LinkedHashSet<>();
        List<FieldDefinitionSnapshot> frozen = sheet.getFieldDefinitionsSnapshot();
        if (sheet.getEntrySchema() != null) {
            for (var fields : sheet.getEntrySchema().definitions()) {
                for (var field : fields) add(out, field.getDataType(), field.getValidation());
            }
        } else if (frozen != null) {
            for (FieldDefinitionSnapshot field : frozen) {
                add(out, field.getDataType(), field.getValidation());
            }
        } else {
            for (FieldDefinition field : fieldDefinitionsService.resolveForEntries(
                    sheet, entryRepository.findByLogSheetId(sheet.getId()))) {
                add(out, field.getDataType(), field.getValidation());
            }
        }
        for (FieldDefinition question : questions) {
            add(out, question.getDataType(), question.getValidation());
        }
        return out;
    }

    /** Whether this round draws from the list — the panel search's object check. */
    @Transactional(readOnly = true)
    public boolean sheetUsesList(LogSheet sheet, String listCode) {
        return listCode != null && listsReferencedBy(sheet).contains(listCode.trim().toLowerCase(Locale.ROOT));
    }

    /** Whether a form definition's live fields draw from the list (new-fill picker). */
    @Transactional(readOnly = true)
    public boolean formDefinitionUsesList(Long formDefinitionId, String listCode) {
        return listCode != null
                && listsReferencedByForm(formDefinitionId).contains(listCode.trim().toLowerCase(Locale.ROOT));
    }

    /** Whether this filing's frozen (or live) fields draw from the list. */
    @Transactional(readOnly = true)
    public boolean formSubmissionUsesList(FormSubmission submission, String listCode) {
        if (submission == null || listCode == null) {
            return false;
        }
        String wanted = listCode.trim().toLowerCase(Locale.ROOT);
        List<FieldDefinitionSnapshot> frozen = submission.getFieldDefinitionsSnapshot();
        if (frozen != null && !frozen.isEmpty()) {
            Set<String> out = new LinkedHashSet<>();
            for (FieldDefinitionSnapshot field : frozen) {
                add(out, field.getDataType(), field.getValidation());
            }
            return out.contains(wanted);
        }
        return formDefinitionUsesList(submission.getFormDefinitionId(), listCode);
    }

    /**
     * The lists a round needs on a device, with the revision each stands at now — the bundle's
     * {@code requiredLookups}. A list the round names that no longer exists is left out: the
     * device then has nothing to fetch and the field falls back to entering a code.
     */
    @Transactional(readOnly = true)
    public List<LookupList> requiredLists(LogSheet sheet) {
        return resolveLists(listsReferencedBy(sheet));
    }

    /** The same with the round's questions the caller has already resolved. */
    @Transactional(readOnly = true)
    public List<LookupList> requiredLists(LogSheet sheet, List<FieldDefinition> questions) {
        return resolveLists(listsReferencedBy(sheet, questions));
    }

    /** Lower-cased codes drawn from a form definition's live (non-deleted) fields. */
    @Transactional(readOnly = true)
    public Set<String> listsReferencedByForm(Long formDefinitionId) {
        Set<String> out = new LinkedHashSet<>();
        if (formDefinitionId == null) {
            return out;
        }
        for (FormField field : formFieldRepository.findByFormDefinitionIdAndDeletedFalseOrderByOrderAscIdAsc(formDefinitionId)) {
            add(out, field.getDataType(), field.getValidation());
            addLineColumns(out, field.getDataType(), field.getValidation(), false);
        }
        return out;
    }

    /**
     * Union of lookup codes for every form this user may FILL right now — leased on login /
     * bootstrap so air-gapped tablets can open those forms offline.
     */
    @Transactional(readOnly = true)
    public Set<String> listsForFillableForms(Long userId) {
        Set<String> out = new LinkedHashSet<>();
        if (userId == null) {
            return out;
        }
        for (FormField field : fillableFormFields(userId)) {
            addOfflineLease(out, field);
        }
        return out;
    }

    /**
     * Active fields of every form this user may fill, in form order and then field order.
     *
     * <p>One query for the fields of all forms (issue R-32). The search grant runs on each
     * live lookup search, and a query per fillable form made its cost grow with the catalogue.
     */
    private List<FormField> fillableFormFields(Long userId) {
        List<Long> formIds = formAccessService.fillableForms(userId).stream()
                .filter(form -> form != null && form.getId() != null)
                .map(FormDefinition::getId)
                .distinct()
                .toList();
        if (formIds.isEmpty()) {
            return List.of();
        }
        Map<Long, List<FormField>> byForm = new LinkedHashMap<>();
        formIds.forEach(id -> byForm.put(id, new java.util.ArrayList<>()));
        for (FormField field : formFieldRepository.findByFormDefinitionIdInAndDeletedFalseOrderByOrderAscIdAsc(formIds)) {
            List<FormField> fields = byForm.get(field.getFormDefinitionId());
            if (fields != null) {
                fields.add(field);
            }
        }
        return byForm.values().stream().flatMap(List::stream).toList();
    }

    @Transactional(readOnly = true)
    public List<LookupList> requiredListsForFillableForms(Long userId) {
        return resolveLists(listsForFillableForms(userId));
    }

    /**
     * Whether this user may hold the list on a device right now: an open assigned round draws
     * from it, <b>or</b> a fillable form draws from it.
     */
    @Transactional(readOnly = true)
    public boolean userMayHoldList(Long userId, String listCode) {
        if (userId == null || listCode == null) {
            return false;
        }
        String wanted = listCode.trim().toLowerCase(Locale.ROOT);
        for (LogSheet sheet : logSheetAccessService.findAssignedTo(userId)) {
            if (listsReferencedBy(sheet).contains(wanted)) {
                return true;
            }
        }
        return listsForFillableForms(userId).contains(wanted);
    }

    /**
     * Live search, including a list whose fields are online-only. Holding the list offline
     * and searching it are different grants: the lease skips online-only fields, search does not.
     */
    @Transactional(readOnly = true)
    public boolean userMaySearchList(Long userId, String listCode) {
        if (userId == null || listCode == null) {
            return false;
        }
        String wanted = listCode.trim().toLowerCase(Locale.ROOT);
        for (LogSheet sheet : logSheetAccessService.findAssignedTo(userId)) {
            if (listsReferencedBy(sheet).contains(wanted)) {
                return true;
            }
        }
        // Every list a fillable form names, online-only fields included. This set contains the
        // offline lease, so one pass over the fields answers both grants.
        Set<String> referenced = new LinkedHashSet<>();
        for (FormField field : fillableFormFields(userId)) {
            add(referenced, field.getDataType(), field.getValidation());
            addLineColumns(referenced, field.getDataType(), field.getValidation(), false);
        }
        return referenced.contains(wanted);
    }

    private List<LookupList> resolveLists(Set<String> codes) {
        if (codes == null || codes.isEmpty()) {
            return List.of();
        }
        Map<String, LookupList> out = new LinkedHashMap<>();
        for (String code : codes) {
            listRepository.findByCodeIgnoreCase(code).ifPresent(list -> out.put(code, list));
        }
        return List.copyOf(out.values());
    }

    private static void add(Set<String> out, String dataType, Map<String, Object> validation) {
        if (!LookupValues.isLookupField(dataType)) {
            return;
        }
        String list = FieldValidationSupport.lookupList(validation);
        if (list != null) {
            out.add(list.toLowerCase(Locale.ROOT));
        }
    }

    /**
     * Lists a fillable form needs on the device. A field marked online-only is left out, so
     * the lease does not download it. {@link #listsReferencedByForm} still names it: panel
     * and live search use that set, and dropping it there would 404 a search the author
     * just turned on.
     */
    private void addOfflineLease(Set<String> out, FormField field) {
        if (field == null) {
            return;
        }
        if (!FieldCaptureSupport.excludeFromOfflineLease(field.getDataType(), field.getValidation())) {
            add(out, field.getDataType(), field.getValidation());
        }
        addLineColumns(out, field.getDataType(), field.getValidation(), true);
    }

    /** Lookup columns inside a repeating group. Online-only columns stay out of the lease. */
    private static void addLineColumns(Set<String> out, String dataType, Map<String, Object> validation,
                                       boolean lease) {
        if (!LineGroups.isLines(dataType)) {
            return;
        }
        for (LineGroups.Column column : LineGroups.columns(validation)) {
            if (!LookupValues.isLookupField(column.dataType())) {
                continue;
            }
            if (lease && FieldCaptureSupport.excludeFromOfflineLease(column.dataType(), column.validation())) {
                continue;
            }
            add(out, column.dataType(), column.validation());
        }
    }
}
