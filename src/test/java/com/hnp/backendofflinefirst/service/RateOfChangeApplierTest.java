package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.EntrySeverityEvaluator;
import com.hnp.backendofflinefirst.domain.ReadingBreachCause;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RateOfChangeApplierTest {

    @Mock ParameterSampleHistory history;
    @InjectMocks RateOfChangeApplier applier;

    @Test
    void aJumpInsideTheBandIsDangerBecauseOfTheRateAlone() {
        when(history.previousNumbers(eq(7L), eq(java.util.Set.of("ampere")), anyLong(), any(), any())).thenReturn(Map.of("ampere", 90.0));
        LogSheetEntry entry = judged(70, 80.0, 100.0, 10.0);
        applier.apply(entry, List.of(field(80.0, 100.0, 10.0)), 1_000L);

        assertThat(entry.getMaxSeverity()).isEqualTo("DANGER");
        assertThat(entry.getBreachCauses()).containsEntry("ampere", ReadingBreachCause.RATE.name());
    }

    @Test
    void aWarningThatAlsoJumpedNamesBoth() {
        when(history.previousNumbers(eq(7L), eq(java.util.Set.of("ampere")), anyLong(), any(), any())).thenReturn(Map.of("ampere", 50.0));
        LogSheetEntry entry = judged(90, 80.0, 100.0, 10.0);
        applier.apply(entry, List.of(field(80.0, 100.0, 10.0)), 1_000L);

        assertThat(entry.getMaxSeverity()).isEqualTo("DANGER");
        assertThat(entry.getBreachCauses())
                .containsEntry("ampere", ReadingBreachCause.BAND_WARNING_AND_RATE.name());
    }

    @Test
    void aBandBreachWithNoJumpKeepsTheBandCause() {
        when(history.previousNumbers(eq(7L), eq(java.util.Set.of("ampere")), anyLong(), any(), any())).thenReturn(Map.of("ampere", 85.0));
        LogSheetEntry entry = judged(90, 80.0, 100.0, 10.0);
        applier.apply(entry, List.of(field(80.0, 100.0, 10.0)), 1_000L);

        assertThat(entry.getMaxSeverity()).isEqualTo("WARNING");
        assertThat(entry.getBreachCauses())
                .containsEntry("ampere", ReadingBreachCause.BAND_WARNING.name());
    }

    private static LogSheetEntry judged(double value, double warningMax, double dangerMax, double rate) {
        LogSheetEntry entry = new LogSheetEntry();
        entry.setId(4L);
        entry.setAssetId(7L);
        entry.setFormData(new LinkedHashMap<>(Map.of("ampere", value)));
        EntrySeverityEvaluator.apply(entry, List.of(field(warningMax, dangerMax, rate)));
        return entry;
    }

    private static FieldDefinition field(double warningMax, double dangerMax, double rate) {
        FieldDefinition def = new FieldDefinition();
        def.setKey("ampere");
        def.setDataType("number");
        Map<String, Object> validation = new LinkedHashMap<>();
        validation.put("warning", Map.of("max", warningMax));
        validation.put("danger", Map.of("max", dangerMax));
        validation.put("rateOfChange", Map.of("maxDelta", rate));
        def.setValidation(validation);
        return def;
    }
}
