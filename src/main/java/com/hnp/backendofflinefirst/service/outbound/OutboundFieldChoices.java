package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.domain.FieldChoice;
import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.service.LogSheetFieldDefinitionsService;
import com.hnp.backendofflinefirst.service.LogSheetFieldService;
import com.hnp.backendofflinefirst.service.UnitAnswerService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The record's own fields a button's form may ask about or send (V89): the chosen form's, the chosen
 * templates' questions, or the chosen classes' parameters. Several templates or classes are one list,
 * a key once. With none chosen there is no list — a button on every template has no fields in common.
 */
@Service
@RequiredArgsConstructor
public class OutboundFieldChoices {

    private final FormFieldService formFieldService;
    private final LogSheetFieldService questionService;
    private final LogSheetFieldDefinitionsService classFieldService;
    private final UnitAnswerService units;

    @Transactional(readOnly = true)
    public List<FieldChoice> choices(OutboundSubjectType subject, Long formId, Collection<Long> templateIds,
                                     Collection<Long> classIds) {
        Map<String, FieldChoice> byKey = new LinkedHashMap<>();
        switch (subject) {
            case FORM_SUBMISSION -> {
                if (formId != null) {
                    add(byKey, formFieldService.activeDefinitions(formId));
                }
            }
            case LOG_SHEET -> templateIds.forEach(id -> add(byKey,
                    FieldDefinitionSnapshot.toFieldDefinitions(questionService.captureForTemplate(id))));
            case LOG_SHEET_ASSET -> classFieldService.flattenedByClass(classIds).values().forEach(defs -> add(byKey, defs));
            default -> { }
        }
        return List.copyOf(byKey.values());
    }

    private void add(Map<String, FieldChoice> byKey, Collection<FieldDefinition> definitions) {
        for (FieldDefinition def : definitions) {
            if (def.getKey() != null) {
                byKey.putIfAbsent(def.getKey().toLowerCase(Locale.ROOT), units.choice(def));
            }
        }
    }

}
