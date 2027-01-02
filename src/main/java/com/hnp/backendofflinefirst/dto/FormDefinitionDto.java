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
     * True when {@link #layout} contains an instruction, a field waits for another answer, or one is a choice
     * of units. A tablet whose {@code X-Client-Features} does not name {@code layout-v1} /
     * {@code conditional-v1} / {@code unit-field-v1} accordingly is refused a new filing of this form.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Boolean upgradeRequired;
    /**
     * The units a field of type {@code unit} offers (V92), by name; a field takes those its {@code unitChoices}
     * lists, or all. Beside the fields and not in them, so renaming a unit does not make another definition.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private List<UnitChoiceDto> units;
    /** {@code NONE}, {@code OPTIONAL} or {@code REQUIRED} (V74), so the tablet can say a filing will wait for approval. */
    private String approvalPolicy;
    /**
     * The key of the text field whose answer is the filing's lookup number (V74); absent when the
     * form is not looked up or numbers by filing id. The server checks the number at final submit
     * and refuses one another filing of the form already holds.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String verificationNumberField;
    /**
     * {@code false} when the form is filed from the panel only (V76). Still listed, so a draft
     * already on the device can be opened; the tablet starts no new filing and the server refuses
     * one. Absent from an older server, read as {@code true}.
     */
    private Boolean tabletFiling;
    /**
     * {@code true} for a form looked up by number (V76): the tablet starts and finally submits it
     * only while it can reach the server — the number's uniqueness and the permit's window are the
     * server's to judge at once. A draft stays editable offline and is never queued.
     */
    private Boolean onlineOnly;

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
                .approvalPolicy(com.hnp.backendofflinefirst.domain.FormApprovalPolicy.of(form.getApprovalPolicy()).name())
                .verificationNumberField(numberField(form))
                .tabletFiling(form.isTabletFilingAllowed())
                .onlineOnly(form.getVerificationProfile() != null)
                .build();
    }

    private static String numberField(FormDefinition form) {
        var profile = com.hnp.backendofflinefirst.domain.FormVerificationProfile.parse(form.getVerificationProfile());
        return profile == null ? null : profile.numberField();
    }
}
