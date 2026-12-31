package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** The one {@link ActionSubject} of each kind of record; a kind without one stops the application at start. */
@Component
public class ActionSubjects {

    private final Map<OutboundSubjectType, ActionSubject> byType = new EnumMap<>(OutboundSubjectType.class);

    public ActionSubjects(List<ActionSubject> subjects) {
        subjects.forEach(subject -> {
            if (byType.put(subject.type(), subject) != null) {
                throw new IllegalStateException("Two action subjects for " + subject.type());
            }
        });
        for (OutboundSubjectType type : OutboundSubjectType.values()) {
            if (!byType.containsKey(type)) {
                throw new IllegalStateException("No action subject for " + type);
            }
        }
    }

    public ActionSubject of(OutboundSubjectType type) {
        return byType.get(type);
    }
}
