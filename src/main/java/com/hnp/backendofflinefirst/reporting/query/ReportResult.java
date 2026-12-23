package com.hnp.backendofflinefirst.reporting.query;

import java.util.List;

/**
 * What a run brought back. A cell is null, {@code String}, {@code BigDecimal}, {@code Boolean},
 * {@code Instant}, {@code LocalDate} or {@code LocalDateTime}; {@link ReportCells} writes it.
 *
 * @param more whether rows were left out because of the ceiling
 */
public record ReportResult(List<String> columns, List<Boolean> numeric, List<Object[]> rows, boolean more, long millis) {
}
