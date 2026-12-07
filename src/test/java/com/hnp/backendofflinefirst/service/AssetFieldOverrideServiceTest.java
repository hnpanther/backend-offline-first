package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldSource;
import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What may be written into an asset's band layer.
 *
 * <p>Every rejection here guards against the same failure: a malformed band does not throw at
 * read time, it resolves to "no band" or to a band nothing can satisfy, and a dangerous reading
 * is then recorded as OK — or a safe one as DANGER. Neither is visible without going back to the
 * configuration and reading it carefully, which nobody does until something has gone wrong.
 */
@ExtendWith(MockitoExtension.class)
class AssetFieldOverrideServiceTest {

    @Mock AssetEntryRepository assetEntryRepository;
    @Mock LogSheetFieldDefinitionsService fieldDefinitionsService;
    @Mock LookupListService lookupListService;
    @InjectMocks AssetFieldOverrideService service;

    private AssetEntry asset;

    @BeforeEach
    void setUp() {
        asset = new AssetEntry();
        asset.setId(7L);
        asset.setClassId(3L);
        asset.setFieldSource(FieldSource.INHERIT.name());

        lenient().when(assetEntryRepository.findById(7L)).thenReturn(Optional.of(asset));
        lenient().when(assetEntryRepository.save(any(AssetEntry.class))).thenAnswer(i -> i.getArgument(0));
        lenient().when(fieldDefinitionsService.flattenedByClass(List.of(3L)))
                .thenReturn(Map.of(3L, List.of(numberField("ampere"), textField("note"))));
    }

    // =======================================================================================
    // Storing
    // =======================================================================================

    @Test
    void storesAValidRangesOnlyOverride() {
        AssetEntry saved = service.save(7L, FieldSource.RANGES_ONLY,
                Map.of("ampere", band(18d, 42d)));

        assertThat(saved.getFieldSource()).isEqualTo("RANGES_ONLY");
        assertThat(saved.getFieldOverrides()).containsOnlyKeys("ampere");
    }

    @Test
    @DisplayName("switching to INHERIT discards the overrides, because dormant ones are a trap")
    void inheritClearsTheOverrides() {
        asset.setFieldSource(FieldSource.RANGES_ONLY.name());
        asset.setFieldOverrides(new LinkedHashMap<>(Map.of("ampere", band(18d, 42d))));

        AssetEntry saved = service.save(7L, FieldSource.INHERIT, Map.of("ampere", band(1d, 2d)));

        assertThat(saved.getFieldSource()).isEqualTo("INHERIT");
        assertThat(saved.getFieldOverrides())
                .as("a later reader that forgets to check field_source must not find a band to apply")
                .isNull();
    }

    @Test
    @DisplayName("a mode whose overrides all fell away is stored as INHERIT, not as an empty map")
    void anEmptyResultFallsBackToInherit() {
        AssetEntry saved = service.save(7L, FieldSource.RANGES_ONLY,
                Map.of("gone", band(1d, 2d)));   // not a field of this class

        assertThat(saved.getFieldSource()).isEqualTo("INHERIT");
        assertThat(saved.getFieldOverrides()).isNull();
    }

    @Test
    void missingAssetIsReported() {
        when(assetEntryRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.save(99L, FieldSource.RANGES_ONLY, Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Asset not found");
    }

    @Test
    @DisplayName("an explicitly cleared band resolves to NO band, not back to the class's")
    void aClearedBandSurvivesTheWholeChain() {
        Map<String, Object> cleared = new LinkedHashMap<>();
        cleared.put(FieldValidationSupport.KEY_WARNING, null);
        cleared.put(FieldValidationSupport.KEY_DANGER, null);

        AssetEntry saved = service.save(7L, FieldSource.RANGES_ONLY, Map.of("ampere", cleared));

        // Stored as an explicit null — the override exists and says "no band".
        @SuppressWarnings("unchecked")
        Map<String, Object> stored = (Map<String, Object>) saved.getFieldOverrides().get("ampere");
        assertThat(stored).containsKeys(
                FieldValidationSupport.KEY_WARNING, FieldValidationSupport.KEY_DANGER);
        assertThat(stored.get(FieldValidationSupport.KEY_WARNING)).isNull();

        // ...and resolves to a field with no thresholds at all, rather than the class's.
        FieldDefinition resolved = service.effectiveFields(saved).stream()
                .filter(f -> "ampere".equals(f.getKey())).findFirst().orElseThrow();
        assertThat(resolved.getValidation() == null
                || !resolved.getValidation().containsKey(FieldValidationSupport.KEY_WARNING))
                .as("the reported bug: the class's number reappeared in the box just emptied")
                .isTrue();
    }

    // =======================================================================================
    // What is refused
    // =======================================================================================

    @Test
    @DisplayName("a minimum above its maximum is refused, not stored")
    void refusesAnInvertedRange() {
        assertThatThrownBy(() -> service.save(7L, FieldSource.RANGES_ONLY,
                Map.of("ampere", band(90d, 10d))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be greater than");

        verify(assetEntryRepository, never()).save(any());
    }

    @Test
    @DisplayName("NaN is refused — every comparison against it is false, so the band never breaches")
    void refusesNaN() {
        Map<String, Object> range = new LinkedHashMap<>();
        range.put(FieldValidationSupport.KEY_MIN, Double.NaN);
        assertThatThrownBy(() -> service.save(7L, FieldSource.RANGES_ONLY,
                Map.of("ampere", Map.of(FieldValidationSupport.KEY_WARNING, range))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("finite");
    }

    @Test
    void refusesInfinity() {
        Map<String, Object> range = new LinkedHashMap<>();
        range.put(FieldValidationSupport.KEY_MAX, Double.POSITIVE_INFINITY);
        assertThatThrownBy(() -> service.save(7L, FieldSource.RANGES_ONLY,
                Map.of("ampere", Map.of(FieldValidationSupport.KEY_WARNING, range))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("finite");
    }

    @Test
    void refusesANonNumericBound() {
        Map<String, Object> range = new LinkedHashMap<>();
        range.put(FieldValidationSupport.KEY_MIN, "ten-ish");
        assertThatThrownBy(() -> service.save(7L, FieldSource.RANGES_ONLY,
                Map.of("ampere", Map.of(FieldValidationSupport.KEY_WARNING, range))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must be a number");
    }

    @Test
    @DisplayName("a band on a text field is refused — nothing would ever evaluate it")
    void refusesABandOnANonNumericField() {
        assertThatThrownBy(() -> service.save(7L, FieldSource.RANGES_ONLY,
                Map.of("note", band(1d, 2d))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ranges apply to numbers only");
    }

    @Test
    @DisplayName("a per-asset hint is stored when it differs, dropped when it repeats the class, and cleared by null")
    @SuppressWarnings("unchecked")
    void aHintMayBeSetWithoutTakingOverTheField() {
        FieldDefinition ampere = numberField("ampere");
        ampere.setHelpText("روی گیج");
        when(fieldDefinitionsService.flattenedByClass(List.of(3L)))
                .thenReturn(Map.of(3L, List.of(ampere, textField("note"))));

        AssetEntry saved = service.save(7L, FieldSource.RANGES_ONLY,
                Map.of("ampere", Map.of("helpText", "  کنار کوپلینگ  ")));
        assertThat(saved.getFieldOverrides()).containsKey("ampere");
        assertThat((Map<String, Object>) saved.getFieldOverrides().get("ampere"))
                .containsEntry("helpText", "کنار کوپلینگ");

        AssetEntry repeated = service.save(7L, FieldSource.RANGES_ONLY,
                Map.of("ampere", Map.of("helpText", "روی گیج")));
        assertThat(repeated.getFieldOverrides())
                .as("saving the class sentence must not freeze it onto the asset")
                .isNull();
        assertThat(repeated.getFieldSource()).isEqualTo("INHERIT");

        Map<String, Object> clearedValue = new LinkedHashMap<>();
        clearedValue.put("helpText", null);
        Map<String, Object> cleared = new LinkedHashMap<>();
        cleared.put("ampere", clearedValue);
        AssetEntry without = service.save(7L, FieldSource.RANGES_ONLY, cleared);
        assertThat((Map<String, Object>) without.getFieldOverrides().get("ampere"))
                .containsEntry("helpText", null);

        assertThatThrownBy(() -> service.save(7L, FieldSource.RANGES_ONLY,
                Map.of("ampere", Map.of("helpText", "ن".repeat(501)))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Field help text is too long.");
    }

    @Test
    @DisplayName("a parameter this asset adds keeps its own hint")
    @SuppressWarnings("unchecked")
    void anAddedParameterKeepsItsHint() {
        Map<String, Object> added = new LinkedHashMap<>();
        added.put("label", "لرزش");
        added.put("dataType", "number");
        added.put("helpText", "  روی پوسته  ");

        AssetEntry saved = service.save(7L, FieldSource.FULL, Map.of("vibration", added));

        assertThat((Map<String, Object>) saved.getFieldOverrides().get("vibration"))
                .containsEntry("helpText", "روی پوسته")
                .containsEntry("label", "لرزش");
    }

    @Test
    @DisplayName("the parameter page shows the hint in force, and a different one is marked اختصاصی")
    void theEditorRowCarriesTheHintInForce() {
        FieldDefinition ampere = numberField("ampere");
        ampere.setHelpText("روی گیج");
        when(fieldDefinitionsService.flattenedByClass(List.of(3L)))
                .thenReturn(Map.of(3L, List.of(ampere, textField("note"))));

        var inherited = service.editorRows(asset).stream()
                .filter(r -> "ampere".equals(r.fieldKey())).findFirst().orElseThrow();
        assertThat(inherited.helpText()).isEqualTo("روی گیج");
        assertThat(inherited.differsFromClass()).isFalse();

        Map<String, Object> value = new LinkedHashMap<>();
        value.put("helpText", "کنار کوپلینگ");
        asset.setFieldSource(FieldSource.RANGES_ONLY.name());
        asset.setFieldOverrides(new LinkedHashMap<>(Map.of("ampere", value)));

        var replaced = service.editorRows(asset).stream()
                .filter(r -> "ampere".equals(r.fieldKey())).findFirst().orElseThrow();
        assertThat(replaced.helpText()).isEqualTo("کنار کوپلینگ");
        assertThat(replaced.differsFromClass()).isTrue();
        assertThat(replaced.warningMin())
                .as("changing the sentence must not invent a band")
                .isEmpty();
    }

    @Test
    @DisplayName("RANGES_ONLY may not smuggle in a structural change")
    void refusesStructuralKeysUnderRangesOnly() {
        assertThatThrownBy(() -> service.save(7L, FieldSource.RANGES_ONLY,
                Map.of("ampere", Map.of("dataType", "text"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported override key");
    }

    @Test
    void refusesAnUnknownKeyEvenUnderFull() {
        assertThatThrownBy(() -> service.save(7L, FieldSource.FULL,
                Map.of("ampere", Map.of("somethingElse", 1))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported override key");
    }

    // =======================================================================================
    // What is dropped rather than refused
    // =======================================================================================

    @Test
    @DisplayName("RANGES_ONLY silently drops a leftover for a field the class has removed")
    void dropsALeftoverOverrideUnderRangesOnly() {
        AssetEntry saved = service.save(7L, FieldSource.RANGES_ONLY,
                Map.of("ampere", band(18d, 42d), "vanished", band(1d, 2d)));

        assertThat(saved.getFieldOverrides())
                .as("the class owns the field list here; a removed field is a leftover, not an error")
                .containsOnlyKeys("ampere");
    }

    @Test
    @DisplayName("FULL keeps a key the class does not have — that is how a field is added")
    void keepsAnUnknownKeyUnderFull() {
        Map<String, Object> added = new LinkedHashMap<>();
        added.put("label", "Vibration");
        added.put("dataType", "number");

        AssetEntry saved = service.save(7L, FieldSource.FULL, Map.of("vibration", added));

        assertThat(saved.getFieldOverrides()).containsOnlyKeys("vibration");
    }

    @Test
    @DisplayName("RANGES_ONLY may set the rate limit, and a blank one clears the class limit")
    void rangesOnlyMaySetAndClearTheRateLimit() {
        AssetEntry saved = service.save(7L, FieldSource.RANGES_ONLY, Map.of("ampere",
                Map.of(FieldValidationSupport.KEY_RATE_OF_CHANGE, Map.of("maxDelta", "12"))));

        @SuppressWarnings("unchecked")
        Map<String, Object> rate = (Map<String, Object>)
                ((Map<String, Object>) saved.getFieldOverrides().get("ampere"))
                        .get(FieldValidationSupport.KEY_RATE_OF_CHANGE);
        assertThat(rate).containsEntry("maxDelta", 12d);

        Map<String, Object> cleared = new LinkedHashMap<>();
        cleared.put(FieldValidationSupport.KEY_RATE_OF_CHANGE, null);
        AssetEntry without = service.save(7L, FieldSource.RANGES_ONLY, Map.of("ampere", cleared));
        assertThat((Map<String, Object>) without.getFieldOverrides().get("ampere"))
                .containsEntry(FieldValidationSupport.KEY_RATE_OF_CHANGE, null);
    }

    @Test
    void aRateLimitMustBeAPositiveNumberOnANumberField() {
        assertThatThrownBy(() -> service.save(7L, FieldSource.RANGES_ONLY, Map.of("ampere",
                Map.of(FieldValidationSupport.KEY_RATE_OF_CHANGE, Map.of("maxDelta", 0)))))
                .hasMessageContaining("greater than zero");
        assertThatThrownBy(() -> service.save(7L, FieldSource.RANGES_ONLY, Map.of("note",
                Map.of(FieldValidationSupport.KEY_RATE_OF_CHANGE, Map.of("maxDelta", 5)))))
                .hasMessageContaining("numbers only");
    }

    @Test
    @DisplayName("a parameter this asset adds may carry its own rate limit")
    void aCustomParameterMayCarryARateLimit() {
        Map<String, Object> added = new LinkedHashMap<>();
        added.put("label", "Vibration");
        added.put("dataType", "number");
        added.put(FieldValidationSupport.KEY_RATE_OF_CHANGE, Map.of("maxDelta", 3));

        AssetEntry saved = service.save(7L, FieldSource.FULL, Map.of("vibration", added));
        saved.setId(7L);
        List<FieldDefinition> fields = service.effectiveFields(saved);
        FieldDefinition vibration = fields.stream()
                .filter(fd -> "vibration".equals(fd.getKey())).findFirst().orElseThrow();
        assertThat(FieldValidationSupport.rateMaxDelta(vibration.getValidation())).isEqualTo(3d);
    }

    @Test
    @DisplayName("a band with neither bound is dropped — a half-filled form is not a rule")
    void dropsAnEmptyBand() {
        AssetEntry saved = service.save(7L, FieldSource.RANGES_ONLY,
                Map.of("ampere", Map.of(FieldValidationSupport.KEY_WARNING, Map.of())));

        assertThat(saved.getFieldSource()).isEqualTo("RANGES_ONLY");
        @SuppressWarnings("unchecked")
        Map<String, Object> ampere = (Map<String, Object>) saved.getFieldOverrides().get("ampere");
        assertThat(ampere).containsEntry(FieldValidationSupport.KEY_WARNING, null);
    }

    @Test
    @DisplayName("an explicit null band is kept — it means 'unbounded here', which is a decision")
    void keepsAnExplicitNullBand() {
        Map<String, Object> override = new LinkedHashMap<>();
        override.put(FieldValidationSupport.KEY_DANGER, null);

        AssetEntry saved = service.save(7L, FieldSource.RANGES_ONLY, Map.of("ampere", override));

        @SuppressWarnings("unchecked")
        Map<String, Object> ampere = (Map<String, Object>) saved.getFieldOverrides().get("ampere");
        assertThat(ampere).containsKey(FieldValidationSupport.KEY_DANGER);
        assertThat(ampere.get(FieldValidationSupport.KEY_DANGER)).isNull();
    }

    // =======================================================================================
    // FULL — adding and removing a parameter
    // =======================================================================================

    @Test
    @DisplayName("a field key the asset invents is validated as the identifier it becomes")
    void refusesAnInvalidAddedKey() {
        Map<String, Object> added = new LinkedHashMap<>();
        added.put("label", "لرزش");
        added.put("dataType", "number");

        assertThatThrownBy(() -> service.save(7L, FieldSource.FULL, Map.of("vibration level", added)))
                .as("a space in a key strands the reading in form_data for one asset only — "
                        + "the hardest kind of breakage to notice")
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("only English letters");

        assertThatThrownBy(() -> service.save(7L, FieldSource.FULL, Map.of("لرزش", added)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("only English letters");
    }

    @Test
    @DisplayName("an added field must name a type the fill controls can render")
    void refusesAnUnknownDataTypeOnAnAddedField() {
        Map<String, Object> added = new LinkedHashMap<>();
        added.put("dataType", "quaternion");

        assertThatThrownBy(() -> service.save(7L, FieldSource.FULL, Map.of("vibration", added)))
                .as("an unknown type falls through to a plain text input on the device, silently")
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown type");
    }

    @Test
    @DisplayName("a valid added field is stored with its own definition")
    void storesAnAddedField() {
        Map<String, Object> added = new LinkedHashMap<>();
        added.put("label", "لرزش");
        added.put("unit", "mm/s");
        added.put("dataType", "number");
        added.put(FieldValidationSupport.KEY_WARNING, rangeOf(0d, 7d));

        AssetEntry saved = service.save(7L, FieldSource.FULL, Map.of("vibration", added));

        assertThat(saved.getFieldSource()).isEqualTo("FULL");
        assertThat(saved.getFieldOverrides()).containsKey("vibration");
    }

    @Test
    @DisplayName("an added key may reuse a class field's name only by replacing it, not twice")
    void refusesTheSameAddedKeyTwice() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("vibration", Map.of("dataType", "number"));
        raw.put("VIBRATION", Map.of("dataType", "number"));

        assertThatThrownBy(() -> service.save(7L, FieldSource.FULL, raw))
                .as("keys are unique per class case-insensitively; per asset must match")
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("twice");
    }

    @Test
    @DisplayName("a class field the asset drops is stored as a removal, not as an absence")
    void storesARemoval() {
        AssetEntry saved = service.save(7L, FieldSource.FULL,
                Map.of("ampere", Map.of("removed", true)));

        assertThat(saved.getFieldOverrides()).containsKey("ampere");
        assertThat(service.effectiveFields(saved))
                .as("an absence would simply mean 'unchanged'; the removal has to be explicit")
                .extracting(FieldDefinition::getKey).containsExactly("note");
    }

    /**
     * The second removal used to undo the first.
     *
     * <p>The editor built its rows from the <strong>resolved</strong> schema, which by
     * definition no longer contains what the asset removed — so the row disappeared from the
     * page. The form is the complete statement of the override, and a save posts exactly the
     * rows the page rendered: the next save therefore never mentioned the first field, and it
     * came back. An administrator removing two parameters ended up with one removed and the
     * other restored, with nothing on screen to explain it.
     *
     * <p>It is also the only way back. Without a ticked row there is no control to untick, so a
     * field dropped by mistake could be recovered only by resetting the asset to «از کلاس» and
     * re-entering every band it had.
     */
    @Test
    @DisplayName("a field the asset already removed still has a row, ticked")
    void aRemovedFieldKeepsItsRowSoTheNextSaveDoesNotResurrectIt() {
        asset.setFieldSource(FieldSource.FULL.name());
        asset.setFieldOverrides(new LinkedHashMap<>(Map.of("ampere", Map.of("removed", true))));

        var rows = service.editorRows(asset);

        assertThat(rows).extracting(r -> r.fieldKey())
                .as("the class's own order, with nothing missing")
                .containsExactly("ampere", "note");
        assertThat(rows).filteredOn(r -> "ampere".equals(r.fieldKey()))
                .singleElement()
                .satisfies(r -> {
                    assertThat(r.removed()).as("rendered ticked, which is what survives the save").isTrue();
                    assertThat(r.custom()).as("it belongs to the class; the asset only dropped it").isFalse();
                    assertThat(r.differsFromClass())
                            .as("a dropped field follows the class, so it is not 'customised'")
                            .isFalse();
                });
        assertThat(rows).filteredOn(r -> "note".equals(r.fieldKey()))
                .singleElement()
                .satisfies(r -> assertThat(r.removed()).isFalse());
    }

    @Test
    @DisplayName("a switched-off row shows the ASSET'S band, not the class's")
    void aSwitchedOffRowKeepsTheAssetsOwnBand() {
        // The asset re-banded ampere AND switched it off. Both facts are in the override.
        Map<String, Object> ampere = new LinkedHashMap<>(band(18d, 42d));
        ampere.put("removed", true);
        asset.setFieldSource(FieldSource.FULL.name());
        asset.setFieldOverrides(new LinkedHashMap<>(Map.of("ampere", ampere)));

        var row = service.editorRows(asset).stream()
                .filter(r -> "ampere".equals(r.fieldKey())).findFirst().orElseThrow();

        assertThat(row.removed()).isTrue();
        assertThat(row.warningMin())
                .as("showing the class's numbers here means unticking the box posts THOSE, "
                        + "and the asset's band is replaced without anybody being told")
                .isEqualTo("18");
        assertThat(row.warningMax()).isEqualTo("42");
        assertThat(row.differsFromClass())
                .as("different numbers in the boxes need the badge that explains them")
                .isTrue();
    }

    @Test
    @DisplayName("a parameter the ASSET added and switched off still has a row")
    void aSwitchedOffAddedParameterKeepsItsRow() {
        Map<String, Object> added = new LinkedHashMap<>();
        added.put("label", "\u0644\u0631\u0632\u0634");
        added.put("dataType", "number");
        added.put("unit", "mm/s");
        added.put("removed", true);
        asset.setFieldSource(FieldSource.FULL.name());
        asset.setFieldOverrides(new LinkedHashMap<>(Map.of("vibration", added)));

        var rows = service.editorRows(asset);

        assertThat(rows).extracting(r -> r.fieldKey())
                .as("without a row the next save drops the parameter for good, "
                        + "and no screen ever said it was about to")
                .containsExactly("ampere", "note", "vibration");
        assertThat(rows).filteredOn(r -> "vibration".equals(r.fieldKey()))
                .singleElement()
                .satisfies(r -> {
                    assertThat(r.removed()).isTrue();
                    assertThat(r.custom()).as("it is the asset's own, so the form must post it back").isTrue();
                    assertThat(r.label()).isEqualTo("\u0644\u0631\u0632\u0634");
                    assertThat(r.unit()).isEqualTo("mm/s");
                });
    }

    @Test
    @DisplayName("switching a row off and on again is a round trip, not a reset")
    void theBandSurvivesTheSwitch() {
        AssetEntry reBanded = service.save(7L, FieldSource.FULL, Map.of("ampere", band(18d, 42d)));

        // Off: the page posts the row exactly as it renders it \u2014 bands and all \u2014 plus the tick.
        Map<String, Object> off = new LinkedHashMap<>(band(18d, 42d));
        off.put("removed", true);
        AssetEntry switchedOff = service.save(7L, FieldSource.FULL, Map.of("ampere", off));
        assertThat(service.effectiveFields(switchedOff)).extracting(FieldDefinition::getKey)
                .containsExactly("note");

        // On again: the page re-renders from what is stored, so build the post from the rows.
        Map<String, Object> back = new LinkedHashMap<>();
        for (var row : service.editorRows(switchedOff)) {
            if ("ampere".equals(row.fieldKey())) {
                back.put("ampere", band(Double.valueOf(row.warningMin()),
                        Double.valueOf(row.warningMax())));
            }
        }
        AssetEntry restored = service.save(7L, FieldSource.FULL, back);

        assertThat(service.effectiveFields(restored)).extracting(FieldDefinition::getKey)
                .containsExactly("ampere", "note");
        assertThat(FieldValidationSupport.rangeMax(
                service.effectiveFields(restored).get(0).getValidation(),
                FieldValidationSupport.KEY_WARNING))
                .as("the band the asset had before it was switched off, not the class's")
                .isEqualTo(42d);
        assertThat(reBanded.getFieldOverrides()).containsOnlyKeys("ampere");
    }

    @Test
    @DisplayName("removing a second field does not bring the first one back")
    void twoRemovalsSurviveEachOther() {
        // First removal, exactly as the page posts it.
        AssetEntry afterFirst = service.save(7L, FieldSource.FULL,
                Map.of("ampere", Map.of("removed", true)));

        // The page re-renders. Whatever it renders is what the next save will post, so build
        // the second form from the rows themselves rather than from what we happen to know.
        Map<String, Object> secondPost = new LinkedHashMap<>();
        for (var row : service.editorRows(afterFirst)) {
            boolean ticked = row.removed() || "note".equals(row.fieldKey());
            if (ticked) {
                secondPost.put(row.fieldKey(), Map.of("removed", true));
            }
        }
        AssetEntry afterSecond = service.save(7L, FieldSource.FULL, secondPost);

        assertThat(afterSecond.getFieldOverrides())
                .as("both removals, not just the one the admin just ticked")
                .containsOnlyKeys("ampere", "note");
        assertThat(service.effectiveFields(afterSecond)).isEmpty();
    }

    @Test
    @DisplayName("unticking a removed field brings it back on the class's own terms")
    void untickingARemovalRestoresTheField() {
        AssetEntry removed = service.save(7L, FieldSource.FULL,
                Map.of("ampere", Map.of("removed", true)));
        assertThat(service.effectiveFields(removed)).extracting(FieldDefinition::getKey)
                .containsExactly("note");

        // The admin unticks it: the row is posted with nothing to say, so it carries no override.
        AssetEntry restored = service.save(7L, FieldSource.FULL, Map.of());

        assertThat(service.effectiveFields(restored)).extracting(FieldDefinition::getKey)
                .containsExactly("ampere", "note");
    }

    // -----------------------------------------------------------------------------------
    // An added parameter may be any type, not only a number
    // -----------------------------------------------------------------------------------

    @Test
    @DisplayName("an added lookup keeps its list code so the tablet has a list to search")
    void storesAnAddedLookupWithItsReferenceList() {
        when(lookupListService.listCodeForField("lookup", "personnel")).thenReturn("personnel");

        Map<String, Object> added = new LinkedHashMap<>();
        added.put("label", "اپراتور");
        added.put("dataType", "lookup");
        added.put(FieldValidationSupport.KEY_LOOKUP_LIST, "personnel");
        added.put(FieldValidationSupport.KEY_LOOKUP_ACCEPTS_UNLISTED_CODE, true);

        AssetEntry saved = service.save(7L, FieldSource.FULL, Map.of("operator", added));

        assertThat(service.effectiveFields(saved))
                .filteredOn(f -> "operator".equals(f.getKey()))
                .singleElement()
                .satisfies(f -> {
                    assertThat(f.getDataType()).isEqualTo("lookup");
                    assertThat(f.getValidation())
                            .containsEntry(FieldValidationSupport.KEY_LOOKUP_LIST, "personnel")
                            .containsEntry(FieldValidationSupport.KEY_LOOKUP_ACCEPTS_UNLISTED_CODE, true);
                });
        verify(lookupListService).listCodeForField("lookup", "personnel");
    }

    @Test
    @DisplayName("an added lookup without a list is refused — a picker with no list is unusable")
    void refusesAnAddedLookupWithoutAList() {
        when(lookupListService.listCodeForField("lookup", null))
                .thenThrow(new IllegalArgumentException("A lookup field needs a reference list."));

        Map<String, Object> added = new LinkedHashMap<>();
        added.put("label", "اپراتور");
        added.put("dataType", "lookup");

        assertThatThrownBy(() -> service.save(7L, FieldSource.FULL, Map.of("operator", added)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("reference list");
    }

    @Test
    @DisplayName("an added parameter keeps the type it declares instead of defaulting to number")
    void storesAnAddedSelectWithItsVocabulary() {
        Map<String, Object> added = new LinkedHashMap<>();
        added.put("label", "وضعیت شیر");
        added.put("dataType", "select");
        added.put(FieldValidationSupport.KEY_OPTIONS, List.of("باز", "بسته"));

        AssetEntry saved = service.save(7L, FieldSource.FULL, Map.of("valve", added));

        assertThat(service.effectiveFields(saved))
                .filteredOn(f -> "valve".equals(f.getKey()))
                .singleElement()
                .satisfies(f -> {
                    assertThat(f.getDataType())
                            .as("the declared type, not the 'number' fallback fromOverride uses")
                            .isEqualTo("select");
                    assertThat(f.getValidation()).containsEntry(
                            FieldValidationSupport.KEY_OPTIONS, List.of("باز", "بسته"));
                });
    }

    @Test
    @DisplayName("a select the asset ADDS keeps its own marking — nothing else holds it")
    void anAddedSelectKeepsItsOptionSeverities() {
        // A field the asset invented exists in no class row, so a validation key `fromOverride`
        // does not copy is simply gone. There is nothing to inherit it back from.
        Map<String, Object> added = new LinkedHashMap<>();
        added.put("label", "Valve");
        added.put("dataType", "select");
        added.put(FieldValidationSupport.KEY_OPTIONS, List.of("open", "closed"));
        added.put(FieldValidationSupport.KEY_DANGER_OPTIONS, List.of("closed"));

        AssetEntry saved = service.save(7L, FieldSource.FULL, Map.of("valve", added));

        FieldDefinition resolved = service.effectiveFields(saved).stream()
                .filter(f -> "valve".equals(f.getKey())).findFirst().orElseThrow();
        assertThat(FieldValidationSupport.evaluateValue("select", "closed", resolved.getValidation()))
                .isEqualTo(FieldValidationSeverity.DANGER);
        assertThat(FieldValidationSupport.evaluateValue("select", "open", resolved.getValidation()))
                .isEqualTo(FieldValidationSeverity.OK);
    }

    @Test
    @DisplayName("a severity cannot name an option the vocabulary does not have")
    void aSeverityIsNarrowedToTheVocabulary() {
        // Reported shape: the asset's own select lost its `options` on a save and kept
        // `dangerOptions: ["بلی"]` — a rule that can never match, which reads like one that can.
        Map<String, Object> added = new LinkedHashMap<>();
        added.put("dataType", "select");
        added.put(FieldValidationSupport.KEY_OPTIONS, List.of("open", "closed"));
        added.put(FieldValidationSupport.KEY_DANGER_OPTIONS, List.of("closed", "vanished"));
        added.put(FieldValidationSupport.KEY_WARNING_OPTIONS, List.of("open", "gone"));

        AssetEntry saved = service.save(7L, FieldSource.FULL, Map.of("valve", added));

        assertThat(saved.getFieldOverrides().get("valve"))
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsEntry(FieldValidationSupport.KEY_DANGER_OPTIONS, List.of("closed"))
                .containsEntry(FieldValidationSupport.KEY_WARNING_OPTIONS, List.of("open"));
    }

    @Test
    @DisplayName("danger wins an option both lists claim, as it does on the class side")
    void dangerWinsADuplicateOnTheAssetPathToo() {
        Map<String, Object> added = new LinkedHashMap<>();
        added.put("dataType", "select");
        added.put(FieldValidationSupport.KEY_OPTIONS, List.of("open", "closed"));
        added.put(FieldValidationSupport.KEY_DANGER_OPTIONS, List.of("closed"));
        added.put(FieldValidationSupport.KEY_WARNING_OPTIONS, List.of("closed"));

        AssetEntry saved = service.save(7L, FieldSource.FULL, Map.of("valve", added));

        assertThat(saved.getFieldOverrides().get("valve"))
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsEntry(FieldValidationSupport.KEY_DANGER_OPTIONS, List.of("closed"))
                .containsEntry(FieldValidationSupport.KEY_WARNING_OPTIONS, List.of());
    }

    @Test
    @DisplayName("a class field's marking is narrowed against the CLASS vocabulary, not an absent one")
    void aClassFieldsMarkingSurvivesNarrowing() {
        // The override of a class select carries no `options` — the class owns them. Narrowing
        // against the override alone would wipe every RANGES_ONLY marking in the plant.
        FieldDefinition state = new FieldDefinition();
        state.setKey("state");
        state.setClassId(3L);
        state.setDataType("select");
        state.setValidation(FieldValidationSupport.build(
                "select", "OF,ON,Idle", null, null, null, null, null, null));
        when(fieldDefinitionsService.flattenedByClass(List.of(3L)))
                .thenReturn(Map.of(3L, List.of(state)));

        AssetEntry saved = service.save(7L, FieldSource.RANGES_ONLY, Map.of("state", Map.of(
                FieldValidationSupport.KEY_DANGER_OPTIONS, List.of("OF", "nonsense"))));

        assertThat(saved.getFieldOverrides().get("state"))
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsEntry(FieldValidationSupport.KEY_DANGER_OPTIONS, List.of("OF"));
    }

    @Test
    @DisplayName("an option vocabulary is trimmed and de-duplicated, keeping the admin's order")
    void normalisesAnAddedVocabulary() {
        Map<String, Object> added = new LinkedHashMap<>();
        added.put("dataType", "multiselect");
        added.put(FieldValidationSupport.KEY_OPTIONS, List.of(" باز ", "بسته", "باز", "  ", "نیمه"));

        AssetEntry saved = service.save(7L, FieldSource.FULL, Map.of("valve", added));

        assertThat(saved.getFieldOverrides().get("valve"))
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsEntry(FieldValidationSupport.KEY_OPTIONS, List.of("باز", "بسته", "نیمه"));
    }

    @Test
    @DisplayName("a vocabulary on a field that offers no choice is refused")
    void refusesOptionsOnANonSelectField() {
        Map<String, Object> added = new LinkedHashMap<>();
        added.put("dataType", "number");
        added.put(FieldValidationSupport.KEY_OPTIONS, List.of("a", "b"));

        assertThatThrownBy(() -> service.save(7L, FieldSource.FULL, Map.of("valve", added)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("options apply to select fields only");
    }

    @Test
    @DisplayName("a numeric band on an added select is refused, as it is on a class select")
    void refusesABandOnAnAddedSelect() {
        Map<String, Object> added = new LinkedHashMap<>();
        added.put("dataType", "select");
        added.put(FieldValidationSupport.KEY_WARNING, Map.of("min", 0, "max", 5));

        assertThatThrownBy(() -> service.save(7L, FieldSource.FULL, Map.of("valve", added)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ranges apply to numbers only");
    }

    @Test
    @DisplayName("an added field appears in the editor rows, marked as the asset's own")
    void addedFieldsComeBackAsCustomRows() {
        Map<String, Object> added = new LinkedHashMap<>();
        added.put("label", "لرزش");
        added.put("dataType", "number");
        asset.setFieldSource(FieldSource.FULL.name());
        asset.setFieldOverrides(new LinkedHashMap<>(Map.of("vibration", added)));

        var rows = service.editorRows(asset);

        assertThat(rows).extracting(r -> r.fieldKey()).contains("vibration");
        assertThat(rows).filteredOn(r -> "vibration".equals(r.fieldKey()))
                .singleElement()
                .satisfies(r -> {
                    assertThat(r.custom()).isTrue();
                    assertThat(r.label()).isEqualTo("لرزش");
                });
        assertThat(rows).filteredOn(r -> "ampere".equals(r.fieldKey()))
                .singleElement()
                .satisfies(r -> assertThat(r.custom())
                        .as("a class field is not the asset's own, even in FULL")
                        .isFalse());
    }

    // =======================================================================================
    // Reading
    // =======================================================================================

    @Test
    @DisplayName("the editor opens pre-filled from the class, never blank")
    void effectiveFieldsStartFromTheClass() {
        List<FieldDefinition> fields = service.effectiveFields(asset);

        assertThat(fields).extracting(FieldDefinition::getKey).containsExactly("ampere", "note");
    }

    @Test
    void effectiveFieldsShowWhatTheAssetAlreadyOverrides() {
        asset.setFieldSource(FieldSource.RANGES_ONLY.name());
        asset.setFieldOverrides(new LinkedHashMap<>(Map.of("ampere", band(18d, 42d))));

        List<FieldDefinition> fields = service.effectiveFields(asset);

        @SuppressWarnings("unchecked")
        Map<String, Object> warning = (Map<String, Object>)
                fields.get(0).getValidation().get(FieldValidationSupport.KEY_WARNING);
        assertThat(warning).containsEntry(FieldValidationSupport.KEY_MAX, 42d);
    }

    @Test
    void anAssetWithNoClassHasNoFields() {
        asset.setClassId(null);

        assertThat(service.effectiveFields(asset)).isEmpty();
        assertThat(service.classFields(asset)).isEmpty();
    }

    // =======================================================================================

    private static FieldDefinition numberField(String key) {
        FieldDefinition fd = new FieldDefinition();
        fd.setClassId(3L);
        fd.setKey(key);
        fd.setDataType("number");
        fd.setOrder(1);
        return fd;
    }

    private static FieldDefinition textField(String key) {
        FieldDefinition fd = new FieldDefinition();
        fd.setClassId(3L);
        fd.setKey(key);
        fd.setDataType("text");
        fd.setOrder(2);
        return fd;
    }

    private static Map<String, Object> rangeOf(Double min, Double max) {
        Map<String, Object> range = new LinkedHashMap<>();
        range.put(FieldValidationSupport.KEY_MIN, min);
        range.put(FieldValidationSupport.KEY_MAX, max);
        return range;
    }

    private static Map<String, Object> band(Double min, Double max) {
        Map<String, Object> range = new LinkedHashMap<>();
        range.put(FieldValidationSupport.KEY_MIN, min);
        range.put(FieldValidationSupport.KEY_MAX, max);
        return Map.of(FieldValidationSupport.KEY_WARNING, range);
    }
}
