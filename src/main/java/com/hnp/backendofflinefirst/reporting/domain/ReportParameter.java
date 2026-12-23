package com.hnp.backendofflinefirst.reporting.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * One filter of a report, frozen in its version.
 *
 * @param name         the name in the statement, {@code :from_date}
 * @param defaultValue a stored default, or for a date a relative one: {@code today}, {@code today-30}, {@code month}
 * @param options      the choices of a {@link ParameterType#CHOICE}
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReportParameter(String name, String label, ParameterType type, boolean required, String defaultValue,
                              List<String> options) {
    public ReportParameter {
        options = options == null ? List.of() : List.copyOf(options);
    }
}
