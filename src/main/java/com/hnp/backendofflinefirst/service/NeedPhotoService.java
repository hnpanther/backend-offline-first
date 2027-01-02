package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FormApprovalPolicy;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedMapping;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.repository.AttachmentRepository;
import com.hnp.backendofflinefirst.repository.FormDefinitionRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

/**
 * The pictures of one field of the filing that raised a need (V92), read through the need: its owner may
 * not open the filing. Only the field the form's mapping names, only files the filing's own answer names,
 * and nothing once the filing is withdrawn.
 */
@Service
@RequiredArgsConstructor
public class NeedPhotoService {

    private final MaintenanceNeedService needService;
    private final FormSubmissionRepository submissionRepository;
    private final FormDefinitionRepository formRepository;
    private final AttachmentRepository attachmentRepository;
    private final AttachmentService attachmentService;

    /** @param need one the caller has been found to see */
    public List<Attachment> photos(AssetMaintenanceNeed need) {
        if (need.getFormSubmissionId() == null) {
            return List.of();
        }
        FormSubmission filing = submissionRepository.findById(need.getFormSubmissionId()).orElse(null);
        MaintenanceNeedMapping mapping = filing == null || !FormApprovalPolicy.accepted(filing) ? null
                : formRepository.findById(filing.getFormDefinitionId()).map(FormDefinition::getMaintenanceNeedMapping)
                        .map(MaintenanceNeedMapping::parse).orElse(null);
        if (mapping == null || mapping.photoField() == null || filing.getFormData() == null) {
            return List.of();
        }
        return filing.getFormData().entrySet().stream().filter(answer -> mapping.photoField().equalsIgnoreCase(answer.getKey()))
                .flatMap(answer -> attachmentRepository.findAllById(AttachmentReferences.idsOf(answer.getValue())).stream())
                .filter(file -> Objects.equals(file.getFormSubmissionId(), filing.getId())).toList();
    }

    public AttachmentService.DownloadedAttachment open(Long needId, String fileId) throws IOException {
        Attachment photo = photos(needService.requireVisible(needId)).stream().filter(file -> file.getId().equals(fileId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Attachment not found."));
        return attachmentService.openStored(photo);
    }
}
