package com.hnp.backendofflinefirst.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** «Where to look for a matter» in docs/architecture.md is only worth reading while every name in it opens. */
class CodeMapTest {

    private static final Pattern CODE = Pattern.compile("`([^`]+)`");
    private static final Pattern CLASS = Pattern.compile("[A-Z][A-Za-z0-9]+");
    private static final Pattern TABLE = Pattern.compile("[a-z]+(_[a-z]+)+");

    @Test
    void everyNameInTheMapExists() throws IOException {
        String document = Files.readString(Path.of("docs/architecture.md"));
        int from = document.indexOf("# 7. Where to look for a matter");
        int to = document.indexOf("\n# 8.", from);
        assertThat(from).isPositive();
        assertThat(to).isGreaterThan(from);

        Set<String> files = files("src/main/java", "src/main/resources/templates", "src/main/resources/static/js", "src/test/java");
        String migrations = read("src/main/resources/db/migration");
        List<String> rows = document.substring(from, to).lines().filter(line -> line.startsWith("|")).toList();
        assertThat(rows).hasSizeGreaterThan(40);

        Set<String> missing = new TreeSet<>();
        for (String row : rows) {
            CODE.matcher(row).results().map(match -> match.group(1)).forEach(name -> {
                boolean found = !CLASS.matcher(name).matches() && !name.endsWith(".html") && !name.endsWith(".js")
                        || files.contains(CLASS.matcher(name).matches() ? name + ".java" : name);
                boolean known = !TABLE.matcher(name).matches() || migrations.contains(name);
                if (!found || !known) {
                    missing.add(name);
                }
            });
        }
        assertThat(missing).as("names docs/architecture.md §7 sends a reader to, and that do not exist").isEmpty();
    }

    private static Set<String> files(String... roots) throws IOException {
        Set<String> out = new TreeSet<>();
        for (String root : roots) {
            try (Stream<Path> walk = Files.walk(Path.of(root))) {
                walk.filter(Files::isRegularFile).forEach(file -> out.add(file.getFileName().toString()));
            }
        }
        return out;
    }

    private static String read(String root) throws IOException {
        try (Stream<Path> walk = Files.walk(Path.of(root))) {
            return walk.filter(Files::isRegularFile).map(file -> {
                try {
                    return Files.readString(file);
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }).collect(Collectors.joining("\n"));
        }
    }
}
