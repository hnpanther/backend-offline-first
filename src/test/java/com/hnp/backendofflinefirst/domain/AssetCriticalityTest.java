package com.hnp.backendofflinefirst.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AssetCriticalityTest {

    @Test
    void blankIsUnsetAndTheThreeLabelsAreStable() {
        assertThat(AssetCriticality.normalize(null)).isNull();
        assertThat(AssetCriticality.normalize("  ")).isNull();
        assertThat(AssetCriticality.normalize("critical")).isEqualTo("CRITICAL");
        assertThat(AssetCriticality.labelOf("IMPORTANT")).isEqualTo("مهم");
        assertThat(AssetCriticality.labelOf("NORMAL")).isEqualTo("عادی");
        assertThat(AssetCriticality.labelOf("CRITICAL")).isEqualTo("حیاتی");
        assertThatThrownBy(() -> AssetCriticality.normalize("urgent"))
                .hasMessageContaining("Unknown asset criticality:");
    }
}
