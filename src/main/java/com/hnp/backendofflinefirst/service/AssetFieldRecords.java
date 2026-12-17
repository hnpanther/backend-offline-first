package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.repository.AlarmRepository;
import com.hnp.backendofflinefirst.repository.AssetConditionEventRepository;
import com.hnp.backendofflinefirst.repository.AssetMaintenanceNeedRepository;
import com.hnp.backendofflinefirst.repository.FormParameterReadingRepository;
import org.springframework.stereotype.Component;

/**
 * The asset's records that arise from field data outside a log sheet — form readings, alarms,
 * condition events, maintenance needs. One collaborator rather than four more constructor
 * arguments; any one of them keeps the asset.
 */
@Component
public class AssetFieldRecords {
    private final FormParameterReadingRepository formReadings;
    private final AlarmRepository alarms;
    private final AssetConditionEventRepository conditionEvents;
    private final AssetMaintenanceNeedRepository needs;

    public AssetFieldRecords(FormParameterReadingRepository formReadings,
                             AlarmRepository alarms,
                             AssetConditionEventRepository conditionEvents,
                             AssetMaintenanceNeedRepository needs) {
        this.formReadings = formReadings;
        this.alarms = alarms;
        this.conditionEvents = conditionEvents;
        this.needs = needs;
    }

    public boolean existFor(Long assetId) {
        return formReadings.existsByAssetId(assetId)
                || alarms.existsByAssetId(assetId)
                || conditionEvents.existsByAssetId(assetId)
                || needs.existsByAssetId(assetId);
    }
}
