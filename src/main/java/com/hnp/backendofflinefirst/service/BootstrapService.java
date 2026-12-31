package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.dto.BootstrapResponse;
import com.hnp.backendofflinefirst.dto.LogSheetContextDto;
import com.hnp.backendofflinefirst.entity.LookupList;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseReason;
import com.hnp.backendofflinefirst.excuse.dto.ExcuseDtos;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Lightweight mobile bootstrap: operational-unit context for the signed-in user.
 * Plant hierarchy and assets are delivered per log-sheet bundle instead.
 */
@Service
@RequiredArgsConstructor
public class BootstrapService {

    private final OperationalUnitScopeService unitScopeService;
    private final OperationalUnitRepository operationalUnitRepository;
    private final AppSettingsService appSettingsService;
    private final LookupGrantService lookupGrantService;
    private final TabletVisibility tabletVisibility;

    private static BootstrapResponse.AttachmentLimitsDto toDto(
            AppSettingsService.AttachmentLimits limits) {
        return BootstrapResponse.AttachmentLimitsDto.builder()
                .maxImagesPerField(limits.maxImagesPerField())
                .maxAudiosPerField(limits.maxAudiosPerField())
                .maxVideosPerField(limits.maxVideosPerField())
                .maxAudioSeconds(limits.maxAudioSeconds())
                .maxVideoSeconds(limits.maxVideoSeconds())
                .build();
    }

    /**
     * One read-only transaction for the whole answer: without it each setting and each unit read
     * borrowed a connection of its own — eighteen transactions for 700 bytes, on every sign-in.
     */
    @Transactional(readOnly = true)
    public BootstrapResponse getBootstrap(Long userId, boolean unitScopedOnly) {
        Set<Long> accessibleUnitIds = unitScopedOnly
                ? unitScopeService.getAccessibleUnitIds(userId)
                : operationalUnitRepository.findAll().stream()
                        .map(OperationalUnit::getId)
                        .collect(java.util.stream.Collectors.toSet());
        Set<Long> supervisorScopeUnitIds = unitScopeService.getSupervisorScopeUnitIds(userId);

        List<OperationalUnit> operationalUnits = operationalUnitRepository.findAllById(accessibleUnitIds).stream()
                .sorted(Comparator.comparing(OperationalUnit::getId))
                .toList();

        List<LogSheetContextDto.RequiredLookup> formLookups =
                lookupGrantService.requiredListsForFillableForms(userId).stream()
                        .map(BootstrapService::toRequiredLookup)
                        .toList();

        return BootstrapResponse.builder()
                .serverTime(System.currentTimeMillis())
                .userId(userId)
                .operationalUnits(operationalUnits)
                .accessibleUnitIds(accessibleUnitIds)
                .supervisorScopeUnitIds(supervisorScopeUnitIds)
                .primaryUnitId(unitScopeService.getPrimaryUnitId(userId))
                .attachmentLimits(toDto(appSettingsService.getAttachmentLimits()))
                .captureQuality(toDto(appSettingsService.getCaptureQuality()))
                .mobilePolicy(BootstrapResponse.MobilePolicyDto.builder()
                        .imageAnnotationEnabled(appSettingsService.isImageAnnotationEnabled())
                        .nfcStrictSerialMatch(appSettingsService.isNfcStrictSerialMatch())
                        .nfcManualEntryEnabled(appSettingsService.isNfcManualEntryEnabled())
                        .build())
                .tabletVisibility(BootstrapResponse.TabletVisibilityDto.builder()
                        .assetHistory(tabletVisibility.showsAssetHistory())
                        .documents(tabletVisibility.showsDocuments())
                        .build())
                .deviceRetention(toDto(appSettingsService.getDeviceRetention()))
                .offlineSession(toDto(appSettingsService.getOfflineSessionLimit(),
                        appSettingsService.getTokenExpiryLock()))
                .requiredFormLookups(formLookups)
                .excuseReasons(ExcuseReason.all().stream().map(reason -> new ExcuseDtos.ReasonOption(
                        reason.name(), reason.label(), reason.needsComment())).toList())
                .build();
    }

    private static LogSheetContextDto.RequiredLookup toRequiredLookup(LookupList list) {
        return new LogSheetContextDto.RequiredLookup(list.getCode(), list.getName(), list.getRevision());
    }

    private static BootstrapResponse.OfflineSessionDto toDto(AppSettingsService.OfflineSessionLimit limit,
                                                             AppSettingsService.TokenExpiryLock tokenLock) {
        return BootstrapResponse.OfflineSessionDto.builder()
                .limitEnabled(limit.enabled())
                .limitHours(limit.hours())
                .endAtTokenExpiry(tokenLock.enabled())
                .tokenGraceMinutes(tokenLock.graceMinutes())
                .build();
    }

    private static BootstrapResponse.CaptureQualityDto toDto(AppSettingsService.CaptureQuality quality) {
        return new BootstrapResponse.CaptureQualityDto(quality.photo(), quality.video(), quality.audio());
    }

    private static BootstrapResponse.DeviceRetentionDto toDto(AppSettingsService.DeviceRetention retention) {
        return BootstrapResponse.DeviceRetentionDto.builder()
                .syncedRetentionHours(retention.syncedRetentionHours())
                .unsyncedPurgeEnabled(retention.unsyncedPurgeEnabled())
                .unsyncedRetentionHours(retention.unsyncedRetentionHours())
                .maxDataAgeEnabled(retention.maxDataAgeEnabled())
                .maxDataAgeDays(retention.maxDataAgeDays())
                .build();
    }
}
