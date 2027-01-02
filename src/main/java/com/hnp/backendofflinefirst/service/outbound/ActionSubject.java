package com.hnp.backendofflinefirst.service.outbound;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.entity.OutboundRequest;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Filters;

import java.util.List;
import java.util.Map;

/**
 * What is different about one kind of record a button can stand on (V89): who may see it, when a
 * request may be sent, what it says and where its history is. Everything else — the button, the
 * questions, the outbox, the delivery, the answer — is one engine that never asks which kind it has.
 *
 * <p>A new kind is one implementation, one value of {@link OutboundSubjectType} and its columns.
 */
public interface ActionSubject {

    OutboundSubjectType type();

    /** The catalogue key of the record's id, which names it in the envelope's {@code subject}. */
    String idFact();

    /** The record, for a caller who may see it; refused exactly as its own page refuses it. */
    ActionRecord view(Long recordId);

    /** {@link #view} holding the row's lock where the record can change under a press. */
    ActionRecord lock(Long recordId);

    /** Whether the button's conditions hold for this record. Its state is not judged here. */
    boolean matches(ActionRecord record, Filters filters);

    /**
     * A fingerprint of what the record says now, kept on each request so a page can say that the record
     * has changed since. Null for a kind judged by {@link ActionRecord#changedAt()}: its times only move
     * forward, while a supervisor may put back a reading older than the request.
     */
    default String contentDigest(ActionRecord record) {
        return null;
    }

    /** Adds this kind's facts; the shared ones (unit, asset, a person) come from {@code shared}. */
    void facts(ActionRecord record, Map<String, Object> values, OutboundFacts shared);

    /** Writes this kind's part of the standard envelope's {@code data}, between who asked and the answers. */
    void envelope(ObjectNode data, OutboundFacts.Facts facts, OutboundBodies shared);

    /** Puts the record's ids into the columns of its kind. */
    void stamp(OutboundRequest row, ActionRecord record);

    /** Records what happened on the record's own history. {@code actorUserId} is null for the other system. */
    void history(OutboundRequest row, OutboundEvent event, String note, Long actorUserId);

    /** A few recent records the caller may see, newest first — for a preview that names none. */
    List<ActionRecord> recent(OutboundAction action);
}
