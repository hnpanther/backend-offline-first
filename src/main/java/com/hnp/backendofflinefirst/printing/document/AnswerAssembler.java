package com.hnp.backendofflinefirst.printing.document;

import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.domain.SignatureScope;
import com.hnp.backendofflinefirst.domain.SignatureValues;
import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Answer;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Group;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.GroupRow;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Kind;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Picture;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Signature;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Tone;
import com.hnp.backendofflinefirst.service.AttachmentReferences;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import com.hnp.backendofflinefirst.service.SignatureVerificationService;
import com.hnp.backendofflinefirst.util.DateUtils;
import com.hnp.backendofflinefirst.util.FormDataViewHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * One answer for a printed document. The words, the breach and the files come from
 * {@link FormDataViewHelper}, which words the same answer on the record's page; only the shape is
 * different here.
 */
@Component
@RequiredArgsConstructor
public class AnswerAssembler {

    /** Answers longer than this stand on a line of their own rather than in a two-column list. */
    static final int LONG_TEXT = 90;

    private final FormDataViewHelper view;
    private final SignatureVerificationService signatures;
    private final ReferenceLabelService labels;
    private final DateUtils dates;

    /** The answers of one filing, one asset or a round's questions, and what they are judged with. */
    public record Source(Map<String, Object> data, List<FieldDefinition> fields, Map<String, Attachment> files,
                         Long logSheetId, Map<String, String> breachCauses) {
        public Source {
            data = data == null ? Map.of() : data;
            fields = fields == null ? List.of() : fields;
            breachCauses = breachCauses == null ? Map.of() : breachCauses;
        }
    }

    public Answer answer(FieldDefinition field, Source source) {
        Object value = source.data().get(field.getKey());
        if (SignatureValues.isSignatureField(field.getDataType())) {
            return base(field, Kind.SIGNATURE, null, null, Set.of(), List.of(), signature(value, source), null);
        }
        if (LineGroups.isLines(field.getDataType())) {
            return base(field, Kind.GROUP, null, null, Set.of(), List.of(), null, group(field, value, source));
        }
        var row = view.fieldRow(field, source.data(), source.fields(), source.files(), source.logSheetId(),
                causeOf(source.breachCauses(), field.getKey()));
        boolean media = "image".equals(field.getDataType()) || "audio".equals(field.getDataType())
                || "video".equals(field.getDataType());
        if (media || row.hasAttachments()) {
            return base(field, Kind.MEDIA, null, null, Set.of(), pictures(row.attachments()), null, null);
        }
        String text = row.isEmpty() ? "" : row.value();
        boolean longText = "textarea".equals(field.getDataType()) || text.length() > LONG_TEXT || text.contains("\n");
        return base(field, longText ? Kind.LONG_TEXT : Kind.TEXT, text, toneOf(row.validationAlertClass()),
                chosen(value), List.of(), null, null);
    }

    private static Answer base(FieldDefinition field, Kind kind, String text, Tone tone, Set<String> chosen,
                               List<Picture> media, Signature signature, Group group) {
        String label = field.getLabel() == null || field.getLabel().isBlank() ? field.getKey() : field.getLabel();
        return new Answer(field.getKey(), label, field.getUnit(), kind, text, tone, chosen, media, signature, group);
    }

    private static List<Picture> pictures(List<FormDataViewHelper.AttachmentView> files) {
        return files.stream()
                .map(file -> new Picture(file.id(), file.missing() || file.kind() == null ? "MISSING" : file.kind(), file.mimeType()))
                .toList();
    }

    private Signature signature(Object value, Source source) {
        List<String> ids = value == null ? List.of() : AttachmentReferences.idsOf(value);
        if (ids.isEmpty()) {
            return null;
        }
        SignatureValues.State state = signatures.verify(source.logSheetId(), value, source.data(), source.fields());
        String warning = switch (state) {
            case VALID, NOT_BOUND -> "";
            case STALE -> SignatureValues.scopeOf(value) == SignatureScope.ROUND
                    ? "امضا پیش از تغییر پاسخ‌ها یا مقادیر دارایی‌ها گرفته شده است"
                    : "امضا پیش از تغییر پاسخ‌ها گرفته شده است";
            case UNVERIFIED -> "امضای تأییدنشده";
        };
        Long signer = SignatureValues.signedByUserId(value);
        Long at = SignatureValues.signedAt(value);
        List<Picture> drawings = ids.stream().map(id -> {
            Attachment file = source.files() == null ? null : source.files().get(id);
            return new Picture(id, file == null ? "MISSING" : "IMAGE", file == null ? null : file.getMimeType());
        }).toList();
        return new Signature(signer == null ? "" : labels.userDisplayName(signer),
                at == null ? "" : dates.format(at), state.name(), warning, drawings);
    }

    private Group group(FieldDefinition field, Object value, Source source) {
        boolean parameters = LineGroups.isAssetParameters(field.getValidation());
        String valueKey = LineGroups.valueKey(field.getValidation());
        List<FieldDefinition> columns = LineGroups.columns(field.getValidation()).stream()
                .filter(column -> !parameters || !column.key().equals(valueKey))
                .map(LineGroups::asField).toList();
        List<GroupRow> rows = new ArrayList<>();
        List<Map<String, Object>> stored = LineGroups.parseRows(value);
        for (Map<String, Object> row : stored == null ? List.<Map<String, Object>>of() : stored) {
            if (!LineGroups.isBlank(List.of(row))) {
                rows.add(groupRow(row, columns, parameters, valueKey, source));
            }
        }
        return new Group(parameters,
                columns.stream().map(c -> new Group.Column(c.getKey(), c.getLabel() == null ? c.getKey() : c.getLabel())).toList(),
                rows);
    }

    private GroupRow groupRow(Map<String, Object> row, List<FieldDefinition> columns, boolean parameters,
                              String valueKey, Source source) {
        Source cells = new Source(row, columns, source.files(), source.logSheetId(), Map.of());
        Map<String, Answer> answers = new LinkedHashMap<>();
        for (FieldDefinition column : columns) {
            answers.put(column.getKey(), answer(column, cells));
        }
        if (!parameters) {
            return new GroupRow("", "", "", "", Tone.NONE, answers);
        }
        // The reading is worded by its own type, frozen on the row; the band and the verdict are the
        // stamped ones. Today's parameter is never consulted: it may have been re-banded since.
        Object reading = valueKey != null && row.get(valueKey) != null ? row.get(valueKey) : row.get(LineGroups.VALUE);
        FieldDefinition parameter = new FieldDefinition();
        parameter.setKey(LineGroups.VALUE);
        parameter.setLabel(text(row.get(LineGroups.PARAMETER_LABEL)));
        parameter.setDataType(text(row.get(LineGroups.PARAMETER_TYPE)).isEmpty() ? "text" : text(row.get(LineGroups.PARAMETER_TYPE)));
        Answer value = answer(parameter, new Source(reading == null ? Map.of() : Map.of(LineGroups.VALUE, reading),
                List.of(parameter), source.files(), source.logSheetId(), Map.of()));
        String label = text(row.get(LineGroups.PARAMETER_LABEL));
        return new GroupRow(label.isEmpty() ? text(row.get(LineGroups.PARAMETER_KEY)) : label,
                value.media() ? value.mediaText() : value.text(),
                text(row.get(LineGroups.PARAMETER_UNIT)), text(row.get(LineGroups.PARAMETER_BAND)),
                switch (text(row.get(LineGroups.PARAMETER_SEVERITY))) {
                    case "DANGER" -> Tone.DANGER;
                    case "WARNING" -> Tone.WARNING;
                    default -> Tone.NONE;
                }, answers);
    }

    private static Set<String> chosen(Object value) {
        Set<String> chosen = new LinkedHashSet<>();
        Collection<?> values = value instanceof Collection<?> many ? many : value == null ? List.of() : List.of(value);
        for (Object one : values) {
            if (one instanceof Map<?, ?> map) {
                addText(chosen, map.get("code"));
                addText(chosen, map.get("label"));
            } else {
                addText(chosen, one);
                if (Boolean.TRUE.equals(one) || "true".equals(one)) {
                    chosen.add("بله");
                } else if (Boolean.FALSE.equals(one) || "false".equals(one)) {
                    chosen.add("خیر");
                }
            }
        }
        return chosen;
    }

    private static void addText(Set<String> into, Object value) {
        String text = text(value);
        if (!text.isEmpty()) {
            into.add(text);
        }
    }

    static Tone toneOf(String alertClass) {
        if (alertClass == null) {
            return Tone.NONE;
        }
        return alertClass.contains("danger") ? Tone.DANGER : alertClass.contains("warning") ? Tone.WARNING : Tone.NONE;
    }

    static Tone toneOfSeverity(String severity) {
        return "DANGER".equals(severity) ? Tone.DANGER : "WARNING".equals(severity) ? Tone.WARNING : Tone.NONE;
    }

    private static String causeOf(Map<String, String> causes, String key) {
        for (Map.Entry<String, String> cause : causes.entrySet()) {
            if (cause.getKey() != null && cause.getKey().toLowerCase(Locale.ROOT).equals(key.toLowerCase(Locale.ROOT))) {
                return cause.getValue();
            }
        }
        return null;
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
