package com.hnp.backendofflinefirst.deploy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The files an installer copies ({@code deploy/**}{@code /*.env.example}) are the only list of settings
 * that person sees. They used to name about a third of what the application reads, and nothing
 * noticed a setting added without them. The rule this enforces: a variable the application or a
 * compose file reads is in its example file, with a comment and a {@code # Default:} line that says
 * the default actually used.
 */
class DeployEnvExampleTest {

    private static final Path PROPERTIES = Path.of("src/main/resources/application.properties");
    private static final Path APP_EXAMPLE = Path.of("deploy/app/app.env.example");

    private static final String DEFAULT_MARK = "# Default: ";
    private static final Pattern ASSIGNMENT = Pattern.compile("^#?([A-Z][A-Z0-9_]*)=.*$");
    /** {@code name=${ENV:default}}; the default may itself be one placeholder. */
    private static final Pattern PROPERTY =
            Pattern.compile("^([a-z][\\w.-]*)=\\$\\{([A-Z0-9_]+):(.*)}$");
    /** One written with two dollar signs is for the shell inside the container, not for compose. */
    private static final Pattern COMPOSE_VARIABLE = Pattern.compile("(?<!\\$)\\$\\{([A-Z0-9_]+):-([^}]*)}");
    private static final Pattern APPLICATION_KEY = Pattern.compile("\\$\\{(app\\.[\\w.-]+)");

    @Test
    void everySettingOfTheApplicationIsInTheExampleWithItsRealDefault() throws IOException {
        Map<String, String> example = defaultsIn(APP_EXAMPLE);
        List<String> problems = new ArrayList<>();
        for (Setting setting : settings()) {
            String documented = example.get(setting.variable());
            if (documented == null) {
                problems.add(setting.variable() + " is missing (" + setting.property() + ")");
            } else if (!documented.equals(setting.defaultInWords())) {
                problems.add(setting.variable() + " says «" + documented + "», the application uses «"
                        + setting.defaultInWords() + "»");
            }
        }
        assertThat(problems).as("add or correct them in " + APP_EXAMPLE).isEmpty();
    }

    /** A setting read by Java alone has no line an installer or this test could find. */
    @Test
    void everyApplicationKeyReadByTheCodeIsDeclaredInApplicationProperties() throws IOException {
        String declared = Files.readString(PROPERTIES);
        Set<String> undeclared = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                Matcher key = APPLICATION_KEY.matcher(Files.readString(file));
                while (key.find()) {
                    if (!declared.contains("\n" + key.group(1) + "=")) {
                        undeclared.add(key.group(1));
                    }
                }
            }
        }
        assertThat(undeclared).isEmpty();
    }

    /** The guide pairs each variable with its property name; a Windows installation copies the second. */
    @Test
    void theSettingsTablesOfTheGuideNameRealPairs() throws IOException {
        Map<String, String> real = new LinkedHashMap<>();
        settings().forEach(setting -> real.put(setting.variable(), setting.property()));
        Matcher row = Pattern.compile("(?m)^\\|(?:[^|`]*\\|)? `([A-Z][A-Z0-9_]+)` \\| `([a-z][\\w.-]+)` \\|")
                .matcher(Files.readString(Path.of("docs/deployment.md")));
        Map<String, String> documented = new LinkedHashMap<>();
        while (row.find()) {
            documented.put(row.group(1), row.group(2));
        }
        assertThat(documented).hasSizeGreaterThan(25)
                .containsKeys("APP_AUTH_JWT_SECRET", "SPRING_DATASOURCE_PASSWORD", "APP_OUTBOUND_SECRETS_KEY");
        assertThat(real).containsAllEntriesOf(documented);
    }

    @ParameterizedTest
    @CsvSource({
            "deploy/app/docker-compose.yml, deploy/app/.env.example",
            "deploy/postgres/docker-compose.yml, deploy/postgres/.env.example"})
    void everyVariableOfAComposeFileIsInTheExampleBesideIt(Path compose, Path exampleFile) throws IOException {
        Map<String, String> used = new LinkedHashMap<>();
        for (String line : Files.readAllLines(compose)) {
            if (line.strip().startsWith("#")) {
                continue;
            }
            Matcher variable = COMPOSE_VARIABLE.matcher(line);
            while (variable.find()) {
                used.put(variable.group(1), variable.group(2));
            }
        }
        assertThat(used).isNotEmpty();
        assertThat(defaultsIn(exampleFile)).isEqualTo(used);
    }

    @ParameterizedTest
    @CsvSource({"deploy/app/app.env.example", "deploy/app/.env.example",
            "deploy/postgres/postgres.env.example", "deploy/postgres/.env.example"})
    void everyVariableOfAnExampleIsExplained(Path exampleFile) throws IOException {
        List<String> lines = Files.readAllLines(exampleFile);
        List<String> bare = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Matcher assignment = ASSIGNMENT.matcher(lines.get(i));
            if (assignment.matches() && (i == 0 || !lines.get(i - 1).startsWith(DEFAULT_MARK))) {
                bare.add(assignment.group(1));
            }
        }
        assertThat(bare).as("no «# Default:» line directly above").isEmpty();
    }

    private static List<Setting> settings() throws IOException {
        List<Setting> settings = new ArrayList<>();
        for (String line : Files.readAllLines(PROPERTIES)) {
            Matcher property = PROPERTY.matcher(line);
            if (property.matches()) {
                settings.add(new Setting(property.group(1), property.group(2), property.group(3)));
            }
        }
        assertThat(settings).hasSizeGreaterThan(50);
        return settings;
    }

    private static Map<String, String> defaultsIn(Path exampleFile) throws IOException {
        Map<String, String> defaults = new LinkedHashMap<>();
        String last = null;
        for (String line : Files.readAllLines(exampleFile)) {
            Matcher assignment = ASSIGNMENT.matcher(line);
            if (line.startsWith(DEFAULT_MARK)) {
                last = line.substring(DEFAULT_MARK.length()).strip();
            } else if (assignment.matches()) {
                defaults.put(assignment.group(1), last);
                last = null;
            }
        }
        return defaults;
    }

    private record Setting(String property, String variable, String defaultValue) {
        String defaultInWords() {
            if (defaultValue.isEmpty()) {
                return "(empty)";
            }
            Matcher fallback = Pattern.compile("^\\$\\{([A-Z0-9_]+):.*}$").matcher(defaultValue);
            return fallback.matches() ? "the value of " + fallback.group(1) : defaultValue;
        }
    }
}
