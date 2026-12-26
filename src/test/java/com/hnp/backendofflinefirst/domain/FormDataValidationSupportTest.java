package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FormDataValidationSupportTest {

    private FieldDefinition numberField(String key, boolean required, Map<String, Object> validation) {
        FieldDefinition fd = new FieldDefinition();
        fd.setKey(key);
        fd.setDataType("number");
        fd.setRequired(required);
        fd.setValidation(validation);
        return fd;
    }

    private FieldDefinition selectField(String key, boolean required, List<String> options) {
        FieldDefinition fd = new FieldDefinition();
        fd.setKey(key);
        fd.setDataType("select");
        fd.setRequired(required);
        fd.setValidation(Map.of(FieldValidationSupport.KEY_OPTIONS, options));
        return fd;
    }

    @Test
    void rejectsMissingRequiredFieldOnFilledEntry() {
        FieldDefinition temp = numberField("temp", true, null);
        FieldDefinition note = numberField("note", false, null);
        note.setDataType("text");

        var issues = FormDataValidationSupport.validateFilledEntry(Map.of("note", "started"), List.of(temp, note));

        assertThat(issues).hasSize(1);
        assertThat(issues.get(0).fieldKey()).isEqualTo("temp");
        assertThat(issues.get(0).message()).contains("required");
    }

    @Test
    void skipsRequiredChecksWhenEntryCompletelyBlank() {
        FieldDefinition temp = numberField("temp", true, null);
        FieldDefinition bar = numberField("Bar", true, null);

        assertThat(FormDataValidationSupport.validateFilledEntry(Map.of(), List.of(temp, bar))).isEmpty();
        assertThat(FormDataValidationSupport.validateFilledEntry(null, List.of(temp, bar))).isEmpty();
        assertThat(FormDataValidationSupport.validateFilledEntry(
                Map.of("temp", "", "Bar", "  "), List.of(temp, bar))).isEmpty();
    }

    @Test
    void aRequiredLineGroupNeedsARowOnlyOnAFullSubmit() {
        FieldDefinition group = new FieldDefinition();
        group.setKey("obs");
        group.setLabel("مشاهدات");
        group.setDataType(LineGroups.TYPE);
        group.setRequired(true);
        group.setValidation(LineGroups.definition("FREE", null, 0, 5, List.of(
                Map.of("key", "title", "label", "عنوان", "dataType", "text"))));

        assertThat(FormDataValidationSupport.validate(Map.of(), List.of(group)))
                .extracting(FormDataValidationSupport.ValidationIssue::message)
                .anyMatch(message -> message.contains("at least 1"));
        assertThat(FormDataValidationSupport.validatePartialEntry(Map.of("obs", List.of()), List.of(group)))
                .isEmpty();
    }

    @Test
    void allowsOptionalBlankField() {
        FieldDefinition temp = numberField("temp", false, null);

        assertThat(FormDataValidationSupport.validate(Map.of(), List.of(temp))).isEmpty();
    }

    @Test
    void rejectsNonNumericValue() {
        Map<String, Object> validation = FieldValidationSupport.build("number", null, 10.0, 90.0, 0.0, 100.0, null, null);
        FieldDefinition temp = numberField("temp", true, validation);

        var issues = FormDataValidationSupport.validate(Map.of("temp", "abc"), List.of(temp));

        assertThat(issues).extracting(FormDataValidationSupport.ValidationIssue::message)
                .anyMatch(m -> m.contains("number"));
    }

    @Test
    void allowsValuesOutsideWarningAndDangerRanges() {
        Map<String, Object> validation = FieldValidationSupport.build("number", null, 20.0, 80.0, 10.0, 90.0, null, null);
        FieldDefinition temp = numberField("temp", false, validation);

        assertThat(FormDataValidationSupport.validate(Map.of("temp", 85), List.of(temp))).isEmpty();
        assertThat(FormDataValidationSupport.validate(Map.of("temp", 95), List.of(temp))).isEmpty();
        assertThat(FormDataValidationSupport.validate(Map.of("temp", 5), List.of(temp))).isEmpty();
    }

    @Test
    void rejectsInvalidSelectOption() {
        FieldDefinition status = selectField("status", true, List.of("OK", "FAIL"));

        assertThat(FormDataValidationSupport.validate(Map.of("status", "MAYBE"), List.of(status)))
                .extracting(FormDataValidationSupport.ValidationIssue::message)
                .anyMatch(m -> m.contains("invalid option"));
    }

    @Test
    void acceptsValidSelectOption() {
        FieldDefinition status = selectField("status", true, List.of("OK", "FAIL"));

        assertThat(FormDataValidationSupport.validate(Map.of("status", "OK"), List.of(status))).isEmpty();
    }

    @Test
    void formatIssuesIncludesAssetNameCodeAndFieldLabel() {
        FieldDefinition temp = numberField("temp", true, null);
        temp.setLabel("Temperature");
        var issues = FormDataValidationSupport.validateFilledEntry(Map.of("note", "x"), List.of(temp));

        String message = FormDataValidationSupport.formatIssues(50L, "Pump A", "PUMP-01", issues);

        assertThat(message).contains("asset 'Pump A' / PUMP-01");
        assertThat(message).contains("Temperature");
        assertThat(message).contains("required");
    }

    @Test
    void formatIssuesFallsBackToAssetIdWhenNameMissing() {
        var issues = List.of(new FormDataValidationSupport.ValidationIssue("temp", "required field is missing"));

        String message = FormDataValidationSupport.formatIssues(50L, issues);

        assertThat(message).contains("assetId=50").contains("temp").contains("required");
    }

    @Test
    void retainKnownKeysDropsUnknownKeysAndKeepsDeclaredOnes() {
        FieldDefinition temp = numberField("temperature", false, null);

        Map<String, Object> retained = FormDataValidationSupport.retainKnownKeys(
                Map.of("temperature", 10, "approvedBySupervisor", true),
                List.of(temp));

        assertThat(retained).containsExactly(Map.entry("temperature", 10));
    }

    @Test
    void retainKnownKeysStripsAllKeysWhenSchemaEmptyOrNull() {
        Map<String, Object> input = Map.of(
                "inspectionResult", "APPROVED",
                "fakeStatus", "VERIFIED");

        assertThat(FormDataValidationSupport.retainKnownKeys(input, List.of())).isEmpty();
        assertThat(FormDataValidationSupport.retainKnownKeys(input, null)).isEmpty();
    }

    @Test
    void retainKnownKeysStripsAllKeysWhenDefsHaveNoUsableKeys() {
        FieldDefinition blankKey = numberField("  ", false, null);
        blankKey.setKey("   ");

        Map<String, Object> retained = FormDataValidationSupport.retainKnownKeys(
                Map.of("extra", true),
                List.of(blankKey));

        assertThat(retained).isEmpty();
    }

    @Test
    void retainKnownKeysReturnsNullWhenFormDataNull() {
        assertThat(FormDataValidationSupport.retainKnownKeys(null, List.of(numberField("temp", false, null))))
                .isNull();
        assertThat(FormDataValidationSupport.retainKnownKeys(null, List.of())).isNull();
    }

    // -----------------------------------------------------------------------
    // Attachment (image / audio / video) fields
    //
    // A media field's value is a reference object holding ids, so both the required check and
    // the shape check behave differently from every other data type: an object is truthy but
    // may still be empty, and the one thing that must never be accepted is the media itself
    // inlined as base64 — that would put binaries inside the jsonb column that every read of
    // this sheet, every bundle sync and every backup then carries.
    // -----------------------------------------------------------------------

    private FieldDefinition mediaField(String key, String dataType, boolean required) {
        FieldDefinition fd = new FieldDefinition();
        fd.setKey(key);
        fd.setLabel(key);
        fd.setDataType(dataType);
        fd.setRequired(required);
        return fd;
    }

    @Test
    void treatsAnEmptyAttachmentReferenceAsAnUnansweredRequiredField() {
        FieldDefinition photo = mediaField("pump_photo", "image", true);
        FieldDefinition note = numberField("note", false, null);
        note.setDataType("text");

        var issues = FormDataValidationSupport.validateFilledEntry(
                Map.of("pump_photo", Map.of("type", "attachment", "ids", List.of()),
                        "note", "started"),
                List.of(photo, note));

        assertThat(issues).hasSize(1);
        assertThat(issues.get(0).fieldKey()).isEqualTo("pump_photo");
        assertThat(issues.get(0).message()).contains("required");
    }

    @Test
    void acceptsARequiredAttachmentFieldThatHoldsAnId() {
        FieldDefinition photo = mediaField("pump_photo", "image", true);

        var issues = FormDataValidationSupport.validateFilledEntry(
                Map.of("pump_photo", Map.of("type", "attachment", "ids", List.of("a7f3"))),
                List.of(photo));

        assertThat(issues).isEmpty();
    }

    @Test
    void acceptsAnEmptyReferenceWhenTheFieldIsOptional() {
        FieldDefinition photo = mediaField("pump_photo", "image", false);
        FieldDefinition note = numberField("note", false, null);
        note.setDataType("text");

        var issues = FormDataValidationSupport.validateFilledEntry(
                Map.of("pump_photo", Map.of("type", "attachment", "ids", List.of()),
                        "note", "started"),
                List.of(photo, note));

        assertThat(issues).isEmpty();
    }

    @Test
    void rejectsMediaInlinedAsBase64InsteadOfReferencedById() {
        FieldDefinition photo = mediaField("pump_photo", "image", false);
        String inlined = "data:image/png;base64," + "A".repeat(600);

        var issues = FormDataValidationSupport.validateFilledEntry(
                Map.of("pump_photo", inlined), List.of(photo));

        assertThat(issues).hasSize(1);
        assertThat(issues.get(0).message()).contains("ids");
    }

    @Test
    void rejectsAScalarThatCouldNotPossiblyBeAnAttachmentReference() {
        FieldDefinition photo = mediaField("pump_photo", "image", false);

        var issues = FormDataValidationSupport.validateFilledEntry(
                Map.of("pump_photo", 42), List.of(photo));

        assertThat(issues).hasSize(1);
        assertThat(issues.get(0).message()).contains("not a valid reference");
    }

    @Test
    void stillAcceptsTheOlderShapesAClientMayHaveStored() {
        // Tolerant on shape, strict on content: a bare array of ids and a single id as text
        // both predate the canonical object and must keep resolving.
        FieldDefinition photo = mediaField("pump_photo", "image", true);

        assertThat(FormDataValidationSupport.validateFilledEntry(
                Map.of("pump_photo", List.of("a7f3", "b2c1")), List.of(photo))).isEmpty();
        assertThat(FormDataValidationSupport.validateFilledEntry(
                Map.of("pump_photo", "a7f3"), List.of(photo))).isEmpty();
    }

    @Test
    void appliesTheSameRulesToAudioAndVideoFields() {
        for (String dataType : List.of("audio", "video")) {
            FieldDefinition media = mediaField("clip", dataType, true);
            FieldDefinition note = numberField("note", false, null);
            note.setDataType("text");

            assertThat(FormDataValidationSupport.validateFilledEntry(
                    Map.of("clip", Map.of("type", "attachment", "ids", List.of()), "note", "x"),
                    List.of(media, note))).hasSize(1);

            assertThat(FormDataValidationSupport.validateFilledEntry(
                    Map.of("clip", Map.of("type", "attachment", "ids", List.of("id-1"))),
                    List.of(media))).isEmpty();
        }
    }

    @Test
    void keepsAttachmentFieldsWhenStrippingUnknownKeys() {
        // The strip pass runs before validation on submit; dropping a media field here would
        // silently orphan every file the operator captured for it.
        Map<String, Object> retained = FormDataValidationSupport.retainKnownKeys(
                Map.of("pump_photo", Map.of("type", "attachment", "ids", List.of("a7f3")),
                        "invented", "x"),
                List.of(mediaField("pump_photo", "image", false)));

        assertThat(retained).containsOnlyKeys("pump_photo");
    }

    @Test
    void countsAnAttachmentReferenceAsMeaningfulData() {
        // Decides whether an entry is "blank" and therefore exempt from required checks. A
        // sheet answered only with a photo has been worked on and must not be treated as empty.
        assertThat(FormDataValidationSupport.hasMeaningfulFormData(
                Map.of("pump_photo", Map.of("type", "attachment", "ids", List.of("a7f3")))))
                .isTrue();
    }

    // ───────────────────────────── isAnswered / answeredOnly: the shared emptiness rule
    //
    // These pin the definition that a live bug proved has to be shared. The PWA merge once asked
    // a different question here — key presence instead of value presence — and once an entry
    // held {"Bar": "", "Status": ""} the device's blanks beat the server's readings forever.
    // See V4's header for the whole chain.

    @Test
    void nullBlankAndEmptyValuesAreNotAnswers() {
        assertThat(FormDataValidationSupport.isAnswered(null)).isFalse();
        assertThat(FormDataValidationSupport.isAnswered("")).isFalse();
        // Whitespace too: a space bar pressed in a text field is not a reading.
        assertThat(FormDataValidationSupport.isAnswered("   ")).isFalse();
        assertThat(FormDataValidationSupport.isAnswered(List.of())).isFalse();
    }

    @Test
    void zeroAndFalseAreAnswers() {
        // The case a naive "falsy" check gets wrong, and the one that matters most in a plant:
        // a pressure of zero is a reading, and it is usually the interesting one.
        assertThat(FormDataValidationSupport.isAnswered(0)).isTrue();
        assertThat(FormDataValidationSupport.isAnswered(0.0)).isTrue();
        assertThat(FormDataValidationSupport.isAnswered(false)).isTrue();
        assertThat(FormDataValidationSupport.isAnswered("0")).isTrue();
    }

    @Test
    void anAttachmentReferenceWithNoIdsIsNotAnAnswer() {
        // AttachmentReferences.toValue always builds the wrapper, so an emptied photo field is a
        // non-empty Map that means "nothing attached". Judging it by Map.isEmpty() would count
        // it as a reading and let it block the merge the same way a blank string used to.
        assertThat(FormDataValidationSupport.isAnswered(
                Map.of("type", "attachment", "ids", List.of()))).isFalse();
        assertThat(FormDataValidationSupport.isAnswered(
                Map.of("type", "attachment", "ids", List.of("a7f3")))).isTrue();
    }

    @Test
    void anObjectThatIsNotAnAttachmentIsAnAnswerByExisting() {
        // A location coordinate has no `ids`, and it is an answer. Only the attachment wrapper
        // is judged by its contents.
        assertThat(FormDataValidationSupport.isAnswered(Map.of("lat", 35.7, "lng", 51.4))).isTrue();
    }

    @Test
    void answeredOnlyDropsTheUnansweredKeysAndKeepsTheRest() {
        Map<String, Object> values = new java.util.LinkedHashMap<>();
        values.put("Bar", "7");
        values.put("Status", "");
        values.put("Note", "   ");
        values.put("Depth", 0);
        values.put("Pic", Map.of("type", "attachment", "ids", List.of()));

        assertThat(FormDataValidationSupport.answeredOnly(values))
                .containsExactly(java.util.Map.entry("Bar", "7"), java.util.Map.entry("Depth", 0));
    }

    @Test
    void answeredOnlyLeavesAnUntouchedEntryEmptyRatherThanKeyed() {
        // The invariant both write paths now hold, and the one V4 repairs in existing rows: an
        // asset nobody filled stores {}, so "the device holds nothing for this asset" stays a
        // question anyone can answer.
        Map<String, Object> blanks = new java.util.LinkedHashMap<>();
        blanks.put("Bar", "");
        blanks.put("Status", "");

        assertThat(FormDataValidationSupport.answeredOnly(blanks)).isEmpty();
    }

    @Test
    void answeredOnlyPassesNullThroughRatherThanInventingAMap() {
        // A null formData means "the client said nothing about this entry", which the merge
        // treats differently from "the client says this entry is empty". Turning one into the
        // other here would make a payload that omits entries start clearing them.
        assertThat(FormDataValidationSupport.answeredOnly(null)).isNull();
    }

    @Test
    void hasMeaningfulFormDataAgreesWithIsAnswered() {
        // One rule, asked two ways. They used to be two implementations, and the drift between
        // them is the whole reason this file now pins both.
        Map<String, Object> onlyBlanks = new java.util.LinkedHashMap<>();
        onlyBlanks.put("Bar", "");
        onlyBlanks.put("Pic", Map.of("type", "attachment", "ids", List.of()));

        assertThat(FormDataValidationSupport.hasMeaningfulFormData(onlyBlanks)).isFalse();
        assertThat(FormDataValidationSupport.hasMeaningfulFormData(Map.of("Bar", 0))).isTrue();
    }

    @Test
    void datetimeMustHoldAUsableInstantAndIsCanonicalisedOnRetain() {
        FieldDefinition when = new FieldDefinition();
        when.setKey("occurred_at");
        when.setLabel("زمان وقوع");
        when.setDataType("datetime");
        when.setRequired(true);

        assertThat(FormDataValidationSupport.validate(
                Map.of("occurred_at", "not-a-date"), List.of(when)))
                .extracting(FormDataValidationSupport.ValidationIssue::message)
                .anyMatch(m -> m.contains("datetime"));

        long epoch = 1_732_420_200_000L;
        assertThat(FormDataValidationSupport.validate(
                Map.of("occurred_at", epoch), List.of(when))).isEmpty();

        Map<String, Object> retained = FormDataValidationSupport.retainKnownKeys(
                Map.of("occurred_at", "2024-11-24T07:30"), List.of(when));
        assertThat(retained.get("occurred_at"))
                .isInstanceOf(Map.class)
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsEntry("type", "datetime")
                .containsKey("epochMs");
    }

    @Test
    void assetAnswerMustNameEquipmentAndAnUnreadableShapeIsNotBlank() {
        FieldDefinition pump = new FieldDefinition();
        pump.setKey("pump");
        pump.setDataType("asset");
        pump.setRequired(true);

        assertThat(FormDataValidationSupport.validate(Map.of("pump", Boolean.TRUE), List.of(pump)))
                .extracting(FormDataValidationSupport.ValidationIssue::message)
                .anyMatch(message -> message.contains("one piece of equipment"));

        assertThat(FormDataValidationSupport.validate(
                Map.of("pump", Map.of("code", "P-1")), List.of(pump))).isEmpty();
    }

    // Roadmap §62 (2026-12-12): a text answer used to be checked for presence only, so one answer
    // of form_data could hold megabytes or an object, read again by every bundle and report.
    @Test
    void aFreeTextAnswerIsOneScalarOfAtMostTheCeiling() {
        FieldDefinition note = numberField("note", false, null);
        note.setDataType("text");
        FieldDefinition remark = numberField("remark", false, null);
        remark.setDataType("textarea");
        String atLimit = "ب".repeat(FormDataValidationSupport.MAX_FREE_TEXT_LENGTH);

        assertThat(FormDataValidationSupport.validate(Map.of("note", atLimit, "remark", atLimit),
                List.of(note, remark))).isEmpty();
        // A number or boolean an older client sent as text is still one scalar.
        assertThat(FormDataValidationSupport.validate(Map.of("note", 42, "remark", true),
                List.of(note, remark))).isEmpty();

        var tooLong = FormDataValidationSupport.validate(Map.of("remark", atLimit + "ب"), List.of(remark));
        assertThat(tooLong).singleElement().satisfies(issue ->
                assertThat(issue.message()).isEqualTo("must be at most 8000 characters"));

        assertThat(FormDataValidationSupport.validate(Map.of("note", Map.of("x", "y")), List.of(note)))
                .singleElement().satisfies(issue -> assertThat(issue.message()).isEqualTo("must be plain text"));
        assertThat(FormDataValidationSupport.validate(Map.of("note", List.of("a", "b")), List.of(note)))
                .singleElement().satisfies(issue -> assertThat(issue.message()).isEqualTo("must be plain text"));
    }

    @Test
    void theCeilingCountsCharactersNotUtf16Units() {
        FieldDefinition note = numberField("note", false, null);
        note.setDataType("text");
        // One code point outside the BMP is two UTF-16 units; 8,000 of them are still 8,000 characters.
        String emoji = new String(Character.toChars(0x1F600)).repeat(FormDataValidationSupport.MAX_FREE_TEXT_LENGTH);

        assertThat(FormDataValidationSupport.validate(Map.of("note", emoji), List.of(note))).isEmpty();
    }

    @Test
    void aTypeWithNoCheckOfItsOwnStillCannotCarryAnUnboundedString() {
        FieldDefinition legacy = numberField("when", false, null);
        legacy.setDataType("date");

        assertThat(FormDataValidationSupport.validate(Map.of("when", "1405/09/21"), List.of(legacy))).isEmpty();
        assertThat(FormDataValidationSupport.validate(
                Map.of("when", "x".repeat(FormDataValidationSupport.MAX_FREE_TEXT_LENGTH + 1)), List.of(legacy)))
                .singleElement().satisfies(issue ->
                        assertThat(issue.message()).isEqualTo("must be at most 8000 characters"));
    }

    @Test
    void aLineCellOfTextHasTheSameCeiling() {
        Map<String, Object> definition = LineGroups.definition("FREE", null, 0, 5, List.of(
                Map.of("key", "note", "label", "توضیح", "dataType", "textarea",
                        "required", false, "followsParameter", false, "validation", Map.of())));
        FieldDefinition group = new FieldDefinition();
        group.setKey("obs");
        group.setLabel("مشاهدات");
        group.setDataType(LineGroups.TYPE);
        group.setValidation(definition);
        String tooLong = "ب".repeat(FormDataValidationSupport.MAX_FREE_TEXT_LENGTH + 1);

        assertThat(FormDataValidationSupport.validate(
                Map.of("obs", List.of(Map.of("note", "نشتی"))), List.of(group))).isEmpty();
        assertThat(FormDataValidationSupport.validate(
                Map.of("obs", List.of(Map.of("note", tooLong))), List.of(group)))
                .singleElement().satisfies(issue ->
                        assertThat(issue.message()).contains("must be at most 8000 characters"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "NaN", "Infinity", "-Infinity", "1d", "1f", "0x1p3", "1e999999999", "1e-999999999", "1e400", "12,5"})
    @org.junit.jupiter.api.DisplayName("R-60: what only Java reads as a number is not a reading")
    void refusesWhatIsNotADecimalNumber(String typed) {
        assertThat(FormDataValidationSupport.validateFilledEntry(
                Map.of("temp", typed), List.of(numberField("temp", true, null)))).hasSize(1);
    }

    @Test
    void refusesANumberTooLargeToBeOne() {
        assertThat(FormDataValidationSupport.validateFilledEntry(
                Map.of("temp", Double.POSITIVE_INFINITY), List.of(numberField("temp", true, null)))).hasSize(1);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"0", "-12.5", "+3", ".5", "12.", "1.5e3", "1E-7", " 42 ", "007"})
    void keepsEverySpellingAKeyboardOrJsonWrites(String typed) {
        assertThat(FormDataValidationSupport.validateFilledEntry(
                Map.of("temp", typed), List.of(numberField("temp", true, null)))).isEmpty();
    }

    @Test
    @org.junit.jupiter.api.DisplayName("R-60: a huge exponent is never written out in full")
    void aHugeExponentIsNotExpanded() {
        for (String text : List.of("1e999999999", "1e-999999999")) {
            assertThat(DecimalText.parse(text)).isNull();
        }
        assertThat(DecimalText.parse(12.5)).isEqualByComparingTo("12.5");
        assertThat(DecimalText.parse(true)).isNull();
    }
}
