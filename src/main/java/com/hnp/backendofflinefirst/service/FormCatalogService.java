package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.domain.FormLayout;
import com.hnp.backendofflinefirst.domain.LookupValues;
import com.hnp.backendofflinefirst.dto.FormDefinitionDto;
import com.hnp.backendofflinefirst.dto.LogSheetContextDto.RequiredLookup;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.InstructionBlock;
import com.hnp.backendofflinefirst.repository.FormDefinitionUnitRepository;
import com.hnp.backendofflinefirst.repository.InstructionBlockRepository;
import com.hnp.backendofflinefirst.repository.FormFieldRepository;
import com.hnp.backendofflinefirst.repository.LookupListRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class FormCatalogService {
    private final FormAccessService access;
    private final FormFieldRepository fields;
    private final FormDefinitionUnitRepository units;
    private final LookupListRepository lookups;
    private final FormSchemaService schemas;
    private final ReferenceDocumentService referenceDocuments;
    private final TabletVisibility tabletVisibility;
    private final UnitAnswerService unitAnswers;
    private final InstructionBlockRepository instructionBlocks;

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public List<FormDefinitionDto> fillable(Long userId, Long formId) {
        var forms = access.fillableForms(userId).stream()
                .filter(form -> formId == null || formId.equals(form.getId())).toList();
        if (forms.isEmpty()) return List.of();
        var ids = forms.stream().map(FormDefinition::getId).toList();
        Map<Long, List<FieldDefinitionSnapshot>> snapshots = new LinkedHashMap<>();
        ids.forEach(id -> snapshots.put(id, new ArrayList<>()));
        for (var field : fields.findByFormDefinitionIdInAndDeletedFalseOrderByOrderAscIdAsc(ids)) {
            snapshots.get(field.getFormDefinitionId()).add(FieldDefinitionSnapshot.from(field.toFieldDefinition()));
        }
        snapshots.values().forEach(list -> list.sort(FieldDefinitionSnapshot.displayOrder()));
        Map<Long, List<InstructionBlock>> blocksByForm = new HashMap<>();
        for (var block : instructionBlocks.findByOwnerTypeAndOwnerIdInAndRetiredFalseOrderBySortOrderAscIdAsc(
                InstructionBlock.OWNER_FORM, ids)) {
            blocksByForm.computeIfAbsent(block.getOwnerId(), ignored -> new ArrayList<>()).add(block);
        }
        Map<Long, List<FormLayout.Item>> layouts = new HashMap<>();
        snapshots.forEach((id, list) -> layouts.put(id, FormLayout.compose(list, blocksByForm.get(id))));
        var versions = schemas.publishAll(snapshots, layouts);
        Map<Long, Set<Long>> unitIds = new HashMap<>();
        for (var link : units.findByFormDefinitionIdIn(ids)) {
            unitIds.computeIfAbsent(link.getFormDefinitionId(), ignored -> new HashSet<>()).add(link.getOperationalUnitId());
        }
        Map<Long, List<String>> requiredCodes = new HashMap<>();
        Set<String> codes = new HashSet<>();
        snapshots.forEach((id, list) -> {
            var required = list.stream().filter(f -> LookupValues.isLookupField(f.getDataType()))
                    .map(f -> FieldValidationSupport.lookupList(f.getValidation())).filter(Objects::nonNull)
                    .map(code -> code.toLowerCase(Locale.ROOT)).distinct().toList();
            requiredCodes.put(id, required);
            codes.addAll(required);
        });
        Map<String, RequiredLookup> byCode = new HashMap<>();
        if (!codes.isEmpty()) {
            for (var list : lookups.findByLowerCodes(codes)) {
                byCode.put(list.getCode().toLowerCase(Locale.ROOT), new RequiredLookup(list.getCode(), list.getName(), list.getRevision()));
            }
        }
        // Reference documents (V60) resolve live, not from the schema: correcting a procedure
        // should reach a filing in progress. One query for every listed form.
        Map<Long, List<com.hnp.backendofflinefirst.dto.ReferenceDocumentDto>> documentsByForm = new HashMap<>();
        if (tabletVisibility.showsDocuments()) {
            for (var document : referenceDocuments.listFor(com.hnp.backendofflinefirst.domain.ReferenceDocumentOwnerType.FORM, ids)) {
                documentsByForm.computeIfAbsent(document.ownerId(), ignored -> new ArrayList<>()).add(document);
            }
        }
        return forms.stream().map(form -> {
            var id = form.getId();
            var required = requiredCodes.get(id).stream().map(byCode::get).filter(Objects::nonNull).toList();
            var dto = FormDefinitionDto.from(form, unitIds.getOrDefault(id, Set.of()), snapshots.get(id), required);
            dto.setSchemaVersionId(versions.get(id));
            dto.setReferenceDocuments(documentsByForm.getOrDefault(id, List.of()));
            var layout = FormLayout.stored(layouts.get(id));
            dto.setLayout(layout);
            var definitions = com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot.toFieldDefinitions(snapshots.get(id));
            boolean unitField = com.hnp.backendofflinefirst.domain.UnitValues.any(definitions);
            if (unitField) {
                dto.setUnits(unitAnswers.offered(definitions));
            }
            if (layout != null || unitField || com.hnp.backendofflinefirst.domain.FieldDependencies.any(definitions)) {
                dto.setUpgradeRequired(true);
            }
            return dto;
        }).toList();
    }
}
