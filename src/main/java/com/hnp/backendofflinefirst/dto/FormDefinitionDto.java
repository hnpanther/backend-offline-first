package com.hnp.backendofflinefirst.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.FormLayout;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Set;

/** Fillable form definition for the tablet / panel fill UI. */
@Data
@Builder
public class FormDefinitionDto {
    /** Server-issued definition snapshot identity for offline work. */
    private Long schemaVersionId;
    private Long id;
    private String code;
    private String title;
    private String description;
    private boolean active;
    private Set<Long> subjectUnitIds;
    private List<FieldDefinitionSnapshot> fields;
    private List<LogSheetContextDto.RequiredLookup> requiredLookups;
    /**
     * Reference documents of the form (V60): a list only, resolved live rather than frozen into
     * the schema version. Opening one is {@code GET /api/forms/{id}/documents/{documentId}},
     * online. Additive.
     */
    private List<ReferenceDocumentDto> referenceDocuments;
    /**
     * Field references and read-only instructions, in display order. Absent when the form has no
     * instruction; the tablet then keeps drawing {@link #fields} in field order.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private List<FormLayout.Item> layout;
    /**
     * True when {@link #layout} contains an instruction. A tablet that does not send
     * {@code X-Client-Features: layout-v1} is refused a new filing of this form.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Boolean upgradeRequired;

    public static FormDefinitionDto from(FormDefinition form, Set<Long> subjectUnitIds,
                                         List<FieldDefinitionSnapshot> fields,
                                         List<LogSheetContextDto.RequiredLookup> requiredLookups) {
        return FormDefinitionDto.builder()
                .id(form.getId())
                .code(form.getCode())
                .title(form.getTitle())
                .description(form.getDescription())
                .active(form.isActive())
                .subjectUnitIds(subjectUnitIds)
                .fields(fields)
                .requiredLookups(requiredLookups)
                .build();
    }
}
