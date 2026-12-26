package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.domain.NeedActionRequestState;
import com.hnp.backendofflinefirst.service.alarm.SignedWebhookPost;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.AnswerMapping;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.BodyMapping;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.BodyRow;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Choice;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.ChoiceAnswer;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.ConstantType;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.MappedValue;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Question;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.QuestionKind;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SendAs;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.ValueMap;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.ValueType;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.WhenEmpty;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.http.HttpHeaders;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The pure rules of an outbound button: what a body definition may say, how an answer is read, the cipher. */
class OutboundDefinitionTest {

    private static SignedWebhookPost.Response answer(boolean delivered, int status, String body) {
        return answer(delivered, status, body, Map.of());
    }

    private static SignedWebhookPost.Response answer(boolean delivered, int status, String body, Map<String, List<String>> headers) {
        return new SignedWebhookPost.Response(delivered, status, delivered ? null : "HTTP " + status,
                body.getBytes(StandardCharsets.UTF_8), false, HttpHeaders.of(headers, (a, b) -> true));
    }

    @Test
    void theAnswerTable() {
        AnswerMapping defaults = AnswerMapping.defaults();
        assertThat(NeedActionDelivery.read(answer(true, 200, "{\"externalId\":\"WO-1\"}"), defaults).state())
                .isEqualTo(NeedActionRequestState.ACCEPTED);
        assertThat(NeedActionDelivery.read(answer(true, 202, ""), defaults).state()).isEqualTo(NeedActionRequestState.SENT);
        assertThat(NeedActionDelivery.read(answer(true, 200, "not json"), defaults).state()).isEqualTo(NeedActionRequestState.SENT);
        assertThat(NeedActionDelivery.read(answer(false, 400, "{\"message\":\"bad\"}"), defaults))
                .extracting(NeedActionDelivery.Outcome::state, NeedActionDelivery.Outcome::externalMessage)
                .containsExactly(NeedActionRequestState.REJECTED, "bad");
        // A timeout, throttling and a server error are retried: no state yet.
        assertThat(NeedActionDelivery.read(answer(false, 408, ""), defaults).state()).isNull();
        assertThat(NeedActionDelivery.read(answer(false, 429, ""), defaults).state()).isNull();
        assertThat(NeedActionDelivery.read(answer(false, 500, ""), defaults).state()).isNull();
        // A number is one printable line and bounded; a container is not a number.
        assertThat(NeedActionDelivery.read(answer(true, 200, "{\"externalId\":\"A\\nB\"}"), defaults).externalId()).isEqualTo("A B");
        assertThat(NeedActionDelivery.read(answer(true, 200, "{\"externalId\":{\"x\":1}}"), defaults).state())
                .isEqualTo(NeedActionRequestState.SENT);
        assertThat(NeedActionDelivery.read(answer(true, 200, "{\"externalId\":\"" + "x".repeat(300) + "\"}"), defaults)
                .externalId()).hasSize(NeedActionDelivery.MAX_EXTERNAL_ID);
        // A success condition compares JSON values: the string "true" is not the boolean true.
        AnswerMapping strict = new AnswerMapping(null, null, null, "/ok", "true", null);
        assertThat(NeedActionDelivery.read(answer(true, 200, "{\"ok\":true}"), strict).state()).isEqualTo(NeedActionRequestState.SENT);
        assertThat(NeedActionDelivery.read(answer(true, 200, "{\"ok\":\"true\"}"), strict).state())
                .isEqualTo(NeedActionRequestState.REJECTED);
        // The Location header gives its last path segment.
        // Issue R-49: the number is shown on a page and exported, so it never comes from a header with a secret.
        for (String secret : List.of("Set-Cookie", "set-cookie", "Authorization", "WWW-Authenticate", "Proxy-Authenticate")) {
            assertThatThrownBy(() -> new AnswerMapping(null, null, null, null, null, secret))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(secret);
            // One saved before the rule still delivers, without that header.
            assertThat(AnswerMapping.parse("{\"externalId\":\"/no\",\"externalIdHeader\":\"" + secret + "\"}"))
                    .isEqualTo(new AnswerMapping("/no", null, null, null, null, null));
        }
        AnswerMapping located = new AnswerMapping(null, null, null, null, null, "Location");
        assertThat(NeedActionDelivery.read(answer(true, 201, "", Map.of("Location", List.of("https://cmms/wo/WO-9/"))), located)
                .externalId()).isEqualTo("WO-9");
    }

    @Test
    void aBodyDefinitionIsRefusedWhenItCouldNotBeBuilt() {
        assertThatThrownBy(() -> new BodyRow("a.b.c.d.e", "asset.code", null, null, null, null, WhenEmpty.OMIT, false, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BodyRow("a b", "asset.code", null, null, null, null, WhenEmpty.OMIT, false, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BodyRow("a", "asset.secret", null, null, null, null, WhenEmpty.OMIT, false, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BodyRow("a", "asset.code", ConstantType.TEXT, "x", null, null, WhenEmpty.OMIT, false, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BodyRow("n", null, ConstantType.NUMBER, " ", null, null, WhenEmpty.OMIT, false, null))
                .isInstanceOf(IllegalArgumentException.class);
        BodyRow code = new BodyRow("A.Code", "asset.code", null, null, null, null, WhenEmpty.OMIT, true, null);
        // Two rows writing one key, and a key that is both a value and an object, are both refused.
        assertThatThrownBy(() -> new BodyMapping(List.of(code, code), null)).isInstanceOf(IllegalArgumentException.class);
        BodyRow parent = new BodyRow("A", null, ConstantType.TEXT, "x", null, null, WhenEmpty.OMIT, false, null);
        assertThatThrownBy(() -> new BodyMapping(List.of(code, parent), null)).isInstanceOf(IllegalArgumentException.class);
        // A definition survives its own JSON.
        BodyMapping mapping = new BodyMapping(List.of(code,
                new BodyRow("A.Type", null, ConstantType.TEXT, "CM, urgent", null, null, WhenEmpty.OMIT, false, null)), "raw");
        assertThat(BodyMapping.parse(mapping.toJson())).isEqualTo(mapping);
    }

    @Test
    void anOptionSendsItsOwnTypedCode() {
        Question asText = choice(ValueType.TEXT, new Choice("کلاس ۱", "11"), new Choice("کلاس ۲", null));
        assertThat(asText.answerFor("کلاس ۱")).isEqualTo(new ChoiceAnswer("کلاس ۱", "11"));
        // No code of its own: the text itself is sent, as every option was before.
        assertThat(asText.answerFor("کلاس ۲").value()).isEqualTo("کلاس ۲");
        assertThat(asText.answerFor("11")).isNull();

        Question asNumber = choice(ValueType.NUMBER, new Choice("کلاس ۱", "۱۱"), new Choice("کلاس ۲", "11"), new Choice("سه", "1٫5"));
        assertThat(asNumber.answerFor("کلاس ۱").value()).isEqualTo(new BigDecimal("11"));
        assertThat(asNumber.answerFor("سه").value()).isEqualTo(new BigDecimal("1.5"));
        assertThat(choice(ValueType.BOOLEAN, new Choice("بله", "TRUE")).answerFor("بله").value()).isEqualTo(true);

        // Declared a number and not one: sent as the text it is, never refused (2026-12-22).
        assertThat(choice(ValueType.NUMBER, new Choice("کلاس ۱", "A1")).answerFor("کلاس ۱").value()).isEqualTo("A1");
        assertThat(choice(ValueType.NUMBER, new Choice("کلاس ۱", "")).answerFor("کلاس ۱").value()).isEqualTo("کلاس ۱");
        assertThat(choice(ValueType.NUMBER, new Choice("x", "1e999999999")).answerFor("x").value()).isEqualTo("1e999999999");
        // A true/false that is neither, an empty text, two options with one text.
        assertThatThrownBy(() -> choice(ValueType.BOOLEAN, new Choice("بله", "1"))).hasMessageContaining("true یا false");
        assertThatThrownBy(() -> choice(ValueType.TEXT, new Choice("", "11"))).hasMessageContaining("متن نمایشی");
        assertThatThrownBy(() -> choice(ValueType.TEXT, new Choice("الف", "1"), new Choice(" الف ", "2"))).hasMessageContaining("تکراری");
    }

    @Test
    void optionsSavedBeforeCodesExistedStillReadAndAreWrittenBackTheSame() throws Exception {
        String old = "[{\"key\":\"cls\",\"kind\":\"CHOICE\",\"label\":\"کلاس\",\"options\":[\"کلاس1\",\"کلاس2\"],"
                + "\"prefill\":\"NONE\",\"required\":true}]";
        List<Question> questions = OutboundActionDefinition.parseQuestions(old);
        assertThat(questions.getFirst().choices()).containsExactly(new Choice("کلاس1", "کلاس1"), new Choice("کلاس2", "کلاس2"));
        assertThat(OutboundActionDefinition.JSON.readTree(OutboundActionDefinition.questionsToJson(questions)))
                .isEqualTo(OutboundActionDefinition.JSON.readTree(old));
        List<Question> coded = List.of(choice(ValueType.NUMBER, new Choice("کلاس ۱", "11"), new Choice("7", "7")));
        assertThat(OutboundActionDefinition.parseQuestions(OutboundActionDefinition.questionsToJson(coded))).isEqualTo(coded);
    }

    @Test
    void aValueMapIsKeptForATextFieldOnly() {
        ValueMap map = new ValueMap(List.of(new MappedValue("HIGH", "1"), new MappedValue("LOW", "3")), ValueType.NUMBER, false);
        BodyMapping mapping = new BodyMapping(List.of(mapped("P", "need.priority", map)), null);
        assertThat(BodyMapping.parse(mapping.toJson())).isEqualTo(mapping);
        assertThat(map.translate("HIGH")).isEqualTo(new BigDecimal("1"));
        assertThat(map.translate("MEDIUM")).isNull();
        // A time, a number, a constant and an empty map drop it: the form's hidden controls still post.
        assertThat(mapped("P", "need.raisedAt", map).valueMap()).isNull();
        assertThat(mapped("P", "need.id", map).valueMap()).isNull();
        assertThat(mapped("P", "need.priority", new ValueMap(List.of(), null, false)).valueMap()).isNull();
        assertThatThrownBy(() -> new ValueMap(List.of(new MappedValue("HIGH", "")), null, false)).hasMessageContaining("هر دو طرف");
        assertThat(new ValueMap(List.of(new MappedValue("HIGH", "x")), ValueType.NUMBER, false).translate("HIGH")).isEqualTo("x");
        assertThatThrownBy(() -> new ValueMap(List.of(new MappedValue("A", "1"), new MappedValue("A", "2")), null, false))
                .hasMessageContaining("دو بار");
    }

    @Test
    void aValueIsSentAsTheTypeItsRowAsksForAndTextThatIsNoNumberStaysText() {
        assertThat(sent("asset.code", SendAs.NUMBER, "15")).isEqualTo("15");
        assertThat(sent("asset.code", SendAs.NUMBER, " ۱۵٫۵ ")).isEqualTo("15.5");
        assertThat(sent("asset.code", SendAs.NUMBER, "P-15")).isEqualTo("\"P-15\"");
        assertThat(sent("asset.code", SendAs.AS_IS, "15")).isEqualTo("\"15\"");
        assertThat(sent("need.id", SendAs.TEXT, 42L)).isEqualTo("\"42\"");
        assertThat(sent("need.id", SendAs.AS_IS, 42L)).isEqualTo("42");
        assertThat(sent("answers.q", SendAs.NUMBER, "15")).isEqualTo("15");
        assertThat(sent("answers.q", SendAs.NUMBER, "پانزده")).isEqualTo("\"پانزده\"");
        assertThat(sent("answers.q", SendAs.TEXT, new BigDecimal("1E+2"))).isEqualTo("\"100\"");
        assertThat(sent("answers.q", SendAs.TEXT, true)).isEqualTo("\"true\"");
        assertThat(new BodyRow("n", null, ConstantType.NUMBER, "۱۲", null, null, null, false, null).constantNode().toString()).isEqualTo("12");
        assertThat(new BodyRow("n", null, ConstantType.NUMBER, "12a", null, null, null, false, null).constantNode().toString()).isEqualTo("\"12a\"");

        // What the value cannot use is dropped; what it can survives the stored JSON.
        assertThat(converted("need.raisedAt", SendAs.NUMBER).sendAs()).isEqualTo(SendAs.AS_IS);
        assertThat(converted("need.id", SendAs.NUMBER).sendAs()).isEqualTo(SendAs.AS_IS);
        for (BodyRow row : List.of(converted("need.id", SendAs.TEXT), converted("asset.code", SendAs.NUMBER),
                converted("unit.supervisors.first", SendAs.NUMBER))) {
            assertThat(row.sendAs()).isNotEqualTo(SendAs.AS_IS);
            BodyMapping mapping = new BodyMapping(List.of(row), null);
            assertThat(BodyMapping.parse(mapping.toJson())).isEqualTo(mapping);
        }
        assertThat(BodyMapping.parse("{\"rows\":[{\"path\":\"n\",\"field\":\"need.id\",\"numberAsText\":true}]}").rows().getFirst().sendAs())
                .isEqualTo(SendAs.TEXT);
    }

    private static BodyRow converted(String field, SendAs sendAs) {
        return new BodyRow("n", field, null, null, null, sendAs, WhenEmpty.OMIT, false, null);
    }

    private static String sent(String field, SendAs sendAs, Object value) {
        return NeedActionBodies.scalar(value, converted(field, sendAs)).toString();
    }

    @Test
    void aWholeNumberIsNeverWrittenWithAnExponent() {
        assertThat(OutboundActionDefinition.numberNode(new BigDecimal("100")).toString()).isEqualTo("100");
        assertThat(OutboundActionDefinition.numberNode(new BigDecimal("1E+2")).toString()).isEqualTo("100");
        assertThat(OutboundActionDefinition.numberNode(new BigDecimal("0.00")).toString()).isEqualTo("0");
        assertThat(OutboundActionDefinition.numberNode(new BigDecimal("12.5")).toString()).isEqualTo("12.5");
        assertThat(OutboundActionDefinition.numberNode(new BigDecimal("999999999999999999")).toString()).isEqualTo("999999999999999999");
    }

    /** The form's «آزمایش با پاسخ نمونه» says what the delivery would do, because it is the delivery's reader. */
    @Test
    void aSampleAnswerIsReadByTheDeliverysOwnRules() {
        AnswerMapping mapping = new AnswerMapping("/r/no", null, null, "/ok", "true", "Location");
        var accepted = OutboundActionService.tryAnswer(mapping, 200, "{\"r\":{\"no\":501},\"ok\":true}", null, 4096);
        assertThat(accepted.state()).isEqualTo(NeedActionRequestState.ACCEPTED.labelFa());
        assertThat(accepted.externalId()).isEqualTo("501");
        assertThat(OutboundActionService.tryAnswer(mapping, 200, "{\"ok\":false,\"message\":\"کد نیست\"}", null, 4096))
                .extracting(OutboundActionService.AnswerTrial::state, OutboundActionService.AnswerTrial::message)
                .containsExactly(NeedActionRequestState.REJECTED.labelFa(), "کد نیست");
        assertThat(OutboundActionService.tryAnswer(mapping, 201, "{\"ok\":true}", "/wo/WO-9", 4096).externalId()).isEqualTo("WO-9");
        assertThat(OutboundActionService.tryAnswer(mapping, 503, "", null, 4096).state()).isEqualTo("دوباره تلاش می‌شود");
        assertThat(OutboundActionService.tryAnswer(AnswerMapping.defaults(), 200, "x".repeat(2000), null, 1024).explanation())
                .contains("سقف");
        assertThatThrownBy(() -> OutboundActionService.tryAnswer(mapping, 0, "", null, 4096)).isInstanceOf(IllegalArgumentException.class);
    }

    private static Question choice(ValueType type, Choice... choices) {
        return new Question("cls", "کلاس", QuestionKind.CHOICE, true, List.of(choices), null, type);
    }

    private static BodyRow mapped(String path, String field, ValueMap map) {
        return new BodyRow(path, field, null, null, null, null, WhenEmpty.OMIT, false, null, map);
    }

    @Test
    void theCipherRoundTripsAndRefusesAWrongKey() {
        OutboundSecretCipher cipher = new OutboundSecretCipher("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=");
        String stored = cipher.encrypt("Bearer-token");
        assertThat(stored).startsWith("v1:").doesNotContain("Bearer-token");
        assertThat(cipher.encrypt("Bearer-token")).isNotEqualTo(stored); // a fresh nonce every time
        assertThat(cipher.decrypt(stored)).isEqualTo("Bearer-token");
        OutboundSecretCipher other = new OutboundSecretCipher("HxwdHhscGRgXFhUUExIREA8ODQwLCgkIBwYFBAMCAQA=");
        assertThatThrownBy(() -> other.decrypt(stored)).isInstanceOf(IllegalStateException.class);
        OutboundSecretCipher none = new OutboundSecretCipher("");
        assertThat(none.isConfigured()).isFalse();
        assertThatThrownBy(() -> none.encrypt("x")).isInstanceOf(IllegalStateException.class);
        assertThat(new OutboundSecretCipher("c2hvcnQ=").isConfigured()).isFalse();

        // The startup refusal says which of the two it is, and never the value (found 2026-12-14:
        // «missing or not 32 bytes» left a developer guessing which file or variable was wrong).
        assertThat(cipher.keyProblemForLog()).isNull();
        assertThat(none.keyProblemForLog()).startsWith("is not set");
        assertThat(new OutboundSecretCipher("   ").keyProblemForLog()).startsWith("is not set");
        assertThat(new OutboundSecretCipher("c2hvcnQ=").keyProblemForLog())
                .isEqualTo("is set but is not 32 bytes of Base64").doesNotContain("c2hvcnQ=");
    }
}
