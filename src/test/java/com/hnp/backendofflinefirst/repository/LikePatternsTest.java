package com.hnp.backendofflinefirst.repository;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LikePatternsTest {

    @Test
    void escapesTheTwoWildcardsAndTheEscapeCharacterItself() {
        assertThat(LikePatterns.escape("F_202")).isEqualTo("F\\_202");
        assertThat(LikePatterns.escape("P%1")).isEqualTo("P\\%1");
        assertThat(LikePatterns.escape("a\\b")).isEqualTo("a\\\\b");
        assertThat(LikePatterns.escape("پمپ-۱")).isEqualTo("پمپ-۱");
    }

    @Test
    void nullStaysNullSoAnOptionalFilterStaysOptional() {
        assertThat(LikePatterns.escape(null)).isNull();
        assertThat(LikePatterns.escape("")).isEmpty();
    }
}
