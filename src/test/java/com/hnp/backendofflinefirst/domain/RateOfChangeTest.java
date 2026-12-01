package com.hnp.backendofflinefirst.domain;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RateOfChangeTest {

    @Test
    void aBlankLimitIsAbsentAndANonPositiveLimitIsRefused() {
        Map<String, Object> stored = FieldValidationSupport.build(
                "number", null, null, null, null, null, null, null, null, true, null,
                FieldValidationSupport.FieldBehaviour.fromForm(null, null, null, null, null, null, null, null));
        assertThat(stored == null || !stored.containsKey("rateOfChange")).isTrue();

        assertThatThrownBy(() -> FieldValidationSupport.FieldBehaviour.fromForm(
                null, null, null, null, null, null, null, 0.0))
                .hasMessageContaining("greater than zero");
        assertThatThrownBy(() -> FieldValidationSupport.FieldBehaviour.fromForm(
                null, null, null, null, null, null, null, -2.0))
                .hasMessageContaining("greater than zero");
    }

    @Test
    void theLimitIsStoredOnlyForANumberAndFiresOnlyAgainstAPreviousSample() {
        Map<String, Object> stored = FieldValidationSupport.build(
                "number", null, null, null, null, null, null, null, null, true, null,
                FieldValidationSupport.FieldBehaviour.fromForm(null, null, null, null, null, null, null, 4.0));
        assertThat(FieldValidationSupport.rateMaxDelta(stored)).isEqualTo(4.0);
        assertThat(FieldValidationSupport.exceedsRate(stored, 10, 5)).isTrue();
        assertThat(FieldValidationSupport.exceedsRate(stored, 8, 5)).isFalse();
        assertThat(FieldValidationSupport.exceedsRate(stored, 10, null)).isFalse();

        Map<String, Object> text = FieldValidationSupport.build(
                "text", null, null, null, null, null, null, null, null, true, null,
                FieldValidationSupport.FieldBehaviour.fromForm(null, null, null, null, null, null, null, 4.0));
        assertThat(text == null || !text.containsKey("rateOfChange")).isTrue();
    }
}
