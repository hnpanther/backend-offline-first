package com.hnp.backendofflinefirst.dto;

import lombok.Data;

/** The panel form for one physical tablet. The service normalises it before anything is written. */
@Data
public class TabletInventoryForm {
    private String tag;
    private String displayName;
    private String deviceClass;
    private String manufacturer;
    private String model;
    private String serialNumber;
    private boolean hasSim;
    private String simSerial;
    private String imei1;
    private String imei2;
    private String channel;
    private String installedVersion;
    private Long operationalUnitId;
    private Long custodianUserId;
    private String lifecycle;
    private String notes;
    /** The row version the form was rendered from. Absent on create. */
    private Long expectedVersion;
}
