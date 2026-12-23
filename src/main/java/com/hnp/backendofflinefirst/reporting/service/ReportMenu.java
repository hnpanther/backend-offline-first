package com.hnp.backendofflinefirst.reporting.service;

import com.hnp.backendofflinefirst.reporting.ReportingProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** What the panel's menu asks: {@code @reportMenu.enabled}. */
@Component("reportMenu")
@RequiredArgsConstructor
public class ReportMenu {

    private final ReportingProperties properties;

    public boolean isEnabled() {
        return properties.isEnabled();
    }
}
