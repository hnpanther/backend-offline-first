package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the read-only reports of {@code docs/query.md} §14 exactly as they are printed there.
 *
 * <p>They are SQL nobody compiles: a column renamed by a migration would be noticed by the person
 * who needed the report. Here it fails the build. What each report <em>means</em> is not judged.
 */
class QueryDocumentationTest extends AbstractPostgresIntegrationTest {

    private static final Pattern REPORT = Pattern.compile("(?ms)^### (14\\.\\d+) [^\\n]*\\n.*?^```sql\\n(.*?)^```$");

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void everyReportRunsWithNoFilterAndWithEveryFilter() throws IOException {
        String doc = Files.readString(Path.of("docs", "query.md")).replace("\r\n", "\n");
        String section = doc.substring(doc.indexOf("\n## 14. "));
        String filter = section.substring(section.indexOf("```sql\n") + 7, section.indexOf("\n```\n"));
        Map<String, String> reports = new LinkedHashMap<>();
        Matcher report = REPORT.matcher(section);
        while (report.find()) {
            reports.put(report.group(1), report.group(2));
        }
        assertThat(reports).hasSize(21);

        String everyFilter = filter.replace("NULL::bigint", "1::bigint").replace("NULL::text", "'Ampere'::text");
        assertThat(everyFilter).isNotEqualTo(filter);

        List<String> failures = new ArrayList<>();
        for (String setup : List.of(filter, everyFilter)) {
            // One connection: the filter is a temporary table and belongs to it.
            jdbc.execute((ConnectionCallback<Void>) connection -> {
                try (Statement statement = connection.createStatement()) {
                    statement.execute(setup);
                    for (Map.Entry<String, String> entry : reports.entrySet()) {
                        try {
                            statement.execute(entry.getValue());
                        } catch (SQLException e) {
                            failures.add(entry.getKey() + ": " + e.getMessage());
                        }
                    }
                    statement.execute("DROP TABLE pg_temp.report_filter; RESET TIME ZONE");
                }
                return null;
            });
        }
        assertThat(failures).isEmpty();
    }
}
