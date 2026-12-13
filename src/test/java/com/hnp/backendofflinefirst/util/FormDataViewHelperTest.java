package com.hnp.backendofflinefirst.util;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.domain.AttachmentKind;
import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.service.AssetFieldQueryService;
import com.hnp.backendofflinefirst.service.AssetFieldQueryService.ClassParameter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FormDataViewHelperTest {

    FormDataViewHelper helper;

    @BeforeEach
    void setUp() {
        // The label service, the date formatter and the verifier are read only by a signature row (roadmap §32).
        helper = new FormDataViewHelper(new ObjectMapper(), null, null, null, null);
    }

    @Test
    void aSavedParameterRowShowsTheAssetBandEvenWhenTheSaveDidNotStampIt() {
        AssetFieldQueryService query = mock(AssetFieldQueryService.class);
        when(query.parametersOfAsset(2541L)).thenReturn(List.of(new ClassParameter(
                "Discharge-Pressure", "Discharge-Pressure", "number", "Barge",
                Map.of("warning", Map.of("max", 27.7)))));
        FormDataViewHelper view = new FormDataViewHelper(new ObjectMapper(), null, null, null, query);

        FieldDefinition group = new FieldDefinition();
        group.setKey("asset-params");
        group.setLabel("پارامترها");
        group.setDataType("lines");
        group.setValidation(LineGroups.definition(
                "ASSET_PARAMETERS", "Asset", 0, 20, List.<Map<String, Object>>of()));

        Map<String, Object> formData = new LinkedHashMap<>();
        formData.put("Asset", Map.of("assetId", 2541));
        formData.put("asset-params", List.of(Map.of(
                "rowId", "a",
                "parameterKey", "Discharge-Pressure",
                "parameterLabel", "Discharge-Pressure",
                "parameterUnit", "Barge",
                "parameterValue", 101)));

        FormDataViewHelper.FormFieldRow row = view.rows(formData, List.of(group)).get(1);
        assertThat(row.lines()).singleElement().satisfies(line -> {
            assertThat(line.parameter()).isEqualTo("Discharge-Pressure");
            assertThat(line.value()).isEqualTo("101");
            assertThat(line.unit()).isEqualTo("Barge");
            assertThat(line.band()).contains("27.7");
            assertThat(line.tone()).isEqualTo("warning");
        });
    }

    @Test
    void aPhotoOnAParameterRowIsAThumbnailNotTheStoredIdObject() {
        FieldDefinition group = new FieldDefinition();
        group.setKey("asset-params");
        group.setLabel("پارامترها");
        group.setDataType("lines");
        group.setValidation(LineGroups.definition(
                "ASSET_PARAMETERS", "Asset", 0, 20, List.of(Map.of(
                        "key", "photo", "label", "تصویر", "dataType", "image"))));

        String id = "a98684be-9eea-480a-b38f-225fe6180406";
        Map<String, Object> formData = new LinkedHashMap<>();
        formData.put("Asset", Map.of("assetId", 9));
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("rowId", "a");
        line.put("parameterKey", "NDE-Seal-Pressure");
        line.put("parameterLabel", "NDE-Seal-Pressure");
        line.put("parameterUnit", "Bar");
        line.put("parameterValue", 87);
        line.put("parameterBand", "هشدار: ≤ 70");
        line.put("parameterSeverity", "WARNING");
        line.put("photo", Map.of("type", "attachment", "ids", List.of(id)));
        formData.put("asset-params", List.of(line));

        FormDataViewHelper.FormFieldRow row = helper.rows(
                formData, List.of(group), Map.of(id, attachment(id, AttachmentKind.IMAGE, 1200, null))).get(1);

        assertThat(row.lines()).singleElement().satisfies(reading -> {
            assertThat(reading.value()).isEqualTo("87");
            assertThat(reading.note()).doesNotContain("ids=");
            assertThat(reading.attachments()).extracting(FormDataViewHelper.AttachmentView::id).containsExactly(id);
            assertThat(reading.attachments().getFirst().isImage()).isTrue();
        });
    }

    @Test
    void rowsIncludeValidationMessageForOutOfRangeNumber() {
        FieldDefinition fd = new FieldDefinition();
        fd.setKey("temp");
        fd.setLabel("دما");
        fd.setDataType("number");
        fd.setUnit("°C");
        fd.setValidation(FieldValidationSupport.build("number", null, 20.0, 80.0, 10.0, 90.0, null, null));

        Map<String, Object> formData = Map.of("temp", 95);
        FormDataViewHelper.FormFieldRow row = helper.rows(formData, List.of(fd)).getFirst();

        assertThat(row.value()).isEqualTo("95");
        assertThat(row.validationMessage()).isEqualTo("خارج از بازه خطر است.");
        assertThat(row.validationAlertClass()).isEqualTo("text-danger");
    }

    @Test
    @DisplayName("a chosen option is reported as an option, not as a value outside a range")
    void aChoiceRowIsWordedForAChoice() {
        FieldDefinition fd = choiceField("Idle", "OF");

        FormDataViewHelper.FormFieldRow danger =
                helper.rows(Map.of("state", "OF"), List.of(fd)).getFirst();
        FormDataViewHelper.FormFieldRow warning =
                helper.rows(Map.of("state", "Idle"), List.of(fd)).getFirst();

        // The numeric sentence describes a range this field does not have and never had, so it
        // told an operator that «OF» was «خارج از بازه خطر».
        assertThat(danger.validationMessage()).isEqualTo("این گزینه خطر محسوب می‌شود.");
        assertThat(danger.validationAlertClass()).isEqualTo("text-danger");
        assertThat(warning.validationMessage()).isEqualTo("این گزینه هشدار محسوب می‌شود.");
        assertThat(warning.validationMessage()).doesNotContain("بازه");
    }

    @Test
    @DisplayName("an unmarked option is reported as nothing at all")
    void anUnmarkedChoiceCarriesNoMessage() {
        FormDataViewHelper.FormFieldRow row =
                helper.rows(Map.of("state", "ON"), List.of(choiceField("Idle", "OF"))).getFirst();

        assertThat(row.validationMessage()).isNull();
        assertThat(row.validationAlertClass()).isNull();
    }

    @Test
    @DisplayName("a multiselect is reported by its worst chosen option")
    void aMultiselectRowTakesItsWorstChoice() {
        FieldDefinition fd = new FieldDefinition();
        fd.setKey("state");
        fd.setLabel("وضعیت");
        fd.setDataType("multiselect");
        fd.setValidation(FieldValidationSupport.build(
                "multiselect", "OF,ON,Idle", null, null, null, null, "Idle", "OF"));

        FormDataViewHelper.FormFieldRow row =
                helper.rows(Map.of("state", List.of("ON", "Idle", "OF")), List.of(fd)).getFirst();

        assertThat(row.validationMessage()).isEqualTo("این گزینه خطر محسوب می‌شود.");
    }

    private static FieldDefinition choiceField(String warn, String danger) {
        FieldDefinition fd = new FieldDefinition();
        fd.setKey("state");
        fd.setLabel("وضعیت");
        fd.setDataType("select");
        fd.setValidation(FieldValidationSupport.build(
                "select", "OF,ON,Idle", null, null, null, null, warn, danger));
        return fd;
    }

    @Test
    void rowsOmitValidationWhenValueIsInRange() {
        FieldDefinition fd = new FieldDefinition();
        fd.setKey("temp");
        fd.setLabel("دما");
        fd.setDataType("number");
        fd.setValidation(FieldValidationSupport.build("number", null, 20.0, 80.0, 10.0, 90.0, null, null));

        FormDataViewHelper.FormFieldRow row = helper.rows(Map.of("temp", 50), List.of(fd)).getFirst();

        assertThat(row.validationMessage()).isNull();
    }

    @Test
    @DisplayName("a field with frozen bands carries the popover text for the info mark (§50)")
    void aBandedFieldCarriesBandSummary() {
        FieldDefinition fd = new FieldDefinition();
        fd.setKey("temp");
        fd.setLabel("دما");
        fd.setDataType("number");
        fd.setUnit("°C");
        fd.setValidation(FieldValidationSupport.build("number", null, 20.0, 80.0, 10.0, 90.0, null, null));

        FormDataViewHelper.FormFieldRow row = helper.rows(Map.of("temp", 50), List.of(fd)).getFirst();

        assertThat(row.hasBandSummary()).isTrue();
        assertThat(row.bandSummary())
                .contains("محدوده‌ی مجاز (هشدار): 20 تا 80")
                .contains("محدوده‌ی خطر: 10 تا 90")
                .contains("واحد: °C");
    }

    @Test
    @DisplayName("a field with no thresholds carries no band mark (§50)")
    void aFieldWithoutBandsCarriesNoBandSummary() {
        FieldDefinition fd = new FieldDefinition();
        fd.setKey("note");
        fd.setLabel("یادداشت");
        fd.setDataType("text");

        FormDataViewHelper.FormFieldRow row = helper.rows(Map.of("note", "ok"), List.of(fd)).getFirst();

        assertThat(row.hasBandSummary()).isFalse();
        assertThat(row.bandSummary()).isNull();
    }

    @Test
    void rendersAMultiselectAsAReadableListNotJavasArrayToString() {
        FieldDefinition fd = new FieldDefinition();
        fd.setKey("Status");
        fd.setLabel("وضعیت ها");
        fd.setDataType("multiselect");

        FormDataViewHelper.FormFieldRow row =
                helper.rows(Map.of("Status", List.of("on", "IDLE")), List.of(fd)).getFirst();

        // "[on, IDLE]" is Java talking to itself, not something to show an operator.
        assertThat(row.value()).isEqualTo("on، IDLE");
        assertThat(row.isEmpty()).isFalse();
    }

    /**
     * A note that opens with an English word is still a Persian note, and the row says so — the
     * template's {@code <bdi>} would otherwise follow the first strong character and lay the
     * sentence out backwards. A Latin-only value carries no direction and stays with the
     * browser's default.
     */
    @Test
    void aTextRowKnowsWhichWayItReads() {
        FieldDefinition fd = new FieldDefinition();
        fd.setKey("Description");
        fd.setLabel("توضیحات");
        fd.setDataType("textarea");

        FormDataViewHelper.FormFieldRow persian =
                helper.rows(Map.of("Description", "Tgdd پمپ ۱۲ خرابه"), List.of(fd)).getFirst();
        FormDataViewHelper.FormFieldRow latin =
                helper.rows(Map.of("Description", "Pump checked."), List.of(fd)).getFirst();
        FormDataViewHelper.FormFieldRow unanswered =
                helper.allRows(Map.of(), List.of(fd), Map.of()).getFirst();

        assertThat(persian.valueDir()).isEqualTo("rtl");
        assertThat(latin.valueDir()).isNull();
        assertThat(unanswered.valueDir()).isNull();
    }

    @Test
    void treatsAMultiselectWithNothingSelectedAsAnUnfilledRow() {
        FieldDefinition fd = new FieldDefinition();
        fd.setKey("Status");
        fd.setLabel("وضعیت ها");
        fd.setDataType("multiselect");

        FormDataViewHelper.FormFieldRow row =
                helper.rows(Map.of("Status", List.of()), List.of(fd)).getFirst();

        // Otherwise it would render as "[]", which reads like a value rather than a gap.
        assertThat(row.isEmpty()).isTrue();
    }

    // -----------------------------------------------------------------------
    // allRows — every parameter the class defines, answered or not
    //
    // `form_data` holds only the fields somebody actually answered (V3), which is what makes
    // `max_severity IS NOT NULL` an exact has-a-reading test and what stops one supervisor save
    // writing blanks onto forty entries. The cost is that a display built on its keys can only
    // show what was filled: an asset with three of seven parameters recorded rendered three rows,
    // and the four that were skipped looked exactly like parameters the class does not have.
    // -----------------------------------------------------------------------

    private static FieldDefinition def(String key, String label, String dataType, int order) {
        FieldDefinition fd = new FieldDefinition();
        fd.setKey(key);
        fd.setLabel(label);
        fd.setDataType(dataType);
        fd.setOrder(order);
        return fd;
    }

    @Test
    void allRowsListsEveryParameterIncludingTheOnesNobodyAnswered() {
        List<FieldDefinition> defs = List.of(
                def("temp", "دما", "number", 1),
                def("bar", "فشار", "number", 2),
                def("note", "توضیح", "text", 3));

        List<FormDataViewHelper.FormFieldRow> rows =
                helper.allRows(Map.of("temp", 42), defs, Map.of());

        assertThat(rows).extracting(FormDataViewHelper.FormFieldRow::label)
                .containsExactly("دما", "فشار", "توضیح");
        assertThat(rows.get(0).isEmpty()).isFalse();
        // These two are the whole point: present, labelled, and visibly unanswered.
        assertThat(rows.get(1).isEmpty()).isTrue();
        assertThat(rows.get(2).isEmpty()).isTrue();
    }

    @Test
    void allRowsFollowsTheSchemaOrderRatherThanTheJsonKeyOrder() {
        // The class defines the order an operator fills them in; a JSONB map does not preserve
        // anything meaningful. Reading a 7-parameter asset is much harder if the rows move.
        List<FieldDefinition> defs = List.of(
                def("temp", "دما", "number", 1),
                def("bar", "فشار", "number", 2));

        Map<String, Object> formData = new LinkedHashMap<>();
        formData.put("bar", 3);
        formData.put("temp", 42);

        assertThat(helper.allRows(formData, defs, Map.of()))
                .extracting(FormDataViewHelper.FormFieldRow::label)
                .containsExactly("دما", "فشار");
    }

    @Test
    void allRowsStillShowsAReadingWhoseFieldTheClassNoLongerDefines() {
        // A sheet generated before `retainKnownKeys`, or one whose class lost a field afterwards
        // (roadmap.md §5), can hold a reading with no definition. Dropping it because the schema
        // moved on would quietly delete a measurement from the record.
        List<FieldDefinition> defs = List.of(def("temp", "دما", "number", 1));

        List<FormDataViewHelper.FormFieldRow> rows =
                helper.allRows(Map.of("temp", 42, "retired", "7"), defs, Map.of());

        assertThat(rows).extracting(FormDataViewHelper.FormFieldRow::label)
                .containsExactly("دما", "retired");
        assertThat(rows.get(1).value()).isEqualTo("7");
    }

    @Test
    void allRowsRendersAnEntirelyUnfilledAssetRatherThanNothingAtAll() {
        // `rows` returns an empty list for empty form data and the page shows a bare dash, so an
        // untouched asset gave no clue what it was supposed to carry.
        List<FieldDefinition> defs = List.of(
                def("temp", "دما", "number", 1),
                def("bar", "فشار", "number", 2));

        assertThat(helper.rows(Map.of(), defs, Map.of())).isEmpty();
        assertThat(helper.allRows(Map.of(), defs, Map.of()))
                .hasSize(2)
                .allMatch(FormDataViewHelper.FormFieldRow::isEmpty);
    }

    @Test
    void allRowsDoesNotColourAnUnansweredNumberAsOutOfRange() {
        // A band cannot be breached by an absent reading. Evaluating null would have painted
        // every unfilled row red on a class whose minimum is above zero.
        FieldDefinition fd = def("temp", "دما", "number", 1);
        fd.setValidation(FieldValidationSupport.build("number", null, 20.0, 80.0, 10.0, 90.0, null, null));

        FormDataViewHelper.FormFieldRow row = helper.allRows(Map.of(), List.of(fd), Map.of()).getFirst();

        assertThat(row.isEmpty()).isTrue();
        assertThat(row.validationMessage()).isNull();
        assertThat(row.validationAlertClass()).isNull();
    }

    @Test
    void allRowsKeepsTheValidationVerdictForAnAnsweredNumber() {
        FieldDefinition fd = def("temp", "دما", "number", 1);
        fd.setUnit("°C");
        fd.setValidation(FieldValidationSupport.build("number", null, 20.0, 80.0, 10.0, 90.0, null, null));

        FormDataViewHelper.FormFieldRow row =
                helper.allRows(Map.of("temp", 95), List.of(fd), Map.of()).getFirst();

        assertThat(row.value()).isEqualTo("95");
        assertThat(row.validationAlertClass()).isEqualTo("text-danger");
    }

    @Test
    void allRowsShowsAnUnansweredMediaFieldAsEmptyRatherThanAsAnAttachment() {
        FieldDefinition fd = def("photo", "عکس", "image", 1);

        FormDataViewHelper.FormFieldRow row =
                helper.allRows(Map.of(), List.of(fd), Map.of()).getFirst();

        assertThat(row.hasAttachments()).isFalse();
        assertThat(row.isEmpty()).isTrue();
    }

    @Test
    void allRowsFallsBackToTheDataWhenTheSheetCarriesNoSchema() {
        // A sheet with no field definitions resolvable at all — there is nothing to enumerate,
        // so the honest thing is what `rows` already does rather than an empty table.
        assertThat(helper.allRows(Map.of("temp", 42), List.of(), Map.of()))
                .extracting(FormDataViewHelper.FormFieldRow::value)
                .containsExactly("42");
        assertThat(helper.allRows(Map.of("temp", 42), null, Map.of()))
                .hasSize(1);
    }

    @Test
    void rowsIsUnchangedAndStillListsOnlyWhatWasAnswered() {
        // The voided-submission page shows what one refused payload literally contained; padding
        // it with rows that payload never carried would misrepresent it. Pinned so the two
        // methods cannot quietly converge.
        List<FieldDefinition> defs = List.of(
                def("temp", "دما", "number", 1),
                def("bar", "فشار", "number", 2));

        assertThat(helper.rows(Map.of("temp", 42), defs, Map.of()))
                .extracting(FormDataViewHelper.FormFieldRow::label)
                .containsExactly("دما");
    }

    // ---------------------------------------------------------------- revisionRows

    private static FieldDefinition mediaDef(String key, String label, String dataType) {
        FieldDefinition fd = def(key, label, dataType, 1);
        return fd;
    }

    private static Attachment attachment(String id, AttachmentKind kind, long size, Long durationMs) {
        Attachment a = new Attachment();
        a.setId(id);
        a.setKind(kind);
        a.setSizeBytes(size);
        a.setDurationMs(durationMs);
        return a;
    }

    private static Map<String, Object> snapshotMeta(String kind, long size, Long durationMs) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("kind", kind);
        meta.put("mimeType", "audio/webm");
        meta.put("sizeBytes", size);
        meta.put("durationMs", durationMs);
        return meta;
    }

    /**
     * The whole point of the snapshot. The attachment row is gone — deleted along with the value
     * that referenced it — and without the snapshot the panel could only say «در دسترس نیست»,
     * which reads identically to storage having lost the file.
     */
    @Test
    void revisionRowsDescribeAnAttachmentWhoseRowIsGone() {
        List<FieldDefinition> defs = List.of(mediaDef("voice", "یادداشت صوتی", "audio"));
        Map<String, Object> formData = Map.of("voice", List.of("att-1"));

        FormDataViewHelper.FormFieldRow row = helper.revisionRows(
                formData, defs, Map.of(),
                Map.of("att-1", snapshotMeta("AUDIO", 40960, 20000L))).getFirst();

        assertThat(row.attachments()).hasSize(1);
        FormDataViewHelper.AttachmentView att = row.attachments().getFirst();
        assertThat(att.removed()).isTrue();
        assertThat(att.missing()).isFalse();
        assertThat(att.isAudio()).isTrue();
        // 40 KB · 0:20 — the two facts that make "a voice note was removed" actionable.
        assertThat(att.captionLabel()).isEqualTo("40 KB · 0:20");
    }

    /**
     * An id in the snapshot whose attachment still exists is NOT removed. The correction merely
     * detached it from the field; the bytes are streamable, and a live thumbnail beats a
     * description of one.
     */
    @Test
    void revisionRowsPreferTheLiveAttachmentOverTheSnapshot() {
        List<FieldDefinition> defs = List.of(mediaDef("photo", "عکس", "image"));
        Map<String, Object> formData = Map.of("photo", List.of("att-1"));
        Map<String, Attachment> live = Map.of("att-1", attachment("att-1", AttachmentKind.IMAGE, 2048, null));

        FormDataViewHelper.AttachmentView att = helper.revisionRows(
                formData, defs, live,
                Map.of("att-1", snapshotMeta("AUDIO", 999999, 60000L)))
                .getFirst().attachments().getFirst();

        assertThat(att.removed()).isFalse();
        assertThat(att.missing()).isFalse();
        assertThat(att.isImage()).isTrue();
        assertThat(att.sizeLabel()).isEqualTo("2 KB");
    }

    /**
     * No snapshot at all — a revision written before the column existed. It must degrade to the
     * old behaviour rather than claim the file was deliberately removed, because nothing here
     * knows that.
     */
    @Test
    void revisionRowsWithoutASnapshotStillReportAMissingAttachment() {
        List<FieldDefinition> defs = List.of(mediaDef("photo", "عکس", "image"));
        Map<String, Object> formData = Map.of("photo", List.of("att-gone"));

        FormDataViewHelper.AttachmentView att = helper.revisionRows(formData, defs, Map.of(), null)
                .getFirst().attachments().getFirst();

        assertThat(att.missing()).isTrue();
        assertThat(att.removed()).isFalse();
    }

    /** A snapshot entry with nothing in it must not blow up the history panel. */
    @Test
    void revisionRowsSurviveAnEmptyOrUnknownSnapshotEntry() {
        List<FieldDefinition> defs = List.of(mediaDef("photo", "عکس", "image"));
        Map<String, Object> formData = Map.of("photo", List.of("att-1", "att-2"));
        Map<String, Map<String, Object>> snapshot = new LinkedHashMap<>();
        snapshot.put("att-1", Map.of());
        Map<String, Object> weird = new LinkedHashMap<>();
        weird.put("kind", "HOLOGRAM");
        snapshot.put("att-2", weird);

        List<FormDataViewHelper.AttachmentView> atts =
                helper.revisionRows(formData, defs, Map.of(), snapshot).getFirst().attachments();

        assertThat(atts).hasSize(2);
        assertThat(atts).allMatch(FormDataViewHelper.AttachmentView::removed);
        assertThat(atts).noneMatch(FormDataViewHelper.AttachmentView::missing);
        assertThat(atts.getFirst().captionLabel()).isEmpty();
    }

    /**
     * revisionRows enumerates the schema like allRows, so a parameter the superseded value never
     * carried still appears as «ثبت نشده» — a correction that ADDED a reading is exactly as
     * interesting as one that changed it.
     */
    @Test
    void revisionRowsEnumerateTheSchemaLikeAllRows() {
        List<FieldDefinition> defs = List.of(
                def("temp", "دما", "number", 1),
                def("bar", "فشار", "number", 2));

        List<FormDataViewHelper.FormFieldRow> rows =
                helper.revisionRows(Map.of("temp", 42), defs, Map.of(), null);

        assertThat(rows).extracting(FormDataViewHelper.FormFieldRow::label)
                .containsExactly("دما", "فشار");
        assertThat(rows.get(1).isEmpty()).isTrue();
    }

    @Test
    void hasMeaningfulDataDetectsFilledAndBlankEntries() {
        assertThat(helper.hasMeaningfulData(Map.of("temp", 42))).isTrue();
        assertThat(helper.hasMeaningfulData(Map.of("note", "ok"))).isTrue();
        assertThat(helper.hasMeaningfulData(Map.of())).isFalse();
        assertThat(helper.hasMeaningfulData(null)).isFalse();
        assertThat(helper.hasMeaningfulData(Map.of("temp", "", "note", "  "))).isFalse();
    }

    // -- a rate-of-change breach (sheet 406, 2026-12-13) ----------------------------------------

    @Test
    @DisplayName("a reading stored with cause RATE is coloured as a danger and says it jumped")
    void aRateJumpMarksItsParameterEvenInsideTheBand() {
        List<FieldDefinition> defs = List.of(def("temp", "دما", "number", 1), def("bar", "فشار", "number", 2));

        List<FormDataViewHelper.FormFieldRow> rows = helper.allRows(Map.of("temp", 80, "bar", 3), defs, Map.of(),
                1L, null, Map.of("temp", "RATE"));

        assertThat(rows.get(0).validationAlertClass()).isEqualTo("text-danger");
        assertThat(rows.get(0).validationMessage()).isEqualTo(FormDataViewHelper.RATE_BREACH_MESSAGE);
        assertThat(rows.get(1).validationAlertClass())
                .as("only the parameter the stored verdict names")
                .isNull();
    }

    @Test
    @DisplayName("a band breach and a jump together name both rules")
    void aBandAndAJumpTogetherNameBoth() {
        FieldDefinition temp = def("temp", "دما", "number", 1);
        temp.setValidation(new LinkedHashMap<>(Map.of(FieldValidationSupport.KEY_WARNING, Map.of("min", 0, "max", 50))));

        FormDataViewHelper.FormFieldRow row = helper.allRows(Map.of("temp", 80), List.of(temp), Map.of(),
                1L, null, Map.of("temp", "BAND_WARNING_AND_RATE")).get(0);

        assertThat(row.validationAlertClass()).isEqualTo("text-danger");
        assertThat(row.validationMessage()).contains("هشدار").contains(FormDataViewHelper.RATE_BREACH_MESSAGE);
    }

    @Test
    @DisplayName("a band-only cause, an unknown code and an unanswered key change nothing")
    void onlyARateCauseChangesTheRow() {
        List<FieldDefinition> defs = List.of(def("temp", "دما", "number", 1), def("bar", "فشار", "number", 2));

        List<FormDataViewHelper.FormFieldRow> rows = helper.allRows(Map.of("temp", 80), defs, Map.of(),
                1L, null, Map.of("temp", "BAND_DANGER", "bar", "RATE"));

        assertThat(rows.get(0).validationAlertClass()).isNull();
        assertThat(rows.get(1).isEmpty()).isTrue();
        assertThat(rows.get(1).validationAlertClass())
                .as("an unanswered parameter is never coloured, whatever a stale cause says")
                .isNull();
        assertThat(helper.allRows(Map.of("temp", 80), defs, Map.of(), 1L, null, Map.of("temp", "NONSENSE"))
                .get(0).validationAlertClass()).isNull();
        assertThat(helper.allRows(Map.of("temp", 80), defs, Map.of(), 1L, null, null)
                .get(0).validationAlertClass()).isNull();
    }
}
