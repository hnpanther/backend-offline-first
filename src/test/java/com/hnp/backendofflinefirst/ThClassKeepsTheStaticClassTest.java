package com.hnp.backendofflinefirst;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code th:class} <b>replaces</b> the element's {@code class}; {@code th:classappend} adds to it.
 *
 * <p>A parameter line on a form filing's page carried both, so the page got {@code class="is-warning"}
 * without {@code line-reading-row}: no grid, and value, unit, range and status ran together in the first
 * column. No text assertion can see that, because every word is still on the page.
 */
class ThClassKeepsTheStaticClassTest {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates");
    private static final Pattern COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    private static final Pattern TAG = Pattern.compile("<[a-zA-Z](?:\"[^\"]*\"|[^\">])*>");
    private static final Pattern STATIC_CLASS = Pattern.compile("\\sclass=\"");

    @Test
    void noElementHasBoth() throws IOException {
        List<String> found = new ArrayList<>();
        List<Path> templates;
        try (var files = Files.walk(TEMPLATES)) {
            templates = files.filter(path -> path.toString().endsWith(".html")).toList();
        }
        assertThat(templates).isNotEmpty();
        for (Path template : templates) {
            Matcher tag = TAG.matcher(COMMENT.matcher(Files.readString(template)).replaceAll(""));
            while (tag.find()) {
                if (tag.group().contains("th:class=\"") && STATIC_CLASS.matcher(tag.group()).find()) {
                    found.add(template + ": " + tag.group());
                }
            }
        }
        assertThat(found).as("use th:classappend beside a static class").isEmpty();
    }
}
