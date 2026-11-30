package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AssetAnswerServiceTest {

    @Mock
    private AssetFieldQueryService queryService;
    @Mock
    private AssetAccessService assetAccessService;
    @InjectMocks
    private AssetAnswerService service;

    @Test
    void aKnownAssetIsStampedFromTheServer() {
        when(assetAccessService.visibleUnitIds()).thenReturn(Set.of(1L));
        AssetEntry equipment = asset();
        when(queryService.resolve(eq("asset"), any(), eq(Set.of(1L)), any())).thenReturn(equipment);

        Map<String, Object> stamped = service.stamp(
                Map.of("pump", "code:P-1"), null, List.of(field(false)));

        @SuppressWarnings("unchecked")
        Map<String, Object> pump = (Map<String, Object>) stamped.get("pump");
        assertThat(pump)
                .containsEntry("assetId", 9L)
                .containsEntry("code", "P-1")
                .containsEntry("resolution", "RESOLVED");
    }

    @Test
    void anOnlineMissIsRefused() {
        when(assetAccessService.visibleUnitIds()).thenReturn(Set.of());
        when(queryService.resolve(eq("asset"), any(), any(), any())).thenReturn(null);

        assertThatThrownBy(() -> service.stamp(Map.of("pump", "code:NOPE"), null, List.of(field(false))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("outside this field's coverage");
    }

    @Test
    void anOfflineMissWaitsForIdentification() {
        when(assetAccessService.visibleUnitIds()).thenReturn(null);
        when(queryService.resolve(eq("asset"), any(), any(), any())).thenReturn(null);

        Map<String, Object> stamped = service.stamp(
                Map.of("pump", "tag:NFC-9"), null, List.of(field(true)));

        @SuppressWarnings("unchecked")
        Map<String, Object> pump = (Map<String, Object>) stamped.get("pump");
        assertThat(pump)
                .containsEntry("resolution", "AWAITING_IDENTIFICATION")
                .containsEntry("rawTag", "NFC-9");
    }

    @Test
    void anUnchangedResolvedAnswerIsCopied() {
        Map<String, Object> previous = Map.of("pump", Map.of(
                "assetId", 9, "code", "OLD", "label", "kept", "resolution", "RESOLVED"));

        Map<String, Object> stamped = service.stamp(
                Map.of("pump", Map.of("assetId", 9)), previous, List.of(field(false)));

        @SuppressWarnings("unchecked")
        Map<String, Object> pump = (Map<String, Object>) stamped.get("pump");
        assertThat(pump).containsEntry("label", "kept");
    }

    private static FieldDefinition field(boolean offline) {
        FieldDefinition definition = new FieldDefinition();
        definition.setKey("pump");
        definition.setDataType("asset");
        definition.setValidation(offline ? Map.of("capture", "OFFLINE") : Map.of("capture", "ONLINE"));
        return definition;
    }

    private static AssetEntry asset() {
        AssetEntry entry = new AssetEntry();
        entry.setId(9L);
        entry.setAssetCode("P-1");
        entry.setAssetName("پمپ");
        entry.setNfcTagId("NFC-1");
        entry.setClassId(3L);
        entry.setSubFunctionId(4L);
        return entry;
    }
}
