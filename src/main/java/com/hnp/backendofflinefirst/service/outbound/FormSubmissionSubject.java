package com.hnp.backendofflinefirst.service.outbound;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.FormApprovalPolicy;
import com.hnp.backendofflinefirst.domain.FormSubmissionActionType;
import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.entity.OutboundRequest;
import com.hnp.backendofflinefirst.repository.FormDefinitionRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.FormAccessService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.service.FormSubmissionActionLogger;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Filters;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Offered;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static com.hnp.backendofflinefirst.service.outbound.OutboundBodies.iso;
import static com.hnp.backendofflinefirst.service.outbound.OutboundBodies.put;

/** A button on a submitted form (V89). It belongs to one form, whose fields it can ask about and send. */
@Component
@RequiredArgsConstructor
class FormSubmissionSubject implements ActionSubject {

    private final FormAccessService accessService;
    private final FormFieldService fieldService;
    private final FormSubmissionRepository submissionRepository;
    private final FormDefinitionRepository formRepository;
    private final FormSubmissionActionLogger actionLogger;

    @Override
    public OutboundSubjectType type() {
        return OutboundSubjectType.FORM_SUBMISSION;
    }

    @Override
    public String idFact() {
        return "filing.id";
    }

    @Override
    public ActionRecord view(Long id) {
        return record(accessService.requireVisible(SecurityUtils.currentUserId(), id));
    }

    @Override
    public ActionRecord lock(Long id) {
        // A request changes nothing of the filing; who may press is judged in matches().
        return record(accessService.lockVisible(SecurityUtils.currentUserId(), id));
    }

    private ActionRecord record(FormSubmission filing) {
        String closed = switch (filing.getStatus()) {
            case SUBMITTED, APPROVED -> null;
            case DRAFT -> "این فرم هنوز ثبت نهایی نشده است؛ درخواستی برای آن فرستاده نمی‌شود.";
            case VOIDED -> "این فرم ابطال شده است؛ درخواستی برای آن فرستاده نمی‌شود.";
        };
        // A reopened filing gets a new submit time, so a request older than it carried older answers.
        return new ActionRecord(type(), filing.getId(), filing.getFormDefinitionId(),
                filing.getSubjectUnitId() != null ? filing.getSubjectUnitId() : filing.getReporterUnitId(), closed,
                filing.getSubmittedAt(), new RecordFields(fieldService.resolveForSubmission(filing), filing.getFormData()), filing);
    }

    @Override
    public boolean matches(ActionRecord record, Filters filters) {
        FormSubmission filing = (FormSubmission) record.source();
        // A form without an approval step is as final as it will be when it is submitted.
        boolean accepted = filing.getStatus() == FormSubmissionStatus.APPROVED
                || FormApprovalPolicy.NONE.name().equals(filing.getApprovalPolicy());
        return (filters.offered() == Offered.AFTER_SUBMIT || accepted)
                && allowsUnit(filing, record.unitId(), filters)
                && filters.allowsAnswers(record.fields().answers());
    }

    /** The unit a filing was referred to (V92) gets a button only when the button's own unit filter names it. */
    private boolean allowsUnit(FormSubmission filing, Long ownUnit, Filters filters) {
        boolean named = filing.getFollowUpUnitId() != null && filters.unitIds().contains(filing.getFollowUpUnitId());
        return named || (filters.allowsUnit(ownUnit) && accessService.isMoreThanFollowUp(SecurityUtils.currentUserId(), filing));
    }

    @Override
    public void facts(ActionRecord record, Map<String, Object> v, OutboundFacts shared) {
        FormSubmission filing = (FormSubmission) record.source();
        FormDefinition form = formRepository.findById(filing.getFormDefinitionId()).orElse(null);
        v.put("form.code", form == null ? null : form.getCode());
        v.put("form.title", form == null ? null : form.getTitle());
        v.put("filing.id", filing.getId());
        v.put("filing.number", filing.getVerificationNumber());
        v.put("filing.status", filing.getStatus().name());
        v.put("filing.submittedAt", filing.getSubmittedAt());
        v.put("filing.approvedAt", filing.getApprovedAt());
        shared.personnelCode(filing.getReportedByUserId(), "filing.reportedBy.personnelCode", v);
    }

    @Override
    public void envelope(ObjectNode data, OutboundFacts.Facts facts, OutboundBodies shared) {
        put(data, "previousRequestId", facts.get("request.previousId"));
        ObjectNode form = data.putObject("form");
        put(form, "code", facts.get("form.code"));
        put(form, "title", facts.get("form.title"));
        ObjectNode filing = data.putObject("filing");
        put(filing, "id", facts.get("filing.id"));
        put(filing, "number", facts.get("filing.number"));
        put(filing, "status", facts.get("filing.status"));
        put(filing, "submittedAt", iso((Long) facts.get("filing.submittedAt")));
        put(filing, "approvedAt", iso((Long) facts.get("filing.approvedAt")));
        put(filing, "reportedByPersonnelCode", facts.get("filing.reportedBy.personnelCode"));
        shared.unit(filing, facts);
        shared.fields(data, facts);
    }

    @Override
    public void stamp(OutboundRequest row, ActionRecord record) {
        row.setFormSubmissionId(record.id());
    }

    @Override
    public void history(OutboundRequest row, OutboundEvent event, String note, Long actorUserId) {
        actionLogger.record(row.getFormSubmissionId(), FormSubmissionActionType.EXTERNAL_REQUEST,
                historySource(row, event), actorUserId, event.labelFa() + ": " + note);
    }

    /** A person's press came from where it was made; everything after it is the server's own doing. */
    static ActionSource historySource(OutboundRequest row, OutboundEvent event) {
        return switch (event) {
            case REQUESTED -> row.getSource();
            case RESENT -> ActionSource.WEB;
            default -> ActionSource.SERVER;
        };
    }

    @Override
    public List<ActionRecord> recent(OutboundAction action) {
        Long userId = SecurityUtils.currentUserId();
        return submissionRepository.findTop30ByFormDefinitionIdAndStatusInOrderByIdDesc(action.getFormDefinitionId(),
                        List.of(FormSubmissionStatus.SUBMITTED, FormSubmissionStatus.APPROVED)).stream()
                .filter(filing -> accessService.canView(userId, filing)).map(this::record).toList();
    }
}
