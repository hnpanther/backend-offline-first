package com.hnp.backendofflinefirst.reporting.schema;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.reporting.schema.Definitions.Owner;
import com.hnp.backendofflinefirst.reporting.schema.Definitions.Question;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads the definitions in four small queries; cheap enough to repeat before every run. */
@Component
@RequiredArgsConstructor
public class DefinitionReader {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final JdbcTemplate jdbc;

    public Definitions read() {
        return new Definitions(
                owners("""
                        SELECT d.id AS owner_id, d.title AS owner_name, f.id, f.field_key, f.label, f.data_type, f.unit, f.deleted,
                               f.validation::text AS validation,
                               (SELECT string_agg(DISTINCT lower(old ->> 'dataType'), ',')
                                  FROM form_schema_versions v CROSS JOIN LATERAL jsonb_array_elements(v.fields) old
                                 WHERE v.form_definition_id = d.id AND old ->> 'key' = f.field_key
                                   AND lower(old ->> 'dataType') <> lower(f.data_type)) AS formerly
                          FROM form_definitions d LEFT JOIN form_fields f ON f.form_definition_id = d.id
                         ORDER BY d.id, f.id
                        """),
                owners("""
                        SELECT c.id AS owner_id, c.name AS owner_name, f.id, f.field_key, f.label, f.data_type, f.unit, f.deleted,
                               f.validation::text AS validation, NULL AS formerly
                          FROM asset_classes c JOIN field_definitions f ON f.class_id IN (c.id, c.parent_id)
                         ORDER BY c.id, f.class_id = c.id DESC, f.id
                        """),
                owners("""
                        SELECT t.id AS owner_id, t.name AS owner_name, f.id, f.field_key, f.label, f.data_type, f.unit, f.deleted,
                               f.validation::text AS validation, NULL AS formerly
                          FROM log_sheet_templates t JOIN log_sheet_fields f ON f.template_id = t.id
                         ORDER BY t.id, f.id
                        """));
    }

    private List<Owner> owners(String sql) {
        Map<Long, Owner> owners = new LinkedHashMap<>();
        jdbc.query(sql, rs -> {
            Owner owner = owners.computeIfAbsent(rs.getLong("owner_id"), id -> new Owner(id, name(rs), new ArrayList<>()));
            String key = rs.getString("field_key");
            // A class's own parameter comes first and hides its parent's of the same key.
            if (key != null && owner.questions().stream().noneMatch(question -> question.key().equals(key))) {
                String formerly = rs.getString("formerly");
                owner.questions().add(new Question(rs.getLong("id"), key, rs.getString("label"),
                        rs.getString("data_type") == null ? "text" : rs.getString("data_type").toLowerCase(java.util.Locale.ROOT),
                        rs.getString("unit"), !rs.getBoolean("deleted"), json(rs.getString("validation")),
                        formerly == null ? List.of() : Arrays.stream(formerly.split(",")).sorted().toList()));
            }
        });
        return List.copyOf(owners.values());
    }

    private static String name(java.sql.ResultSet rs) {
        try {
            return rs.getString("owner_name");
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, Object> json(String text) {
        if (text == null) {
            return Map.of();
        }
        try {
            Map<String, Object> value = JSON.readValue(text, new TypeReference<>() {
            });
            return value == null ? Map.of() : value;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unreadable field settings", e);
        }
    }
}
