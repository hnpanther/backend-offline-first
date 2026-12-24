package com.hnp.backendofflinefirst.ui;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DeliveryErrorTextTest {

    @Test
    void aNetworkFailureIsWordedAndKeepsItsTechnicalName() {
        assertThat(DeliveryErrorText.wordingOf("ConnectException")).startsWith("اتصال").contains("ConnectException");
        assertThat(DeliveryErrorText.wordingOf("HttpTimeoutException")).contains("پاسخ نداد");
        assertThat(DeliveryErrorText.wordingOf("SSLHandshakeException")).contains("TLS");
    }

    @Test
    void theTargetPolicysRefusalIsPersian() {
        assertThat(DeliveryErrorText.wordingOf("Webhook host cannot be resolved.")).contains("پیدا نمی‌شود");
    }

    @Test
    void aStatusLineIsShownAsItIsAndNothingStaysNothing() {
        assertThat(DeliveryErrorText.wordingOf("HTTP 503")).isEqualTo("HTTP 503");
        assertThat(DeliveryErrorText.wordingOf(null)).isNull();
        assertThat(DeliveryErrorText.wordingOf("")).isNull();
    }
}
