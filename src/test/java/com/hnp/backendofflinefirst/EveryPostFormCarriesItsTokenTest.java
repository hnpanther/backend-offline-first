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
 * Thymeleaf writes the CSRF token into a form only when it writes the form's address. A dialog
 * whose script fills in a plain {@code action=""} therefore posts without one and is refused — and
 * a test that posts with {@code csrf()} never sees it. Found live on 2026-12-24.
 */
class EveryPostFormCarriesItsTokenTest {

    private static final Pattern COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    private static final Pattern FORM = Pattern.compile("<form\\b([^>]*)>(.*?)</form>", Pattern.DOTALL);

    @Test
    void everyFormThatPostsHasItsAddressWrittenByThymeleafOrNamesTheTokenItself() throws IOException {
        List<String> without = new ArrayList<>();
        int posts = 0;
        try (var files = Files.walk(Path.of("src/main/resources/templates"))) {
            for (Path file : files.filter(path -> path.toString().endsWith(".html")).toList()) {
                Matcher form = FORM.matcher(COMMENT.matcher(Files.readString(file)).replaceAll(""));
                while (form.find()) {
                    if (!form.group(1).toLowerCase().contains("method=\"post\"")) {
                        continue;
                    }
                    posts++;
                    if (!form.group(1).contains("th:action") && !form.group(2).contains("_csrf")) {
                        without.add(file.getFileName() + ": <form" + form.group(1) + ">");
                    }
                }
            }
        }
        assertThat(posts).isGreaterThan(50);
        assertThat(without).isEmpty();
    }
}
