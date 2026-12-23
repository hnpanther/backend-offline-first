package com.hnp.backendofflinefirst.printing.service;

import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormField;
import com.hnp.backendofflinefirst.entity.LogSheetField;
import com.hnp.backendofflinefirst.printing.domain.PrintOwner;
import com.hnp.backendofflinefirst.printing.domain.PrintOwnerType;
import com.hnp.backendofflinefirst.printing.repository.PrintFormatRepository;
import com.hnp.backendofflinefirst.printing.word.MarkerCatalog;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import com.hnp.backendofflinefirst.repository.FormFieldRepository;
import com.hnp.backendofflinefirst.repository.LogSheetFieldRepository;
import com.hnp.backendofflinefirst.security.PermissionCodes;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.LogSheetTemplateService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Who may define an owner's print formats, and what a template of that owner may name. Changing how a
 * form or a template prints is part of editing it, so it asks for the same right and adds no other.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PrintOwnerService {

    private final FormDefinitionService forms;
    private final LogSheetTemplateService templates;
    private final FormFieldRepository formFields;
    private final LogSheetFieldRepository sheetFields;
    private final FieldDefinitionRepository classFields;
    private final AssetClassRepository classes;
    private final PrintFormatRepository formats;

    /** The owner's name, for whoever may edit it; refused for anyone else, and for one outside their units. */
    public String requireManageable(PrintOwner owner) {
        return switch (owner.type()) {
            case FORM -> {
                require(PermissionCodes.POST_FORMS_ID);
                yield forms.require(owner.id()).getTitle();
            }
            case TEMPLATE -> {
                require(PermissionCodes.POST_LOG_SHEET_TEMPLATES_ID);
                var template = templates.requireVisible(owner.id());
                templates.assertCanEditOrDelete(template);
                yield template.getName();
            }
            case CUSTOM_SHEET -> {
                require(PermissionCodes.POST_SETTINGS);
                yield PrintOwnerType.CUSTOM_SHEET.labelFa();
            }
        };
    }

    public MarkerCatalog catalog(PrintOwner owner) {
        return switch (owner.type()) {
            case FORM -> new MarkerCatalog(false, true, forms.require(owner.id()).getTitle(),
                    formFields.findByFormDefinitionIdOrderByOrderAscIdAsc(owner.id()).stream()
                            .map(FormField::toFieldDefinition).map(field -> question(field, "")).toList(),
                    List.of(), java.util.Set.of());
            case TEMPLATE -> round(true, templates.requireVisible(owner.id()).getName(),
                    sheetFields.findForTemplate(owner.id()).stream().map(LogSheetField::toFieldDefinition).toList());
            case CUSTOM_SHEET -> round(false, PrintOwnerType.CUSTOM_SHEET.labelFa(), List.of());
        };
    }

    /** The classes a template's rounds hold, read from its newest finished round. */
    public List<String> classesOf(PrintOwner owner) {
        return owner.type() == PrintOwnerType.FORM ? List.of()
                : newestRecord(owner).map(formats::classesOfRound).orElse(List.of());
    }

    public Optional<Long> newestRecord(PrintOwner owner) {
        return switch (owner.type()) {
            case FORM -> formats.newestFiling(owner.id());
            case TEMPLATE -> formats.newestRoundOf(owner.id());
            case CUSTOM_SHEET -> formats.newestRoundWithoutTemplate();
        };
    }

    private MarkerCatalog round(boolean strict, String title, List<FieldDefinition> questions) {
        Map<Long, String> names = classes.findAll().stream()
                .collect(Collectors.toMap(AssetClass::getId, AssetClass::getName, (a, b) -> a));
        List<MarkerCatalog.Question> parameters = classFields.findAll().stream()
                .filter(field -> names.containsKey(field.getClassId()))
                .sorted(Comparator.comparing((FieldDefinition field) -> names.get(field.getClassId()))
                        .thenComparing(field -> field.getOrder() == null ? 0 : field.getOrder())
                        .thenComparing(FieldDefinition::getId))
                .map(field -> question(field, names.get(field.getClassId()))).toList();
        return new MarkerCatalog(true, strict, title, questions.stream().map(field -> question(field, "")).toList(),
                parameters, java.util.Set.copyOf(names.values()));
    }

    private static MarkerCatalog.Question question(FieldDefinition field, String group) {
        boolean lines = LineGroups.isLines(field.getDataType());
        boolean parameters = lines && LineGroups.isAssetParameters(field.getValidation());
        String valueKey = parameters ? LineGroups.valueKey(field.getValidation()) : null;
        return new MarkerCatalog.Question(field.getKey(), field.getLabel() == null ? field.getKey() : field.getLabel(),
                field.getDataType() == null ? "text" : field.getDataType(),
                FieldValidationSupport.isSelectType(field.getDataType())
                        ? FieldValidationSupport.optionList(field.getValidation(), FieldValidationSupport.KEY_OPTIONS) : List.of(),
                !field.isDeleted(), parameters,
                !lines ? List.of() : LineGroups.columns(field.getValidation()).stream()
                        .filter(column -> !column.key().equals(valueKey))
                        .map(column -> new MarkerCatalog.Column(column.key(),
                                column.label() == null ? column.key() : column.label(), column.dataType())).toList(),
                group);
    }

    private static void require(String permission) {
        if (!SecurityUtils.hasPermission(permission)) {
            throw new AccessDeniedException("You may not change the print formats of this owner.");
        }
    }
}
