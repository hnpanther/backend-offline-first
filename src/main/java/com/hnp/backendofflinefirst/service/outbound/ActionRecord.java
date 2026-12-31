package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.domain.OutboundSubjectType;

/**
 * One record a button stands on, read by its {@link ActionSubject}.
 *
 * @param formId       the form of a filing; null for every other kind
 * @param unitId       the unit whose supervisors a request may name
 * @param closedReason null while a request may be sent; otherwise the Persian reason it may not
 * @param changedAt    when its content last changed, to say that a request was made before that
 * @param fields       its own answers; {@link RecordFields#NONE} for a kind that has none
 * @param source       the entity itself, for the subject that made this
 */
public record ActionRecord(OutboundSubjectType type, Long id, Long formId, Long unitId, String closedReason,
                           Long changedAt, RecordFields fields, Object source) {

    public boolean open() {
        return closedReason == null;
    }
}
