package com.hnp.backendofflinefirst.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClientFeaturesTest {

    @Test
    void layoutIsRecognisedOnlyAsItsOwnToken() {
        assertThat(ClientFeatures.supportsLayout(null)).isFalse();
        assertThat(ClientFeatures.supportsLayout("")).isFalse();
        assertThat(ClientFeatures.supportsLayout("calculated-v1")).isFalse();
        assertThat(ClientFeatures.supportsLayout("layout-v1")).isTrue();
        assertThat(ClientFeatures.supportsLayout(" calculated-v1, layout-v1 ")).isTrue();
    }

    @Test
    void aNewMobileFilingOfAnInstructedFormNeedsTheFeature() {
        assertThatThrownBy(() -> ClientFeatures.requireForNewFiling(ActionSource.MOBILE, false, true))
                .isInstanceOf(ClientUpgradeRequiredException.class)
                .hasMessage("This form needs a newer app.");
    }

    @Test
    void thePanelAndACapableTabletAndAFormWithoutInstructionsAreAccepted() {
        assertThatCode(() -> ClientFeatures.requireForNewFiling(ActionSource.WEB, false, true)).doesNotThrowAnyException();
        assertThatCode(() -> ClientFeatures.requireForNewFiling(ActionSource.MOBILE, true, true)).doesNotThrowAnyException();
        assertThatCode(() -> ClientFeatures.requireForNewFiling(ActionSource.MOBILE, false, false)).doesNotThrowAnyException();
    }
}
