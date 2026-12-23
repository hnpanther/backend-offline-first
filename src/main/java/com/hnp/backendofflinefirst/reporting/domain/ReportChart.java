package com.hnp.backendofflinefirst.reporting.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** A simple chart over the result: one column for the labels and one number column. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReportChart(String kind, String labelColumn, String valueColumn) {
}
