package com.hnp.backendofflinefirst.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ParameterSampleHistoryDisplayTest {

    @Test
    void aWholeNumberDropsTheTrailingZero() {
        assertThat(ParameterSampleHistory.readingText("70.0", null)).isEqualTo("70");
        assertThat(ParameterSampleHistory.readingText(null, 70.0)).isEqualTo("70");
    }

    @Test
    void aChoiceIsKeptAsWritten() {
        assertThat(ParameterSampleHistory.readingText("روشن", null)).isEqualTo("روشن");
    }

    @Test
    void mediaAndBlankValuesAreNotAPreviousReading() {
        assertThat(ParameterSampleHistory.readingText(null, null)).isNull();
        assertThat(ParameterSampleHistory.readingText("  ", null)).isNull();
        assertThat(ParameterSampleHistory.readingText("{\"type\":\"attachment\",\"ids\":[\"a\"]}", null)).isNull();
    }
}
