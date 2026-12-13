package com.hnp.backendofflinefirst.entity;

import java.io.Serializable;
import lombok.Data;

@Data
public class ApiKeyFormId implements Serializable {
    private Long apiKeyId;
    private Long formDefinitionId;
}
