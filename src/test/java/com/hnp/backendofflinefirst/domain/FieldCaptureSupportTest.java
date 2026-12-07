package com.hnp.backendofflinefirst.domain;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FieldCaptureSupportTest {

    @Test
    void lookupWithoutACaptureKeyKeepsTheLease() {
        assertThat(FieldCaptureSupport.excludeFromOfflineLease("lookup", Map.of())).isFalse();
        assertThat(FieldCaptureSupport.isOnlineOnly("lookup", null)).isFalse();
    }

    @Test
    void explicitOnlineLookupLeavesTheLease() {
        Map<String, Object> validation = new HashMap<>();
        FieldCaptureSupport.apply(validation, "lookup", "ONLINE", "OFFLINE", "TEMPLATES", "on", true);
        assertThat(validation).containsEntry("capture", "ONLINE");
        assertThat(validation).doesNotContainKeys("assetCoverage", "assetIncludeDefinitions");
        assertThat(FieldCaptureSupport.excludeFromOfflineLease("lookup", validation)).isTrue();
    }

    @Test
    void assetDefaultsToOnlineAndKeepsCoverageForSearch() {
        Map<String, Object> validation = new HashMap<>();
        FieldCaptureSupport.apply(validation, "asset", "OFFLINE", "ONLINE", "TEMPLATES", "on", true);
        assertThat(validation).containsEntry("capture", "ONLINE").containsEntry("assetCoverage", "TEMPLATES");
        assertThat(FieldCaptureSupport.offlineAsset("asset", validation)).isFalse();
        assertThat(FieldCaptureSupport.includesTemplates(validation)).isTrue();
        assertThat(FieldCaptureSupport.includeDefinitions(validation)).isFalse();
    }

    @Test
    void offlineAssetKeepsCoverageAndDefinitions() {
        Map<String, Object> validation = new HashMap<>();
        FieldCaptureSupport.apply(validation, "asset", null, "OFFLINE", "BOTH", "on", true);
        assertThat(FieldCaptureSupport.offlineAsset("asset", validation)).isTrue();
        assertThat(FieldCaptureSupport.includesHierarchy(validation)).isTrue();
        assertThat(FieldCaptureSupport.includesTemplates(validation)).isTrue();
        assertThat(FieldCaptureSupport.includeDefinitions(validation)).isTrue();
    }

    @Test
    void thePlantWideTickIsKeptOnlyOnAnAssetFieldThatShowedTheControl() {
        Map<String, Object> asset = new HashMap<>();
        FieldCaptureSupport.applyOnlineSearchScope(asset, "asset", "on", true);
        assertThat(asset).containsEntry("onlineAssetSearchScope", "ALL_ACTIVE");
        assertThat(FieldCaptureSupport.searchesAllActiveOnline("asset", asset)).isTrue();

        FieldCaptureSupport.applyOnlineSearchScope(asset, "asset", "on", null);
        assertThat(asset).doesNotContainKey("onlineAssetSearchScope");

        Map<String, Object> noMarker = new HashMap<>();
        FieldCaptureSupport.applyOnlineSearchScope(noMarker, "asset", null, true);
        assertThat(noMarker).doesNotContainKey("onlineAssetSearchScope");

        Map<String, Object> text = new HashMap<>(Map.of("onlineAssetSearchScope", "ALL_ACTIVE"));
        FieldCaptureSupport.applyOnlineSearchScope(text, "text", "on", true);
        assertThat(text).doesNotContainKey("onlineAssetSearchScope");
    }

    @Test
    void thePlantWideScopeIsReadOnlyOnAnAssetFieldAndOnlyForItsOneValue() {
        assertThat(FieldCaptureSupport.searchesAllActiveOnline("asset", null)).isFalse();
        assertThat(FieldCaptureSupport.searchesAllActiveOnline("asset", Map.of())).isFalse();
        assertThat(FieldCaptureSupport.searchesAllActiveOnline("asset",
                Map.of("onlineAssetSearchScope", " all_active "))).isTrue();
        assertThat(FieldCaptureSupport.searchesAllActiveOnline("asset",
                Map.of("onlineAssetSearchScope", "PLANT"))).isFalse();
        assertThat(FieldCaptureSupport.searchesAllActiveOnline("lookup",
                Map.of("onlineAssetSearchScope", "ALL_ACTIVE"))).isFalse();
        // The tick widens online search only: the directory still follows the coverage.
        Map<String, Object> offline = Map.of("capture", "OFFLINE", "assetCoverage", "TEMPLATES",
                "onlineAssetSearchScope", "ALL_ACTIVE");
        assertThat(FieldCaptureSupport.offlineAsset("asset", offline)).isTrue();
        assertThat(FieldCaptureSupport.includesHierarchy(offline)).isFalse();
    }

    @Test
    void aTextFieldIgnoresCaptureControls() {
        Map<String, Object> validation = new HashMap<>();
        FieldCaptureSupport.apply(validation, "text", "ONLINE", "OFFLINE", "BOTH", "on", true);
        assertThat(validation).doesNotContainKeys("capture", "assetCoverage", "assetIncludeDefinitions");
    }
}
