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
        assertThatThrownBy(() -> ClientFeatures.requireForNewFiling(ActionSource.MOBILE, null, true, false, false))
                .isInstanceOf(ClientUpgradeRequiredException.class)
                .hasMessage("This form needs a newer app.");
    }

    @Test
    void thePanelAndACapableTabletAndAFormWithoutInstructionsAreAccepted() {
        assertThatCode(() -> ClientFeatures.requireForNewFiling(ActionSource.WEB, null, true, true, false)).doesNotThrowAnyException();
        assertThatCode(() -> ClientFeatures.requireForNewFiling(ActionSource.MOBILE, "layout-v1", true, false, false)).doesNotThrowAnyException();
        assertThatCode(() -> ClientFeatures.requireForNewFiling(ActionSource.MOBILE, null, false, false, false)).doesNotThrowAnyException();
    }

    @Test
    void aFormWithADependentFieldNeedsAnAppThatKnowsIt() {
        assertThatThrownBy(() -> ClientFeatures.requireForNewFiling(ActionSource.MOBILE, "layout-v1", false, true, false))
                .isInstanceOf(ClientUpgradeRequiredException.class);
        assertThatCode(() -> ClientFeatures.requireForNewFiling(ActionSource.MOBILE, "layout-v1,conditional-v1", true, true, false))
                .doesNotThrowAnyException();
    }
}
