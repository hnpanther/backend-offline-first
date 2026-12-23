package com.hnp.backendofflinefirst.reporting.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.reporting.domain.ReportChart;
import com.hnp.backendofflinefirst.reporting.domain.ReportParameter;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/** Ready-made reports to start from ({@code reporting/samples.json}); a test runs every one of them. */
@Component
public class ReportSamples {

    public record Sample(String id, String title, String description, List<String> lines, List<ReportParameter> parameters, ReportChart chart) {
        public String sql() {
            return String.join("\n", lines);
        }
    }

    private final List<Sample> samples;

    public ReportSamples() {
        try (InputStream in = new ClassPathResource("reporting/samples.json").getInputStream()) {
            samples = List.copyOf(new ObjectMapper().readValue(in, new TypeReference<List<Sample>>() {
            }));
        } catch (IOException e) {
            throw new IllegalStateException("The sample reports could not be read", e);
        }
    }

    public List<Sample> all() {
        return samples;
    }

    /** Null when there is no such sample: the author starts with an empty page. */
    public Sample find(String id) {
        return samples.stream().filter(sample -> sample.id().equals(id)).findFirst().orElse(null);
    }
}
