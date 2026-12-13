package com.hnp.backendofflinefirst.domain;

import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** A key's form scope (V68): the narrowest default, and an empty selection reading nothing. */
class IntegrationFormScopeTest {

    @Test
    void noneReadsNothingAndIsWhatAnUnknownColumnValueReadsAs() {
        assertThat(IntegrationFormScope.NONE.readsForms()).isFalse();
        assertThat(IntegrationFormScope.NONE.allows(1L)).isFalse();
        assertThat(IntegrationFormScope.Mode.fromColumn(null)).isEqualTo(IntegrationFormScope.Mode.NONE);
        assertThat(IntegrationFormScope.Mode.fromColumn("everything")).isEqualTo(IntegrationFormScope.Mode.NONE);
        assertThat(IntegrationFormScope.Mode.fromColumn("all")).isEqualTo(IntegrationFormScope.Mode.ALL);
    }

    @Test
    void allIsUnrestrictedAndSelectedRestricts() {
        assertThat(IntegrationFormScope.ALL.restriction()).isNull();
        assertThat(IntegrationFormScope.ALL.allows(42L)).isTrue();
        IntegrationFormScope two = IntegrationFormScope.selected(Set.of(2L));
        assertThat(two.restriction()).containsExactly(2L);
        assertThat(two.allows(2L)).isTrue();
        assertThat(two.allows(3L)).isFalse();
        assertThat(two.allows(null)).isFalse();
    }

    @Test
    void anEmptySelectionIsARestrictionToNothingNeverNoRestriction() {
        IntegrationFormScope empty = IntegrationFormScope.selected(Set.of());
        assertThat(empty.readsForms()).isTrue();
        assertThat(empty.restriction()).isNotNull().isEmpty();
        assertThat(empty.allows(1L)).isFalse();
    }

    @Test
    void aListOnlyMeansSomethingUnderSelected() {
        assertThat(new IntegrationFormScope(IntegrationFormScope.Mode.ALL, Set.of(5L)).formIds()).isEmpty();
    }
}
