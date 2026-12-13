package com.hnp.backendofflinefirst.domain;

import java.time.ZoneId;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the form-filing list accepts and refuses (V68), and that it reads like the log-sheet list. */
class IntegrationFormQueryTest {

    private static final ZoneId PLANT = ZoneId.of("Asia/Tehran");

    private static IntegrationFormQuery parse(IntegrationFormQuery.Params.ParamsBuilder params) {
        return IntegrationFormQuery.parse(params.build(), PLANT, IntegrationLogSheetQuery.PageLimits.DEFAULTS);
    }

    private static IntegrationFormQuery.Params.ParamsBuilder range() {
        return IntegrationFormQuery.Params.builder().from("2026-08-01").to("2026-08-02");
    }

    @Test
    void theDefaultsAreTheStandingFilingsOnTheSubmissionTime() {
        IntegrationFormQuery query = parse(range());
        assertThat(query.statuses()).containsExactlyInAnyOrder(FormSubmissionStatus.SUBMITTED, FormSubmissionStatus.APPROVED);
        assertThat(query.window()).isEqualTo(IntegrationFormQuery.Window.SUBMITTED);
        assertThat(query.formIds()).isNull();
        assertThat(query.formCodes()).isNull();
        assertThat(query.unitIds()).isNull();
        assertThat(query.assetIds()).isNull();
        assertThat(query.size()).isEqualTo(IntegrationLogSheetQuery.DEFAULT_PAGE_SIZE);
        // A plain date is midnight in the plant zone — the same reading as the log-sheet list.
        assertThat(query.fromEpochMillis()).isEqualTo(IntegrationLogSheetQuery.parse(
                "2026-08-01", "2026-08-02", null, null, null, null, null, PLANT).fromEpochMillis());
    }

    @Test
    void aDraftIsRefusedByNameNeverDropped() {
        assertThatThrownBy(() -> parse(range().statuses("SUBMITTED,DRAFT")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("[DRAFT]")
                .hasMessageContaining("[APPROVED, SUBMITTED, VOIDED]");
        assertThat(parse(range().statuses("voided, approved")).statuses())
                .containsExactlyInAnyOrder(FormSubmissionStatus.VOIDED, FormSubmissionStatus.APPROVED);
        assertThat(IntegrationFormQuery.EXPOSABLE_STATUSES).doesNotContain(FormSubmissionStatus.DRAFT);
    }

    @Test
    void theWindowIsAClosedListReadCaseInsensitively() {
        assertThat(parse(range().window("updated")).window()).isEqualTo(IntegrationFormQuery.Window.UPDATED);
        assertThat(IntegrationFormQuery.Window.UPDATED.column()).isEqualTo("updated_at");
        assertThat(IntegrationFormQuery.Window.SUBMITTED.column()).isEqualTo("submitted_at");
        assertThatThrownBy(() -> parse(range().window("submitted_at; DROP TABLE x")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("[SUBMITTED, UPDATED]");
    }

    @Test
    void listsParseLikeTheLogSheetLists() {
        IntegrationFormQuery query = parse(range().formId("3, 4,").unitId("7").assetId("11,12")
                .formCode("Safety_Walk ,HSE-1"));
        assertThat(query.formIds()).isEqualTo(Set.of(3L, 4L));
        assertThat(query.unitIds()).isEqualTo(Set.of(7L));
        assertThat(query.assetIds()).isEqualTo(Set.of(11L, 12L));
        assertThat(query.formCodes()).isEqualTo(Set.of("safety_walk", "hse-1"));
        assertThatThrownBy(() -> parse(range().assetId("-1"))).hasMessageContaining("'assetId'");
        assertThatThrownBy(() -> parse(range().formId("abc"))).hasMessageContaining("'formId'");
        assertThatThrownBy(() -> parse(range().formCode("x".repeat(101)))).hasMessageContaining("'formCode'");
    }

    @Test
    void theRangeIsHalfOpenAndMustNotBeEmpty() {
        assertThatThrownBy(() -> parse(IntegrationFormQuery.Params.builder().from("2026-08-02").to("2026-08-02")))
                .hasMessageContaining("half-open");
        assertThatThrownBy(() -> parse(IntegrationFormQuery.Params.builder().to("2026-08-02")))
                .hasMessageContaining("'from' is required");
    }

    @Test
    void aLargePageIsClampedAndANegativePageIsTheFirst() {
        IntegrationFormQuery query = parse(range().size(10_000).page(-3));
        assertThat(query.size()).isEqualTo(IntegrationLogSheetQuery.MAX_PAGE_SIZE);
        assertThat(query.page()).isZero();
    }
}
