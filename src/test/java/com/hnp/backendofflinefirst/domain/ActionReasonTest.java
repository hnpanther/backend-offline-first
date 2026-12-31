package com.hnp.backendofflinefirst.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ActionReasonTest {

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\n\t", "\u00A0", "\u200B\u200C\u200D", "\uFEFF", "\u200F \u202B"})
    void textNobodyCanReadIsNoReason(String blank) {
        assertThat(ActionReason.optional(blank, 10)).isNull();
        assertThatThrownBy(() -> ActionReason.required(blank, 10, "why?"))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("why?");
    }

    @Test
    void theEdgesGoAndTheTextStays() {
        assertThat(ActionReason.required("\u200F  ثبت\u200Cشده اشتباه بود \n", 50, "why?"))
                .isEqualTo("ثبت\u200Cشده اشتباه بود");
    }

    @Test
    void theLengthIsCountedWithoutTheBlankEdges() {
        assertThat(ActionReason.optional("  1234567890  ", 10)).isEqualTo("1234567890");
        assertThatThrownBy(() -> ActionReason.optional("12345678901", 10))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Action comment is too long.");
    }
}
