package com.hnp.backendofflinefirst.domain;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AssetValuesTest {

    @Test
    void panelPrefixesAndADigitStringAreIdentities() {
        assertThat(AssetValues.parse("id:12").assetId()).isEqualTo(12L);
        assertThat(AssetValues.parse("code:P-1").rawCode()).isEqualTo("P-1");
        assertThat(AssetValues.parse("tag:NFC-9").rawTag()).isEqualTo("NFC-9");
        assertThat(AssetValues.parse("44").assetId()).isEqualTo(44L);
        assertThat(AssetValues.parse("P-1").rawCode()).isEqualTo("P-1");
    }

    @Test
    void anUnreadableShapeIsNotAnIdentity() {
        assertThat(AssetValues.parse(Boolean.TRUE)).isNull();
        assertThat(AssetValues.isBlank(Boolean.TRUE)).isFalse();
        assertThat(AssetValues.isBlank(Map.of())).isTrue();
    }

    @Test
    void displayKeepsTheAwaitingMark() {
        Map<String, Object> waiting = AssetValues.awaiting("P-1", null, "QR");
        assertThat(AssetValues.displayOf(waiting)).contains("در انتظار شناسایی");
    }
}
