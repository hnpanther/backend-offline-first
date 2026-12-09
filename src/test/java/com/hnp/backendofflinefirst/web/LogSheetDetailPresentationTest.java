package com.hnp.backendofflinefirst.web;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class LogSheetDetailPresentationTest {

    @Test
    void actionHistoryHeaderDoesNotRenderARecordCount() throws IOException {
        String template = Files.readString(
                Path.of("src/main/resources/templates/log-sheet-detail.html"),
                StandardCharsets.UTF_8);

        int historySection = template.indexOf("<section id=\"history\"");
        int historyCard = template.indexOf("<div class=\"card log-detail-history-card\"", historySection);

        assertThat(historySection).isGreaterThanOrEqualTo(0);
        assertThat(historyCard).isGreaterThan(historySection);
        assertThat(template.substring(historySection, historyCard))
                .contains("تاریخچه اکشن‌ها")
                .doesNotContain("#lists.size(history)", "log-detail-count");
    }

    @Test
    void recordedDataDoesNotRepeatReadOnlyInstructionText() throws IOException {
        String detail = Files.readString(
                Path.of("src/main/resources/templates/log-sheet-detail.html"),
                StandardCharsets.UTF_8);
        int dataCell = detail.indexOf("log-detail-form-data-cell");
        int history = detail.indexOf("<section id=\"history\"");
        assertThat(dataCell).isGreaterThanOrEqualTo(0);
        assertThat(detail.substring(dataCell, history)).doesNotContain("row.instruction", "entryLayouts");

        String summary = Files.readString(
                Path.of("src/main/resources/templates/fragments/sheet-form.html"),
                StandardCharsets.UTF_8);
        int summaryStart = summary.indexOf("th:fragment=\"summary");
        assertThat(summaryStart).isGreaterThanOrEqualTo(0);
        assertThat(summary.substring(summaryStart)).doesNotContain("row.instruction");
        assertThat(summary.substring(0, summaryStart)).contains("row.instruction");
    }
}
