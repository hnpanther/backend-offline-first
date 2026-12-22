package com.hnp.backendofflinefirst.service.outbound;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hnp.backendofflinefirst.domain.OutboundBodyShape;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.BodyMapping;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.BodyRow;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SendAs;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SupervisorAs;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SupervisorCount;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SupervisorOptions;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SupervisorUnits;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.TimeFormat;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.WhenEmpty;
import com.hnp.backendofflinefirst.util.DateUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Builds the body a press sends (V71): the standard envelope {@code need.action.requested.v1}, a
 * mapped body of the target's own key names, or (V72) both at the top level of one object. All read
 * only {@link NeedActionFacts.Facts}; all are built once, at the press, and stored — a retry an
 * hour later sends what was true then.
 */
@Component
@RequiredArgsConstructor
public class NeedActionBodies {

    public static final String EVENT_TYPE = "need.action.requested.v1";

    /**
     * The envelope's own top-level keys. In a BOTH body no mapped path may begin with one of them,
     * or a mapped row would replace or reach into our contract ({@code data.extra} would land in
     * the envelope's {@code data}). Asserted equal to {@link #standard}'s keys by a test.
     */
    public static final List<String> STANDARD_TOP_KEYS =
            List.of("specversion", "id", "type", "source", "time", "subject", "data");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(DateUtils.TEHRAN);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(DateUtils.TEHRAN);

    private final UnitSupervisorResolver supervisorResolver;

    /** A body, and what the person must be told before it can leave. */
    public record Built(ObjectNode body, List<String> missingRequired, String note) {}

    /**
     * The body a button of this shape sends — the one entry point for a press and its preview, so
     * the two cannot disagree. {@code mappingJson} is ignored for STANDARD.
     */
    public Built build(NeedActionFacts.Facts facts, OutboundBodyShape shape, String mappingJson) {
        return switch (shape) {
            case STANDARD -> new Built(standard(facts), List.of(), null);
            case MAPPED -> mapped(facts, BodyMapping.parse(mappingJson));
            case BOTH -> both(facts, BodyMapping.parse(mappingJson));
        };
    }

    /**
     * BOTH (V72): the standard envelope exactly as STANDARD sends it, with every mapped key beside
     * it at the top level. The paths were checked against {@link #STANDARD_TOP_KEYS} when the button
     * was saved; checked again here, so a definition written by hand cannot overwrite the contract.
     */
    public Built both(NeedActionFacts.Facts facts, BodyMapping mapping) {
        requireOutsideEnvelope(mapping);
        Built mapped = mapped(facts, new BodyMapping(mapping.rows(), null));
        ObjectNode root = standard(facts);
        mapped.body().properties().forEach(entry -> root.set(entry.getKey(), entry.getValue()));
        return new Built(root, mapped.missingRequired(), mapped.note());
    }

    /** Refuses a row whose first key is one of the envelope's own; the message names the row. */
    public static void requireOutsideEnvelope(BodyMapping mapping) {
        for (BodyRow row : mapping.rows()) {
            String first = row.segments().getFirst();
            if (STANDARD_TOP_KEYS.contains(first)) {
                throw new IllegalArgumentException("در حالت «استاندارد + کلیدهای دلخواه» مسیر «" + row.path()
                        + "» با کلید «" + first + "» بدنهٔ استاندارد شروع می‌شود؛ کلید دیگری انتخاب کنید (کلیدهای "
                        + "رزرو: " + String.join("، ", STANDARD_TOP_KEYS) + ").");
            }
        }
    }

    // ------------------------------------------------------------------ the standard envelope

    /**
     * Our contract, CloudEvents-shaped: business keys only, no database id but the need's and the
     * asset's, no person's name. Every part is asserted by OutboundActionIntegrationTest; a change
     * here is a new version of the event type, never an edit of v1.
     */
    public ObjectNode standard(NeedActionFacts.Facts facts) {
        JsonNodeFactory f = JsonNodeFactory.instance;
        ObjectNode root = f.objectNode();
        root.put("specversion", "1.0");
        root.put("id", (String) facts.get("request.id"));
        root.put("type", EVENT_TYPE);
        root.put("source", "logsheet");
        root.put("time", iso((Long) facts.get("request.time")));
        root.put("subject", "need/" + facts.get("need.id"));
        ObjectNode data = root.putObject("data");

        ObjectNode action = data.putObject("action");
        put(action, "id", facts.get("action.id"));
        put(action, "label", facts.get("action.label"));

        ObjectNode by = data.putObject("requestedBy");
        put(by, "username", facts.get("requestedBy.username"));
        put(by, "personnelCode", facts.get("requestedBy.personnelCode"));

        ObjectNode need = data.putObject("need");
        put(need, "id", facts.get("need.id"));
        ObjectNode type = need.putObject("type");
        put(type, "code", facts.get("need.type.code"));
        put(type, "label", facts.get("need.type.label"));
        put(need, "priority", facts.get("need.priority"));
        put(need, "state", facts.get("need.state"));
        put(need, "description", facts.get("need.description"));
        put(need, "raisedAt", iso((Long) facts.get("need.raisedAt")));
        put(need, "raisedByPersonnelCode", facts.get("need.raisedBy.personnelCode"));
        ObjectNode unit = need.putObject("unit");
        put(unit, "code", facts.get("unit.code"));
        put(unit, "name", facts.get("unit.name"));
        ArrayNode supervisors = unit.putArray("supervisors");
        for (UnitSupervisorResolver.Supervisor s : supervisorResolver.resolve(facts.unitId(),
                new SupervisorOptions(SupervisorUnits.OWN, SupervisorCount.ALL, SupervisorAs.OBJECTS)).supervisors()) {
            ObjectNode node = supervisors.addObject();
            node.put("personnelCode", s.personnelCode());
            node.put("primary", s.primary());
        }

        ObjectNode asset = data.putObject("asset");
        put(asset, "id", facts.get("asset.id"));
        put(asset, "code", facts.get("asset.code"));
        put(asset, "name", facts.get("asset.name"));
        put(asset, "nameFa", facts.get("asset.nameFa"));
        put(asset, "criticality", facts.get("asset.criticality"));
        put(asset, "className", facts.get("asset.class.name"));
        put(asset, "subFunctionCode", facts.get("asset.subFunction.code"));
        put(asset, "subFunctionTag", facts.get("asset.subFunction.tag"));
        put(asset, "mainFunctionCode", facts.get("asset.mainFunction.code"));
        put(asset, "systemCode", facts.get("asset.system.code"));
        put(asset, "locationCode", facts.get("asset.location.code"));

        ObjectNode source = data.putObject("source");
        put(source, "kind", facts.get("source.kind"));
        if ("ALARM".equals(facts.get("source.kind"))) {
            put(source, "alarmId", facts.get("source.alarm.id"));
            ObjectNode parameter = source.putObject("parameter");
            put(parameter, "key", facts.get("source.parameter.key"));
            put(parameter, "label", facts.get("source.parameter.label"));
            put(source, "value", facts.get("source.value"));
            put(source, "unit", facts.get("source.unit"));
            put(source, "severity", facts.get("source.severity"));
            put(source, "expectedAction", facts.get("source.expectedAction"));
        } else {
            put(source, "formCode", facts.get("source.form.code"));
            put(source, "filingId", facts.get("source.filing.id"));
        }

        ObjectNode answers = data.putObject("answers");
        for (Map.Entry<String, Object> answer : facts.answers().entrySet()) {
            Object value = answer.getValue() instanceof OutboundActionDefinition.ChoiceAnswer choice
                    ? choice.value() : answer.getValue();
            put(answers, answer.getKey(), value instanceof Long time ? iso(time) : value);
        }
        // The text a person picked, beside the code that is sent for it; only choice questions are here.
        ObjectNode answerLabels = data.putObject("answerLabels");
        facts.answers().forEach((key, value) -> {
            if (value instanceof OutboundActionDefinition.ChoiceAnswer choice) {
                answerLabels.put(key, choice.label());
            }
        });
        return root;
    }

    // ------------------------------------------------------------------ a mapped body

    public Built mapped(NeedActionFacts.Facts facts, BodyMapping mapping) {
        ObjectNode root = JsonNodeFactory.instance.objectNode();
        List<String> missing = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        for (BodyRow row : mapping.rows()) {
            JsonNode value;
            String unmapped = null;
            if (row.constantType() != null) {
                value = row.constantNode();
            } else if (OutboundCatalogue.typeOf(row.field()) == OutboundCatalogue.ValueType.SUPERVISORS) {
                UnitSupervisorResolver.Resolution resolution = supervisorResolver.resolve(facts.unitId(), row.supervisors());
                if (resolution.note() != null && !notes.contains(resolution.note())) {
                    notes.add(resolution.note());
                }
                value = supervisors(resolution, row);
            } else {
                Object fact = facts.get(row.field());
                Object translated = fact == null || row.valueMap() == null ? null : row.valueMap().translate(fact.toString());
                if (translated != null) {
                    value = typed(translated);
                } else if (fact != null && row.valueMap() != null && !row.valueMap().keepOthers()) {
                    value = null;
                    unmapped = fact.toString();
                } else {
                    value = scalar(fact, row);
                }
            }
            boolean empty = value == null || value.isNull() || (value.isTextual() && value.asText().isBlank())
                    || (value.isArray() && value.isEmpty());
            if (empty && row.constantType() == null) {
                if (row.required()) {
                    missing.add(OutboundCatalogue.labelOf(row.field()) + " → " + row.path()
                            + (unmapped == null ? "" : " (برای «" + unmapped + "» مقدار ارسالی تعریف نشده است)"));
                    continue;
                }
                if (row.whenEmpty() == WhenEmpty.OMIT) {
                    continue;
                }
                value = row.whenEmpty() == WhenEmpty.NULL ? JsonNodeFactory.instance.nullNode()
                        : JsonNodeFactory.instance.textNode("");
            }
            set(root, row.segments(), value);
        }
        if (mapping.standardAt() != null) {
            root.set(mapping.standardAt(), standard(facts));
        }
        return new Built(root, missing, notes.isEmpty() ? null : String.join("؛ ", notes));
    }

    private static JsonNode supervisors(UnitSupervisorResolver.Resolution resolution, BodyRow row) {
        SupervisorOptions options = row.supervisors();
        JsonNodeFactory f = JsonNodeFactory.instance;
        List<UnitSupervisorResolver.Supervisor> list = resolution.supervisors();
        if (list.isEmpty()) {
            return null;
        }
        if (options.count() == SupervisorCount.FIRST) {
            return supervisorNode(list.getFirst(), row);
        }
        ArrayNode array = f.arrayNode();
        list.forEach(s -> array.add(supervisorNode(s, row)));
        return array;
    }

    private static JsonNode supervisorNode(UnitSupervisorResolver.Supervisor s, BodyRow row) {
        if (row.supervisors().as() == SupervisorAs.CODES) {
            return row.sendAs() == SendAs.NUMBER && s.personnelCode() != null
                    ? OutboundActionDefinition.numberOrText(s.personnelCode()) : JsonNodeFactory.instance.textNode(s.personnelCode());
        }
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("personnelCode", s.personnelCode());
        node.put("unitCode", s.unitCode());
        node.put("level", s.level());
        return node;
    }

    /** One fact as the JSON type its row asks for. */
    static JsonNode scalar(Object value, BodyRow row) {
        JsonNodeFactory f = JsonNodeFactory.instance;
        if (value == null) {
            return null;
        }
        OutboundCatalogue.ValueType type = OutboundCatalogue.typeOf(row.field());
        boolean time = type == OutboundCatalogue.ValueType.TIME
                || (type == OutboundCatalogue.ValueType.ANSWER && value instanceof Long);
        if (time) {
            return formatTime((Long) value, row.timeFormat() == null ? TimeFormat.ISO_UTC : row.timeFormat());
        }
        if (type == OutboundCatalogue.ValueType.NUMBER) {
            BigDecimal number = number(value);
            if (number == null || row.sendAs() == SendAs.TEXT) {
                return f.textNode(value.toString());
            }
            return OutboundActionDefinition.numberNode(number);
        }
        // Text, or an answer, which has a type of its own: kept unless the row asks for another.
        return switch (row.sendAs()) {
            case TEXT -> f.textNode(value instanceof BigDecimal number ? number.toPlainString() : value.toString());
            case NUMBER -> value instanceof String text ? OutboundActionDefinition.numberOrText(text) : typed(value);
            case AS_IS -> typed(value);
        };
    }

    /** A typed value (text, number, true/false) as its JSON type. */
    private static JsonNode typed(Object value) {
        if (value instanceof BigDecimal number) {
            return OutboundActionDefinition.numberNode(number);
        }
        if (value instanceof Boolean flag) {
            return JsonNodeFactory.instance.booleanNode(flag);
        }
        return JsonNodeFactory.instance.textNode(value.toString());
    }

    static JsonNode formatTime(long epochMs, TimeFormat format) {
        JsonNodeFactory f = JsonNodeFactory.instance;
        Instant instant = Instant.ofEpochMilli(epochMs);
        return switch (format) {
            case ISO_UTC -> f.textNode(DateTimeFormatter.ISO_INSTANT.format(instant));
            case EPOCH_MS -> f.numberNode(epochMs);
            case DATE -> f.textNode(DATE.format(instant));
            case DATE_TIME -> f.textNode(DATE_TIME.format(instant));
            case JALALI_DATE -> f.textNode(DateUtils.jalaliDate(epochMs));
        };
    }

    private static BigDecimal number(Object value) {
        if (value instanceof Long l) {
            return BigDecimal.valueOf(l);
        }
        try {
            return new BigDecimal(value.toString().trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void set(ObjectNode root, List<String> segments, JsonNode value) {
        ObjectNode cursor = root;
        for (int i = 0; i < segments.size() - 1; i++) {
            JsonNode next = cursor.get(segments.get(i));
            cursor = next instanceof ObjectNode object ? object : cursor.putObject(segments.get(i));
        }
        cursor.set(segments.getLast(), value);
    }

    private static void put(ObjectNode node, String key, Object value) {
        if (value == null) {
            node.putNull(key);
        } else if (value instanceof Long l) {
            node.put(key, l);
        } else {
            node.set(key, typed(value));
        }
    }

    private static String iso(Long epochMs) {
        return epochMs == null ? null : DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(epochMs));
    }
}
