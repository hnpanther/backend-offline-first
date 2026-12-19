package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The pure rules behind a looked-up form (V74): numbers, the stored profile, the approval policy. */
class FormVerificationRulesTest {

    @Test
    void aNumberIsFoldedTheSameWayWhereverItIsTypedOrScanned() {
        assertThat(VerificationNumbers.key("HW-1403/0012")).isEqualTo("HW14030012");
        assertThat(VerificationNumbers.key(" hw 1403.0012 ")).isEqualTo("HW14030012");
        assertThat(VerificationNumbers.key("hw-۱۴۰۳/۰۰۱۲")).as("Persian digits").isEqualTo("HW14030012");
        assertThat(VerificationNumbers.key("٤٢")).as("Arabic-Indic digits").isEqualTo("42");
        assertThat(VerificationNumbers.key("پ‌-12")).as("a zero-width joiner").isEqualTo("پ12");
        assertThat(VerificationNumbers.key("كي-1")).as("Arabic kaf and yeh").isEqualTo("کی1");
        assertThat(VerificationNumbers.key("HW#12")).as("refused, never stripped").isNull();
        assertThat(VerificationNumbers.key("<script>")).isNull();
        assertThat(VerificationNumbers.key(" - / ")).isNull();
        assertThat(VerificationNumbers.key(null)).isNull();
        assertThat(VerificationNumbers.key("1".repeat(64))).hasSize(64);
        assertThat(VerificationNumbers.key("1".repeat(65))).isNull();
        assertThat(VerificationNumbers.display("  HW-12  ")).isEqualTo("HW-12");
        assertThat(VerificationNumbers.display("1-".repeat(40))).as("over the column: never cut").isNull();
    }

    @Test
    void aStoredProfileThatNoLongerMakesSenseIsNoProfile() {
        assertThat(FormVerificationProfile.parse(null)).isNull();
        assertThat(FormVerificationProfile.parse(Map.of("numberMode", "FIELD", "methods", List.of("TYPED")))).isNull();
        assertThat(FormVerificationProfile.parse(Map.of("numberMode", "FILING_ID", "methods", List.of("CAMERA")))).isNull();
        FormVerificationProfile parsed = FormVerificationProfile.parse(Map.of(
                "numberMode", "FILING_ID", "methods", List.of("qr", "TYPED", "QR"), "verifierUnitIds", List.of(3, "4")));
        assertThat(parsed.methods()).containsExactly(VerificationMethod.QR, VerificationMethod.TYPED);
        assertThat(parsed.afterExpiry()).isEqualTo(FormVerificationProfile.AfterExpiry.SHOW);
        assertThat(parsed.verifierUnitIds()).containsExactly(3L, 4L);
        assertThat(parsed.accepts(VerificationMethod.NFC)).isFalse();
        assertThat(FormVerificationProfile.parse(parsed.toStored())).isEqualTo(parsed);
    }

    @Test
    void buildRefusesWhatWouldMisleadAnOperator() {
        List<FieldDefinition> fields = List.of(field("no", "text"), field("from", "datetime"), field("to", "datetime"),
                field("photo", "image"), field("note", "textarea"));
        FormVerificationProfile ok = FormVerificationProfile.build("FIELD", "no", "from", "to", List.of("TYPED", "BARCODE"),
                List.of("note", "from"), VerificationStage.fromLines("شروع کار\n\nپایان کار\nشروع کار"), "HIDE", List.of(), fields);
        assertThat(ok.useActions()).containsExactly("شروع کار", "پایان کار");
        assertThat(ok.displayFields()).containsExactly("note", "from");
        assertThat(ok.afterExpiry()).isEqualTo(FormVerificationProfile.AfterExpiry.HIDE);

        assertThatThrownBy(() -> FormVerificationProfile.build("FIELD", "note", null, null, List.of("TYPED"),
                List.of(), null, null, List.of(), fields)).hasMessageContaining("متنی");
        assertThatThrownBy(() -> FormVerificationProfile.build("FIELD", "no", "to", "to", List.of("TYPED"),
                List.of(), null, null, List.of(), fields)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FormVerificationProfile.build("FIELD", "no", "no", null, List.of("TYPED"),
                List.of(), null, null, List.of(), fields)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FormVerificationProfile.build("FIELD", "no", null, null, List.of("TYPED"),
                List.of("photo"), null, null, List.of(), fields)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FormVerificationProfile.build("FILING_ID", null, null, null, List.of("TYPED"),
                List.of(), VerificationStage.fromLines("1\n2\n3\n4\n5\n6\n7\n8\n9"), null, List.of(), fields))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void whatCountsAsAcceptedFollowsTheFrozenPolicy() {
        FormSubmission filing = new FormSubmission();
        filing.setStatus(FormSubmissionStatus.SUBMITTED);
        assertThat(FormApprovalPolicy.accepted(filing)).as("before V74: OPTIONAL").isTrue();
        filing.setApprovalPolicy("NONE");
        assertThat(FormApprovalPolicy.accepted(filing)).isTrue();
        filing.setApprovalPolicy("REQUIRED");
        assertThat(FormApprovalPolicy.accepted(filing)).isFalse();
        assertThat(FormApprovalPolicy.awaitingApproval(filing)).isTrue();
        filing.setStatus(FormSubmissionStatus.APPROVED);
        assertThat(FormApprovalPolicy.accepted(filing)).isTrue();
        filing.setStatus(FormSubmissionStatus.VOIDED);
        assertThat(FormApprovalPolicy.accepted(filing)).isFalse();
        assertThatThrownBy(() -> FormApprovalPolicy.parseChoice("MAYBE")).isInstanceOf(IllegalArgumentException.class);
        assertThat(FormApprovalPolicy.of("garbage")).isEqualTo(FormApprovalPolicy.OPTIONAL);
    }

    private static FieldDefinition field(String key, String type) {
        FieldDefinition field = new FieldDefinition();
        field.setKey(key);
        field.setDataType(type);
        field.setLabel(key);
        return field;
    }
}
