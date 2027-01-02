package com.hnp.backendofflinefirst.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class LogSheetTemplateAssetId implements Serializable {
    private Long templateId;
    private Long assetId;
}
