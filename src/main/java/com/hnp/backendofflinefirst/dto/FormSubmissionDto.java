package com.hnp.backendofflinefirst.dto;

import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.FormLayout;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
@Builder
public class FormSubmissionDto {
    private Long id;
    private Long formDefinitionId;
    private String status;
    private Long reporterUnitId;
    private Long subjectUnitId;
    private Map<String, Object> formData;
    private List<FieldDefinitionSnapshot> fieldDefinitionsSnapshot;
    private List<FormLayout.Item> layoutSnapshot;
    private Long reportedByUserId;
    private String reportedByName;
    private String lastSavedByName;
    private String source;
    private String localId;
    private Long createdAt;
    private Long updatedAt;
    private Long submittedAt;
    private Long approvedAt;
    private Long approvedByUserId;
    private Long syncedAt;
    private Long deviceTimeAt;
    /**
     * The policy frozen at final submit (V74): {@code NONE}, {@code OPTIONAL} or {@code REQUIRED}.
     * Absent on a draft and on a filing submitted before V74 (read as {@code OPTIONAL}). A
     * {@code SUBMITTED} filing with {@code REQUIRED} is «در انتظار تأیید». Additive.
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String approvalPolicy;
    /** The number this filing is looked up by (V74); absent when it has none. Additive. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String verificationNumber;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private Long verificationValidFrom;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private Long verificationValidUntil;

    /**
     * The needs this filing raised and what became of them (V92), only in its author's own copies. Absent
     * when it raised none. Additive.
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
    private List<FilingNeedDto> needs;

    public static FormSubmissionDto from(FormSubmission s) {
        return FormSubmissionDto.builder()
                .id(s.getId())
                .formDefinitionId(s.getFormDefinitionId())
                .status(s.getStatus() == null ? null : s.getStatus().name())
                .reporterUnitId(s.getReporterUnitId())
                .subjectUnitId(s.getSubjectUnitId())
                .formData(s.getFormData())
                .fieldDefinitionsSnapshot(s.getFieldDefinitionsSnapshot())
                .layoutSnapshot(s.getLayoutSnapshot())
                .reportedByUserId(s.getReportedByUserId())
                .reportedByName(s.getReportedByName())
                .lastSavedByName(s.getLastSavedByName())
                .source(s.getSource() == null ? null : s.getSource().name())
                .localId(s.getLocalId())
                .createdAt(s.getCreatedAt())
                .updatedAt(s.getUpdatedAt())
                .submittedAt(s.getSubmittedAt())
                .approvedAt(s.getApprovedAt())
                .approvedByUserId(s.getApprovedByUserId())
                .syncedAt(s.getSyncedAt())
                .deviceTimeAt(s.getDeviceTimeAt())
                .approvalPolicy(s.getApprovalPolicy())
                .verificationNumber(s.getVerificationNumber())
                .verificationValidFrom(s.getVerificationValidFrom())
                .verificationValidUntil(s.getVerificationValidUntil())
                .build();
    }
}
