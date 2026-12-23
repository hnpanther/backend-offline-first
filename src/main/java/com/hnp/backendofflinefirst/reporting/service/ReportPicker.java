package com.hnp.backendofflinefirst.reporting.service;

import com.hnp.backendofflinefirst.reporting.domain.ParameterType;
import com.hnp.backendofflinefirst.reporting.query.ReportCells;
import com.hnp.backendofflinefirst.reporting.query.ReportRunner;
import com.hnp.backendofflinefirst.reporting.query.ReportRunner.Bound;
import com.hnp.backendofflinefirst.reporting.query.ReportScope;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * The choices of a filter that names a unit, an asset, a person… They are read from the report views
 * in the scope of the report itself, so a filter never offers — or names — what the report would not show.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty("app.sql-reports.enabled")
public class ReportPicker {

    private static final int CHOICES = 30;
    private static final int SECONDS = 8;

    private static final Map<ParameterType, String> SOURCES = Map.of(
            ParameterType.UNIT, "SELECT unit_id AS id, unit_name || coalesce(' · ' || unit_code, '') AS name FROM units",
            ParameterType.ASSET, "SELECT asset_id AS id, asset_name || coalesce(' · ' || asset_code, '') AS name FROM assets",
            ParameterType.ASSET_CLASS, "SELECT DISTINCT class_id AS id, class_name AS name FROM assets WHERE class_id IS NOT NULL",
            ParameterType.PERSON, "SELECT person_id AS id, full_name || coalesce(' · ' || personnel_code, '') AS name FROM people",
            ParameterType.TEMPLATE, "SELECT template_id AS id, max(template_name) AS name FROM rounds WHERE template_id IS NOT NULL GROUP BY template_id",
            ParameterType.FORM, "SELECT DISTINCT form_id AS id, form_title AS name FROM filings");

    private final ReportRunner runner;

    public record Choice(String id, String name) {
    }

    public List<Choice> search(ParameterType type, String text, ReportScope scope) {
        return choices("SELECT id, name FROM (" + source(type) + ") c WHERE :text IS NULL OR strpos(lower(translate(name, 'يك', 'یک')), lower(translate(:text, 'يك', 'یک'))) > 0 ORDER BY name, id",
                Map.of("text", new Bound("text", text == null || text.isBlank() ? null : text.trim())), scope);
    }

    /** The name of an id, or null when this scope does not hold it. */
    public String nameOf(ParameterType type, Long id, ReportScope scope) {
        List<Choice> found = choices("SELECT id, name FROM (" + source(type) + ") c WHERE id = :id", Map.of("id", new Bound("bigint", id)), scope);
        return found.isEmpty() ? null : found.getFirst().name();
    }

    private List<Choice> choices(String sql, Map<String, Bound> values, ReportScope scope) {
        return runner.run(sql, values, scope, CHOICES, SECONDS).rows().stream()
                .map(row -> new Choice(ReportCells.text(row[0]), ReportCells.text(row[1]))).toList();
    }

    private static String source(ParameterType type) {
        String source = SOURCES.get(type);
        if (source == null) {
            throw new IllegalArgumentException("This filter has no list.");
        }
        return source;
    }
}
