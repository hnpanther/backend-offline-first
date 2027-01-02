package com.hnp.backendofflinefirst.reporting;

import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.reporting.domain.ParameterType;
import com.hnp.backendofflinefirst.reporting.domain.ReportParameter;
import com.hnp.backendofflinefirst.reporting.entity.CustomReport;
import com.hnp.backendofflinefirst.reporting.query.ReportCells;
import com.hnp.backendofflinefirst.reporting.query.ReportResult;
import com.hnp.backendofflinefirst.reporting.query.ReportRunException;
import com.hnp.backendofflinefirst.reporting.query.ReportRunner;
import com.hnp.backendofflinefirst.reporting.query.ReportScope;
import com.hnp.backendofflinefirst.reporting.schema.DropReportViewsBeforeMigration;
import com.hnp.backendofflinefirst.reporting.schema.ReportSchemaService;
import com.hnp.backendofflinefirst.reporting.schema.ReportView;
import com.hnp.backendofflinefirst.reporting.service.ReportBuilderService;
import com.hnp.backendofflinefirst.reporting.service.ReportBuilderService.Draft;
import com.hnp.backendofflinefirst.reporting.service.ReportFilters;
import com.hnp.backendofflinefirst.reporting.service.ReportReviewService;
import com.hnp.backendofflinefirst.reporting.service.ReportSamples;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.security.AppUserDetails;
import com.hnp.backendofflinefirst.security.Capabilities;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.util.DateUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Custom reports (V78, roadmap §75) in a database server of their own, set up as production is: an owner that
 * is not a superuser, and the read-only role made by {@code deploy/postgres/report-role.sql} itself.
 *
 * <p>The rows are committed, because a report reads them on another connection.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CustomReportIntegrationTest {

    private static final String DATABASE = "custom_reports";
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("postgres_test").withUsername("test").withPassword("test");
    private static final ReportScope NOBODY = new ReportScope(false, Set.of());

    static {
        POSTGRES.start();
        sql("CREATE ROLE report_app LOGIN PASSWORD 'app' NOSUPERUSER");
        sql("CREATE DATABASE " + DATABASE + " OWNER report_app");
        // The script reads the owner of public.users, so the table has to be there: the first migration run.
        org.flywaydb.core.Flyway.configure().dataSource(url(), "report_app", "app").locations("classpath:db/migration")
                .baselineOnMigrate(true).baselineVersion("1").load().migrate();
        role("first-password");
        role("report-password");
    }

    @DynamicPropertySource
    static void ownDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", CustomReportIntegrationTest::url);
        registry.add("spring.datasource.username", () -> "report_app");
        registry.add("spring.datasource.password", () -> "app");
        registry.add("app.sql-reports.enabled", () -> "true");
        registry.add("app.sql-reports.datasource.password", () -> "report-password");
        registry.add("app.sql-reports.concurrent-runs", () -> "1");
        registry.add("app.sql-reports.screen-rows", () -> "50");
        registry.add("app.sql-reports.view-check-ms", () -> "86400000");
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired ReportRunner runner;
    @Autowired ReportSchemaService schema;
    @Autowired ReportBuilderService builder;
    @Autowired ReportReviewService review;
    @Autowired ReportFilters filters;
    @Autowired ReportSamples samples;
    @Autowired FormDefinitionService forms;
    @Autowired FormFieldService formFields;
    @Autowired UserRepository users;
    @Autowired WebApplicationContext context;

    MockMvc mvc;
    long unitA;
    long unitB;
    long pumpA;
    long pumpB;
    long roundA;
    long roundB;
    FormDefinition form;
    User reader;
    User author;
    long readerRole;

    @BeforeEach
    void seed() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String stamp = Long.toString(System.nanoTime(), 36);
        unitA = id("INSERT INTO operational_units (code, name) VALUES (?, 'واحد الف') RETURNING id", "A-" + stamp);
        unitB = id("INSERT INTO operational_units (code, name) VALUES (?, 'واحد ب') RETURNING id", "B-" + stamp);
        author = person("author-" + stamp);
        reader = person("reader-" + stamp);
        jdbc.update("INSERT INTO unit_operators (unit_id, user_id) VALUES (?, ?)", unitA, reader.getId());
        readerRole = id("INSERT INTO roles (code, name) VALUES (?, 'خوانندهٔ گزارش') RETURNING id", "R" + stamp);
        jdbc.update("INSERT INTO user_roles (user_id, role_id) VALUES (?, ?)", reader.getId(), readerRole);

        long classId = id("INSERT INTO asset_classes (name) VALUES (?) RETURNING id", "پمپ " + stamp);
        jdbc.update("INSERT INTO field_definitions (class_id, field_key, label, unit, data_type, required, deleted, synced) VALUES (?, 'temp', 'دما', '°C', 'number', false, false, false)", classId);
        pumpA = asset(classId, unitA, "P-A-" + stamp);
        pumpB = asset(classId, unitB, "P-B-" + stamp);
        roundA = round(unitA, "SUBMITTED");
        roundB = round(unitB, "APPROVED");
        entry(roundA, pumpA, classId, "{\"temp\":\"71.5\"}", "DANGER", "[\"temp\"]");
        entry(roundB, pumpB, classId, "{\"temp\":40}", "OK", "[]");
        entry(roundA, pumpB, classId, "{}", null, "[]");

        actAs(author, Set.of(Capabilities.SCOPE_PLANT_WIDE, "GET:/report-builder", "POST:/report-builder", "GET:/custom-reports"));
        form = forms.create("F-" + stamp, "فرم خرابی", null, List.of(unitA, unitB), true);
        formFields.create(form.getId(), "cause", "علت", "text", null, false, Map.of(), 10);
        filing(unitA, "SUBMITTED", "{\"cause\":\"نشتی\"}");
        filing(unitB, "SUBMITTED", "{\"cause\":\"لرزش\"}");
        filing(unitA, "DRAFT", "{\"cause\":\"پیش‌نویس\"}");
        filing(unitA, "VOIDED", "{\"cause\":\"باطل\"}");
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ the views

    @Test
    @DisplayName("every view is built, answers in every scope, and shows a reader without a unit nothing")
    void everyViewAnswersInEveryScope() {
        List<ReportView> views = schema.reconcile() == null ? List.of() : schema.views();
        assertThat(schema.failures()).isEmpty();
        assertThat(views).extracting(ReportView::name).contains("rounds", "readings", "filings", "form_" + form.getId());
        for (ReportView view : views) {
            long all = count(view.name(), ReportScope.ALL);
            long a = count(view.name(), new ReportScope(false, Set.of(unitA)));
            assertThat(a).as(view.name()).isLessThanOrEqualTo(all);
            assertThat(count(view.name(), NOBODY)).as("%s without a unit", view.name()).isZero();
            // Every column is really computable, not only the ones a report happens to use.
            assertThat(run("SELECT * FROM " + view.name(), ReportScope.ALL).columns()).as(view.name())
                    .containsExactlyElementsOf(view.columns().stream().map(column -> column.name()).toList());
        }
    }

    @Test
    @DisplayName("a unit sees its own rounds, readings and filings; a draft, a voided filing and an unread asset are no data")
    void aUnitSeesItsOwn() {
        ReportScope a = new ReportScope(false, Set.of(unitA));
        assertThat(column("SELECT round_id FROM rounds WHERE round_id IN (" + roundA + "," + roundB + ")", a)).containsExactly(String.valueOf(roundA));
        ReportResult readings = run("SELECT asset_id, value_number, value_text, parameter_label, parameter_unit, is_breach FROM readings", a);
        assertThat(readings.rows()).hasSize(1);
        assertThat(cells(readings)).containsExactly(String.valueOf(pumpA), "71.5", "71.5", "دما", "°C", "بله");
        assertThat(column("SELECT q_cause FROM form_" + form.getId(), a)).containsExactly("نشتی");
        assertThat(column("SELECT q_cause FROM form_" + form.getId() + " ORDER BY 1", ReportScope.ALL)).containsExactlyInAnyOrder("نشتی", "لرزش");
        assertThat(column("SELECT is_read FROM round_assets WHERE round_id = " + roundA + " ORDER BY asset_id", a)).containsExactly("بله", "خیر");
    }

    @Test
    @DisplayName("a filing referred to another unit is data for both units, and its unit answer has a name, a code and an id")
    void aReferredFiling() {
        formFields.create(form.getId(), "team", "واحد مسئول", "unit", null, false, Map.of(), 20);
        filing(unitA, "SUBMITTED", "{\"cause\":\"ارجاع\",\"team\":{\"type\":\"unit\",\"unitId\":" + unitB + ",\"code\":\"B\",\"name\":\"واحد ب\"}}");
        long id = jdbc.queryForObject("SELECT max(id) FROM form_submissions", Long.class);
        jdbc.update("UPDATE form_submissions SET follow_up_unit_id = ? WHERE id = ?", unitB, id);
        schema.reconcile();
        assertThat(schema.failures()).isEmpty();
        String text = "SELECT q_team, q_team_code, q_team_id, follow_up_unit_id, follow_up_unit_name FROM form_" + form.getId() + " WHERE filing_id = " + id;
        for (long unit : new long[]{unitA, unitB}) {
            assertThat(cells(run(text, new ReportScope(false, Set.of(unit))))).containsExactly("واحد ب", "B", "" + unitB, "" + unitB, "واحد ب");
        }
        AbstractPostgresIntegrationTest.purge(jdbc, "DELETE FROM form_submissions WHERE id = ?", id);
    }

    @Test
    @DisplayName("a filing's state reads as on its page under every approval policy; a draft and a voided one are not data")
    void theStateOfAFilingReadsAsOnItsPage() {
        var labels = new com.hnp.backendofflinefirst.util.FormSubmissionViewHelper();
        for (var status : com.hnp.backendofflinefirst.domain.FormSubmissionStatus.values()) {
            for (String policy : java.util.Arrays.asList("NONE", "OPTIONAL", "REQUIRED", null)) {
                filing(unitA, status.name(), "{}");
                long id = jdbc.queryForObject("SELECT max(id) FROM form_submissions", Long.class);
                jdbc.update("UPDATE form_submissions SET approval_policy = ? WHERE id = ?", policy, id);
                List<String> shown = column("SELECT status_label FROM filings WHERE filing_id = " + id, ReportScope.ALL);
                boolean isData = status == com.hnp.backendofflinefirst.domain.FormSubmissionStatus.SUBMITTED
                        || status == com.hnp.backendofflinefirst.domain.FormSubmissionStatus.APPROVED;
                assertThat(shown).as(status + " under " + policy)
                        .isEqualTo(isData ? List.of(labels.statusLabelOf(status, policy)) : List.of());
                AbstractPostgresIntegrationTest.purge(jdbc, "DELETE FROM form_submissions WHERE id = ?", id);
            }
        }
    }

    @Test
    @DisplayName("without the run's own token a view is empty, whatever the session claims")
    void aConnectionWithoutAScopeReadsNothing() throws Exception {
        schema.ensureCurrent();
        try (var connection = java.sql.DriverManager.getConnection(url(), "offline_first_report", "report-password"); var statement = connection.createStatement()) {
            for (String token : List.of("", "guess")) {
                statement.execute("SET app.report_token = '" + token + "'");
                try (var rows = statement.executeQuery("SELECT count(*) FROM report.rounds")) {
                    rows.next();
                    assertThat(rows.getLong(1)).isZero();
                }
            }
            for (String forbidden : List.of("SELECT * FROM public.users", "SELECT * FROM public.custom_report_scopes", "SELECT * FROM report._parameters",
                    "INSERT INTO public.custom_report_scopes SELECT 1", "CREATE TABLE report.mine (a int)", "CREATE TEMP TABLE mine (a int)", "SET ROLE report_app")) {
                assertThatThrownBy(() -> statement.execute(forbidden)).as(forbidden).isInstanceOf(java.sql.SQLException.class);
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM custom_report_scopes", Long.class)).as("a run leaves no scope behind").isZero();
    }

    @Test
    @DisplayName("Jalali dates of the views are the panel's own, for every day of two centuries")
    void jalaliDatesAgreeWithThePanel() {
        run("SELECT 1", ReportScope.ALL);
        List<Map<String, Object>> days = jdbc.queryForList("SELECT d::date AS day, report.jalali_date(d::date::timestamp AT TIME ZONE 'Asia/Tehran') AS text, "
                + "report.jalali_month(d::date::timestamp AT TIME ZONE 'Asia/Tehran') AS month FROM generate_series(date '1921-03-21', date '2121-03-20', interval '1 day') d");
        assertThat(days).hasSizeGreaterThan(73_000);
        for (Map<String, Object> row : days) {
            LocalDate day = ((java.sql.Date) row.get("day")).toLocalDate();
            String expected = DateUtils.jalaliDate(day.atStartOfDay(DateUtils.TEHRAN).toInstant().toEpochMilli());
            assertThat(row.get("text")).as(day.toString()).isEqualTo(expected);
            assertThat(expected).startsWith(row.get("month") + "/");
        }
    }

    // ------------------------------------------------------------------ the views follow the application

    @Test
    @DisplayName("a new question is a column at the next run; a removed one stays readable; a changed heading never renames a column")
    void theViewsFollowTheForm() {
        String view = "form_" + form.getId();
        assertThat(columnsOf(view)).contains("q_cause").doesNotContain("q_cost");
        var cost = formFields.create(form.getId(), "cost", "هزینه", "number", null, false, Map.of(), 20);
        assertThat(columnsOf(view)).contains("q_cause", "q_cost");
        filing(unitA, "SUBMITTED", "{\"cost\":\"۱۲\"}");
        assertThat(column("SELECT q_cost + 1 FROM " + view + " WHERE q_cost IS NOT NULL", ReportScope.ALL)).as("a number is a number").containsExactly("13");
        formFields.setDeleted(form.getId(), cost.getId(), true);
        assertThat(columnsOf(view)).as("answers already given stay in reports").contains("q_cost");
    }

    @Test
    @DisplayName("a migration may change a column a view reads: the views are dropped before it and come back at the next run")
    void aMigrationIsNeverBlockedByAView(@org.junit.jupiter.api.io.TempDir java.nio.file.Path migrations) throws Exception {
        run("SELECT 1 FROM rounds", ReportScope.ALL);
        String change = "ALTER TABLE operational_units ALTER COLUMN name TYPE text";
        assertThatThrownBy(() -> jdbc.execute(change)).as("a view does block it").hasMessageContaining("view");
        java.nio.file.Files.writeString(migrations.resolve("V9001__widen.sql"), change + ";");
        java.nio.file.Files.writeString(migrations.resolve("V9002__narrow.sql"), "ALTER TABLE operational_units ALTER COLUMN name TYPE varchar(255);");
        org.flywaydb.core.Flyway.configure().dataSource(url(), "report_app", "app").locations("filesystem:" + migrations).table("another_history")
                .baselineOnMigrate(true).baselineVersion("9000").callbacks(new DropReportViewsBeforeMigration()).load().migrate();
        assertThat(count("units", ReportScope.ALL)).as("the next run finds them again").isGreaterThanOrEqualTo(2);
        assertThat(schema.reconcile()).as("and then there is nothing to do").isEmpty();
        assertThat(schema.failures()).isEmpty();
    }

    @Test
    @DisplayName("a form being filled does not wait for the views, and a locked table only postpones them")
    void aLockedTableDoesNotBlockTheReport() throws Exception {
        run("SELECT 1 FROM rounds", ReportScope.ALL);
        formFields.create(form.getId(), "late", "دیرآمده", "text", null, false, Map.of(), 30);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread writer = new Thread(() -> {
            try (var connection = java.sql.DriverManager.getConnection(url(), "report_app", "app"); var statement = connection.createStatement()) {
                connection.setAutoCommit(false);
                statement.execute("LOCK TABLE form_submissions IN ROW EXCLUSIVE MODE");
                locked.countDown();
                release.await(20, TimeUnit.SECONDS);
                connection.rollback();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        writer.start();
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
        try {
            long before = System.nanoTime();
            assertThat(columnsOf("form_" + form.getId())).as("writers and view building do not conflict").contains("q_late");
            assertThat(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - before)).isLessThan(10);
        } finally {
            release.countDown();
            writer.join();
        }
    }

    // ------------------------------------------------------------------ running

    @Test
    @DisplayName("every sample report runs, for the whole plant and for one unit")
    void theSamplesRun() {
        for (ReportSamples.Sample sample : samples.all()) {
            Map<String, String> values = filters.filled(sample.parameters(), Map.of(), false);
            sample.parameters().forEach(parameter -> {
                if (parameter.required() && values.get(parameter.name()).isBlank()) {
                    values.put(parameter.name(), parameter.type() == ParameterType.ASSET ? String.valueOf(pumpA) : "temp");
                }
            });
            for (ReportScope scope : List.of(ReportScope.ALL, new ReportScope(false, Set.of(unitA)))) {
                ReportResult result = runner.run(sample.sql(), filters.bind(sample.parameters(), values), scope, 50, 15);
                assertThat(result.columns()).as(sample.id()).isNotEmpty();
                if (sample.chart() != null) {
                    assertThat(result.columns()).as(sample.id()).contains(sample.chart().labelColumn(), sample.chart().valueColumn());
                }
            }
        }
    }

    @Test
    @DisplayName("a date filter holds both of its days whole")
    void aDateFilterHoldsWholeDays() {
        List<ReportParameter> parameters = List.of(new ReportParameter("a", "از", ParameterType.DATE_FROM, true, null, List.of()),
                new ReportParameter("b", "تا", ParameterType.DATE_TO, true, null, List.of()));
        ReportResult result = runner.run("SELECT to_char(:a, 'YYYY-MM-DD HH24:MI') , to_char(:b, 'YYYY-MM-DD HH24:MI')",
                filters.bind(parameters, Map.of("a", "2026-03-21T09:10", "b", "2026-03-21T23:59")), ReportScope.ALL, 5, 5);
        assertThat(cells(result)).containsExactly("2026-03-21 00:00", "2026-03-22 00:00");
        assertThatThrownBy(() -> filters.bind(parameters, Map.of("a", "", "b", "2026-03-21T00:00"))).hasMessageContaining("«از»");
        assertThatThrownBy(() -> filters.bind(parameters, Map.of("a", "1' OR 1=1", "b", "2026-03-21T00:00"))).hasMessageContaining("«از»");
    }

    @Test
    @DisplayName("a wrong name is shown where the author wrote it; a slow report is stopped; a long one is cut and says so")
    void failuresAreNamed() {
        String text = "SELECT /* توضیح */ no_such_column FROM rounds";
        assertThatThrownBy(() -> run(text, ReportScope.ALL)).isInstanceOfSatisfying(ReportRunException.class,
                e -> assertThat(e.getPosition()).isEqualTo(text.indexOf("no_such_column") + 1));
        assertThatThrownBy(() -> runner.run("SELECT count(*) FROM generate_series(1, 100000000000)", Map.of(), ReportScope.ALL, 5, 1))
                .isInstanceOfSatisfying(ReportRunException.class, e -> assertThat(e.getOutcome()).isEqualTo(ReportRunException.Outcome.TIMEOUT));
        ReportResult cut = runner.run("SELECT * FROM generate_series(1, 100)", Map.of(), ReportScope.ALL, 10, 5);
        assertThat(cut.rows()).hasSize(10);
        assertThat(cut.more()).isTrue();
        assertThatThrownBy(() -> run("WITH x AS (DELETE FROM public.users RETURNING 1) SELECT * FROM x", ReportScope.ALL)).isInstanceOf(ReportRunException.class);
        assertThatThrownBy(() -> run("SELECT * FROM public.users", ReportScope.ALL)).isInstanceOf(ReportRunException.class);
        assertThat(count("rounds", ReportScope.ALL)).as("a failed run frees its place").isPositive();
    }

    // ------------------------------------------------------------------ who may read what

    @Test
    @DisplayName("a report reaches a role only once it is given and published, and shows each reader their own units")
    void publishingAndScope() throws Exception {
        CustomReport report = builder.create(draft("گزارش دما", "SELECT unit_name AS \"واحد\", value_number AS \"دما\" FROM readings WHERE asset_id IN (" + pumpA + "," + pumpB + ") ORDER BY 2"));
        Long version = builder.versionsOf(report.getId()).getFirst().getId();
        assertThat(pageOf(report)).doesNotContain("71.5");

        actAs(author, Set.of(Capabilities.SCOPE_PLANT_WIDE));
        builder.share(report.getId(), List.of(readerRole), false);
        builder.publish(report.getId(), version);
        assertThat(pageOf(report)).contains("71.5", "واحد الف", "فقط اطلاعات واحدهای شما").doesNotContain("واحد ب");
        assertThat(mvc.perform(get("/custom-reports").with(user(readerDetails()))).andReturn().getResponse().getContentAsString()).contains("گزارش دما");

        actAs(author, Set.of(Capabilities.SCOPE_PLANT_WIDE));
        builder.share(report.getId(), List.of(readerRole), true);
        assertThat(pageOf(report)).contains("71.5", "واحد ب", "شامل همهٔ واحدهاست");

        actAs(author, Set.of(Capabilities.SCOPE_PLANT_WIDE));
        builder.share(report.getId(), List.of(), false);
        assertThat(pageOf(report)).as("a role taken away closes it").doesNotContain("71.5");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM custom_report_runs WHERE report_id = ? AND username = ?", Long.class, report.getId(), reader.getUsername())).isEqualTo(2);
    }

    @Test
    @DisplayName("readers keep the published version while the author edits, and a version that does not run is not published")
    void aDraftNeverReachesReaders() throws Exception {
        CustomReport report = published("نسخه‌ها", "SELECT 'نسخهٔ یک' AS a");
        builder.save(report.getId(), draft("نسخه‌ها", "SELECT 'نسخهٔ دو' AS a"));
        assertThat(pageOf(report)).contains("نسخهٔ یک").doesNotContain("نسخهٔ دو");
        actAs(author, Set.of(Capabilities.SCOPE_PLANT_WIDE));
        builder.save(report.getId(), draft("نسخه‌ها", "SELECT nothing FROM rounds"));
        Long broken = builder.versionsOf(report.getId()).getFirst().getId();
        assertThatThrownBy(() -> builder.publish(report.getId(), broken)).isInstanceOf(RuntimeException.class);
        assertThat(pageOf(report)).contains("نسخهٔ یک");
    }

    @Test
    @DisplayName("a question that changes its type stops the reports that read it until their author looks")
    void aChangedQuestionStopsItsReports() throws Exception {
        String view = "form_" + form.getId();
        CustomReport uses = published("علت‌ها", "SELECT q_cause AS a FROM " + view);
        CustomReport everything = published("همهٔ ستون‌ها", "SELECT * FROM " + view);
        CustomReport other = published("لاگ‌شیت‌ها", "SELECT count(*) AS a FROM rounds");
        review.review();
        assertThat(pageOf(uses)).contains("نشتی");
        jdbc.update("UPDATE form_fields SET data_type = 'number' WHERE form_definition_id = ? AND field_key = 'cause'", form.getId());
        assertThat(pageOf(uses)).as("closed at once, before the check has come round").contains("بازبینی").doesNotContain("نشتی");
        run("SELECT 1", ReportScope.ALL);
        review.review();
        assertThat(builder.require(everything.getId()).isReviewBlocking()).isTrue();
        assertThat(builder.require(uses.getId()).isReviewBlocking()).isTrue();
        assertThat(builder.require(other.getId()).getReviewNote()).isNull();
        assertThat(pageOf(uses)).contains("بازبینی").doesNotContain("نشتی");
    }

    @Test
    @DisplayName("the pages are closed without their authority, and the file, the print page and the pickers keep the same scope")
    void thePages() throws Exception {
        CustomReport report = builder.create(new Draft("با فیلتر", null, null, "SELECT unit_name AS \"واحد\" FROM units WHERE (:unit IS NULL OR unit_id = ANY (:unit_ids)) ORDER BY 1",
                List.of(new ReportParameter("unit", "واحد", ParameterType.UNIT, false, null, List.of())), null));
        builder.share(report.getId(), List.of(readerRole), false);
        builder.publish(report.getId(), builder.versionsOf(report.getId()).getFirst().getId());
        String base = "/custom-reports/" + report.getId();
        for (String url : List.of(base + "/print?run=1", base + "/choices/unit?q=")) {
            assertThat(text(url)).as(url).contains("واحد الف").doesNotContain("واحد ب");
        }
        assertThat(text(base + "?run=1&f_unit=" + unitB)).as("another unit's id in the address").doesNotContain("<bdi>واحد ب</bdi>");
        byte[] file = mvc.perform(get(base + "/export?run=1").with(user(readerDetails()))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var book = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(file))) {
            assertThat(book.getSheetAt(0).getLastRowNum()).isEqualTo(1);
            assertThat(book.getSheetAt(0).getRow(1).getCell(0).getStringCellValue()).isEqualTo("واحد الف");
        }
        for (String url : List.of("/report-builder", "/report-builder/new", "/report-builder/runs", "/report-builder/" + report.getId())) {
            assertThat(mvc.perform(get(url).with(user(readerDetails()))).andReturn().getResponse().getStatus()).as(url).isNotEqualTo(200);
            assertThat(mvc.perform(get(url).with(user(authorDetails()))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).as(url).contains("ساخت گزارش");
        }
        String body = "{\"queryText\":\"SELECT unit_name AS \\\"واحد\\\" FROM units ORDER BY 1\",\"parameters\":[],\"values\":{},\"unitId\":" + unitB + "}";
        String tested = mvc.perform(post("/report-builder/test").contentType("application/json").content(body).with(csrf()).with(user(authorDetails())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(tested).contains("واحد ب").doesNotContain("واحد الف");
        assertThat(mvc.perform(post("/report-builder/test").contentType("application/json").content(body).with(csrf()).with(user(readerDetails())))
                .andReturn().getResponse().getStatus()).isNotEqualTo(200);
        for (String url : List.of("/custom-reports/export", "/report-builder/export", "/report-builder/runs/export")) {
            byte[] list = mvc.perform(get(url).with(user(authorDetails()))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
            try (var book = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(list))) {
                assertThat(book.getSheetAt(0).getRow(0).getCell(0).getStringCellValue()).as(url).isEqualTo("شناسه");
            }
        }
        // A report can be given to a role that may not open the page of reports; the author is told so.
        String closed = "صفحهٔ گزارش‌ها برای این نقش باز نیست";
        String editor = mvc.perform(get("/report-builder/" + report.getId()).with(user(authorDetails()))).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        Integer without = jdbc.queryForObject("SELECT count(*) FROM roles r WHERE NOT EXISTS (SELECT 1 FROM role_permissions rp JOIN permissions p ON p.id = rp.permission_id WHERE rp.role_id = r.id AND p.code = 'GET:/custom-reports')", Integer.class);
        assertThat(without).isPositive();
        assertThat(editor.split(closed, -1)).hasSize(without + 1);
    }

    // ------------------------------------------------------------------

    private Draft draft(String title, String text) {
        return new Draft(title, null, null, text, List.of(), null);
    }

    private CustomReport published(String title, String text) {
        CustomReport report = builder.create(draft(title, text));
        builder.share(report.getId(), List.of(readerRole), false);
        builder.publish(report.getId(), builder.versionsOf(report.getId()).getFirst().getId());
        return report;
    }

    private String pageOf(CustomReport report) throws Exception {
        return text("/custom-reports/" + report.getId());
    }

    private String text(String url) throws Exception {
        String text = mvc.perform(get(url).with(user(readerDetails()))).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        actAs(author, Set.of(Capabilities.SCOPE_PLANT_WIDE));
        return text;
    }

    private AppUserDetails readerDetails() {
        return new AppUserDetails(reader, Set.of("READER"), Set.of("GET:/custom-reports"));
    }

    private AppUserDetails authorDetails() {
        return new AppUserDetails(author, Set.of("ADMIN"), Set.of(Capabilities.SCOPE_PLANT_WIDE, "GET:/custom-reports", "GET:/report-builder", "POST:/report-builder"));
    }

    private void actAs(User user, Set<String> authorities) {
        AppUserDetails details = new AppUserDetails(user, Set.of("ADMIN"), authorities);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private ReportResult run(String text, ReportScope scope) {
        return runner.run(text, Map.of(), scope, 50, 15);
    }

    private long count(String view, ReportScope scope) {
        return Long.parseLong(cells(run("SELECT count(*) FROM " + view, scope)).getFirst());
    }

    private List<String> columnsOf(String view) {
        return run("SELECT * FROM " + view, NOBODY).columns();
    }

    private List<String> column(String text, ReportScope scope) {
        return run(text, scope).rows().stream().map(row -> ReportCells.text(row[0])).toList();
    }

    private static List<String> cells(ReportResult result) {
        List<String> cells = new ArrayList<>();
        for (Object cell : result.rows().getFirst()) {
            cells.add(ReportCells.text(cell));
        }
        return cells;
    }

    private long id(String text, Object... values) {
        return jdbc.queryForObject(text, Long.class, values);
    }

    private User person(String name) {
        long id = id("INSERT INTO users (username, password_hash, personnel_code, full_name, active) VALUES (?, 'x', ?, ?, true) RETURNING id", name, name, name);
        return users.findById(id).orElseThrow();
    }

    private long asset(long classId, long unit, String code) {
        long location = id("INSERT INTO locations (code, name) VALUES (?, ?) RETURNING id", "L-" + code, "مکان " + code);
        jdbc.update("INSERT INTO location_units (location_id, unit_id) VALUES (?, ?)", location, unit);
        long position = id("INSERT INTO sub_functions (code, tag, location_id) VALUES (?, ?, ?) RETURNING id", "S-" + code, code, location);
        return id("INSERT INTO asset_entries (asset_code, asset_name, class_id, sub_function_id) VALUES (?, ?, ?, ?) RETURNING id", code, "تجهیز " + code, classId, position);
    }

    private long round(long unit, String status) {
        long now = System.currentTimeMillis();
        return id("INSERT INTO log_sheets (template_name, operational_unit_id, status, created_at, completed_at, submitted_at) VALUES ('بازدید', ?, ?, ?, ?, ?) RETURNING id", unit, status, now, now, now);
    }

    private void entry(long round, long asset, long classId, String answers, String severity, String breached) {
        jdbc.update("INSERT INTO log_sheet_entries (log_sheet_id, asset_id, class_id, form_data, max_severity, breached_fields) VALUES (?, ?, ?, ?::jsonb, ?, ?::jsonb)", round, asset, classId, answers, severity, breached);
    }

    private void filing(long unit, String status, String answers) {
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO form_submissions (form_definition_id, status, reporter_unit_id, subject_unit_id, source, created_at, updated_at, submitted_at, form_data) VALUES (?, ?, ?, ?, 'WEB', ?, ?, ?, ?::jsonb)",
                form.getId(), status, unit, unit, now, now, "DRAFT".equals(status) ? null : now, answers);
    }

    private static String url() {
        return POSTGRES.getJdbcUrl().replace("/postgres_test", "/" + DATABASE);
    }

    private static void sql(String text) {
        exec("psql", "-v", "ON_ERROR_STOP=1", "-U", "test", "-d", "postgres_test", "-c", text);
    }

    private static void role(String password) {
        POSTGRES.copyFileToContainer(MountableFile.forHostPath("deploy/postgres/report-role.sql"), "/tmp/report-role.sql");
        exec("psql", "-U", "test", "-d", DATABASE, "-v", "app=report_app", "-v", "password=" + password, "-f", "/tmp/report-role.sql");
    }

    private static void exec(String... command) {
        try {
            ExecResult result = POSTGRES.execInContainer(command);
            if (result.getExitCode() != 0) {
                throw new IllegalStateException(result.getStdout() + result.getStderr());
            }
        } catch (java.io.IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
