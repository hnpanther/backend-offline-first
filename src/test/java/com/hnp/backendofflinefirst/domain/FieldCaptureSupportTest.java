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
    void aTextFieldIgnoresCaptureControls() {
        Map<String, Object> validation = new HashMap<>();
        FieldCaptureSupport.apply(validation, "text", "ONLINE", "OFFLINE", "BOTH", "on", true);
        assertThat(validation).doesNotContainKeys("capture", "assetCoverage", "assetIncludeDefinitions");
    }
}
