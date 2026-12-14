package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.domain.NeedActionRequestState;
import com.hnp.backendofflinefirst.service.alarm.SignedWebhookPost;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.AnswerMapping;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.BodyMapping;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.BodyRow;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.ConstantType;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.WhenEmpty;
import org.junit.jupiter.api.Test;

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
        AnswerMapping located = new AnswerMapping(null, null, null, null, null, "Location");
        assertThat(NeedActionDelivery.read(answer(true, 201, "", Map.of("Location", List.of("https://cmms/wo/WO-9/"))), located)
                .externalId()).isEqualTo("WO-9");
    }

    @Test
    void aBodyDefinitionIsRefusedWhenItCouldNotBeBuilt() {
        assertThatThrownBy(() -> new BodyRow("a.b.c.d.e", "asset.code", null, null, null, false, WhenEmpty.OMIT, false, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BodyRow("a b", "asset.code", null, null, null, false, WhenEmpty.OMIT, false, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BodyRow("a", "asset.secret", null, null, null, false, WhenEmpty.OMIT, false, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BodyRow("a", "asset.code", ConstantType.TEXT, "x", null, false, WhenEmpty.OMIT, false, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BodyRow("n", null, ConstantType.NUMBER, "12a", null, false, WhenEmpty.OMIT, false, null))
                .isInstanceOf(IllegalArgumentException.class);
        BodyRow code = new BodyRow("A.Code", "asset.code", null, null, null, false, WhenEmpty.OMIT, true, null);
        // Two rows writing one key, and a key that is both a value and an object, are both refused.
        assertThatThrownBy(() -> new BodyMapping(List.of(code, code), null)).isInstanceOf(IllegalArgumentException.class);
        BodyRow parent = new BodyRow("A", null, ConstantType.TEXT, "x", null, false, WhenEmpty.OMIT, false, null);
        assertThatThrownBy(() -> new BodyMapping(List.of(code, parent), null)).isInstanceOf(IllegalArgumentException.class);
        // A definition survives its own JSON.
        BodyMapping mapping = new BodyMapping(List.of(code,
                new BodyRow("A.Type", null, ConstantType.TEXT, "CM, urgent", null, false, WhenEmpty.OMIT, false, null)), "raw");
        assertThat(BodyMapping.parse(mapping.toJson())).isEqualTo(mapping);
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
