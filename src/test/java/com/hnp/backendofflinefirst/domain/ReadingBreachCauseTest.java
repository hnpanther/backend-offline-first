package com.hnp.backendofflinefirst.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ReadingBreachCauseTest {

    @Test
    void aReadingIsLabelledByWhicheverRuleFired() {
        assertThat(ReadingBreachCause.of(FieldValidationSeverity.OK, false)).isNull();
        assertThat(ReadingBreachCause.of(FieldValidationSeverity.WARNING, false))
                .isEqualTo(ReadingBreachCause.BAND_WARNING);
        assertThat(ReadingBreachCause.of(FieldValidationSeverity.DANGER, false))
                .isEqualTo(ReadingBreachCause.BAND_DANGER);
        assertThat(ReadingBreachCause.of(FieldValidationSeverity.OK, true))
                .isEqualTo(ReadingBreachCause.RATE);
        assertThat(ReadingBreachCause.of(null, true)).isEqualTo(ReadingBreachCause.RATE);
        assertThat(ReadingBreachCause.of(FieldValidationSeverity.WARNING, true))
                .isEqualTo(ReadingBreachCause.BAND_WARNING_AND_RATE);
        assertThat(ReadingBreachCause.of(FieldValidationSeverity.DANGER, true))
                .isEqualTo(ReadingBreachCause.BAND_DANGER_AND_RATE);
    }

    @Test
    void thePanelPhraseNamesTheBandTheRateOrBoth() {
        assertThat(ReadingBreachCause.labelOf("BAND_WARNING")).isEqualTo("خارج از بازهٔ هشدار");
        assertThat(ReadingBreachCause.labelOf("RATE")).isEqualTo("تغییر نسبت به قرائت قبلی");
        assertThat(ReadingBreachCause.labelOf("BAND_DANGER_AND_RATE"))
                .isEqualTo("خارج از بازهٔ خطر و تغییر نسبت به قرائت قبلی");
        assertThat(ReadingBreachCause.labelOf("nope")).isNull();
        assertThat(ReadingBreachCause.stored(" BAND_WARNING ")).isEqualTo("BAND_WARNING");
    }
}
