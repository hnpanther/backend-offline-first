package com.hnp.backendofflinefirst.printing;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** {@code app.print.*}. */
@Component
@ConfigurationProperties(prefix = "app.print")
@Getter
@Setter
public class PrintProperties {
    private boolean enabled = true;
    private int maxTemplateBytes = 5 * 1024 * 1024;
    private int maxPhotos = 60;
    private int concurrentDocuments = 2;
}
