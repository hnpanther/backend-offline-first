package com.hnp.backendofflinefirst.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The buttons to other systems of one record, as the tablet reads and presses them (V89). */
public final class RecordActionDtos {

    private RecordActionDtos() {
    }

    /**
     * @param closedReason why no button may be pressed now; null when they may
     */
    public record RecordActions(Long recordId, String closedReason, List<Button> buttons, List<Request> requests) {}

    /**
     * @param sentFields  labels of the record's own answers a press sends, said before it is made
     * @param openRequest the request still open, for a button that allows one at a time
     */
    public record Button(Long id, String label, String targetName, List<Question> questions, List<String> sentFields,
                         Request openRequest) {}

    /** {@code kind}: SHORT_TEXT, LONG_TEXT, NUMBER, CHOICE or DATE; a choice is answered with its label. */
    public record Question(String key, String label, String kind, boolean required, Integer maxLength, List<String> choices) {}

    /** {@code outdated}: the record's answers changed after this request was made. */
    public record Request(UUID id, String number, String label, String targetName, String state, String stateLabel,
                          Long requestedAt, String requestedBy, String externalId, String message, boolean outdated) {}

    /**
     * @param requestId made by the tablet for this press, and sent again unchanged when the answer was lost
     */
    public record Press(UUID requestId, Map<String, String> answers) {}
}
