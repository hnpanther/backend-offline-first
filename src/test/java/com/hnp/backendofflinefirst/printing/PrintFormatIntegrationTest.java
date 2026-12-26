package com.hnp.backendofflinefirst.printing;

import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.printing.domain.PrintOwner;
import com.hnp.backendofflinefirst.printing.service.PrintFormatService;
import com.hnp.backendofflinefirst.printing.service.PrintFormatService.Settings;
import com.hnp.backendofflinefirst.printing.service.PrintOwnerService;
import com.hnp.backendofflinefirst.printing.word.StarterTemplate;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.security.AppUserDetails;
import com.hnp.backendofflinefirst.security.Capabilities;
import com.hnp.backendofflinefirst.service.AttachmentStorageService;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import jakarta.persistence.EntityManager;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/**
 * Print formats in the application (V78, roadmap §74): what a record's page offers, which version an
 * old record prints with, and that printing never shows more than the record's own page.
 */
@Transactional
class PrintFormatIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Settings PLAIN = new Settings(null, null, false, true, false);

    @Autowired PrintFormatService formats;
    @Autowired PrintOwnerService owners;
    @Autowired PrintProperties properties;
    @Autowired FormDefinitionService forms;
    @Autowired FormFieldService formFields;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired AttachmentStorageService storage;
    @Autowired EntityManager entityManager;
    @Autowired WebApplicationContext context;

    MockMvc mvc;
    String stamp;
    long unitA;
    long unitB;
    User admin;
    User reader;
    FormDefinition form;
    long filing;

    @BeforeEach
    void seed() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        stamp = Long.toString(System.nanoTime(), 36);
        unitA = id("INSERT INTO operational_units (code, name) VALUES (?, 'واحد الف') RETURNING id", "PA-" + stamp);
        unitB = id("INSERT INTO operational_units (code, name) VALUES (?, 'واحد ب') RETURNING id", "PB-" + stamp);
        admin = person("p-admin-" + stamp);
        reader = person("p-reader-" + stamp);
        jdbc.update("INSERT INTO unit_operators (unit_id, user_id) VALUES (?, ?)", unitA, reader.getId());
        asAdmin();
        form = forms.create("PF-" + stamp, "پرمیت کار گرم", null, List.of(unitA, unitB), true);
        formFields.create(form.getId(), "work", "شرح کار", "text", null, false, Map.of(), 10);
        filing = filing(form.getId(), unitA, "{\"work\":\"جوشکاری <b>خط</b> بخار\"}", System.currentTimeMillis());
    }

    @AfterEach
    void restore() {
        SecurityContextHolder.clearContext();
        properties.setEnabled(true);
    }

    @Test
    @DisplayName("no format, no button; one format, one button; several, one list")
    void theButton() throws Exception {
        String page = "/form-submissions/" + filing;
        assertThat(html(page)).contains("شرح کار").doesNotContain("data-print-option", "data-print-menu");
        PrintOwner owner = PrintOwner.form(form.getId());
        Long standard = formats.createStandard(owner, "برگهٔ استاندارد", PLAIN).getId();
        assertThat(html(page)).contains("data-print-menu", page + "/print/" + standard).doesNotContain("log-detail-print-list");
        formats.createWord(owner, "فرم رسمی", PLAIN, "official.docx", starter(owner));
        assertThat(html(page)).contains("log-detail-print-list", "برگهٔ استاندارد", "فرم رسمی", "/word");
        formats.setActive(standard, false);
        assertThat(html(page)).doesNotContain("برگهٔ استاندارد", "log-detail-print-list").contains("data-print-menu");
        assertThat(get0(page + "/print/" + standard).getStatus()).as("a format put aside does not print from an old link").isNotEqualTo(200);
        // Another form keeps no button because this one has formats.
        FormDefinition other = forms.create("PO-" + stamp, "فرم دیگر", null, List.of(unitA), true);
        long elsewhere = filing(other.getId(), unitA, "{}", System.currentTimeMillis());
        assertThat(html("/form-submissions/" + elsewhere)).doesNotContain("data-print-menu");
        assertThat(get0("/form-submissions/" + elsewhere + "/print/" + standard).getStatus()).isNotEqualTo(200);
    }

    @Test
    @DisplayName("switched off, neither the record nor the form list nor the settings mention printing")
    void switchedOff() throws Exception {
        formats.createStandard(PrintOwner.form(form.getId()), "برگه", PLAIN);
        assertThat(html("/forms")).contains("/print-formats?ownerType=FORM");
        properties.setEnabled(false);
        for (String page : List.of("/form-submissions/" + filing, "/forms", "/settings", "/log-sheet-templates")) {
            assertThat(html(page)).as(page).doesNotContain("data-print-menu", "/print-formats");
        }
    }

    @Test
    @DisplayName("the standard page prints the record's own answers, escaped, and its document code")
    void theStandardPage() throws Exception {
        Long id = formats.createStandard(PrintOwner.form(form.getId()), "برگه", new Settings("HSE-F-12", "۳", false, true, false)).getId();
        assertThat(html("/form-submissions/" + filing + "/print/" + id)).contains("پرمیت کار گرم", "شرح کار", "جوشکاری &lt;b&gt;خط&lt;/b&gt; بخار", "واحد الف", "HSE-F-12", "print-page.js")
                .doesNotContain("<b>خط</b>", "http://", "https://");
    }

    @Test
    @DisplayName("printing shows a record to nobody its page is closed to")
    void theRecordsOwnAccess() throws Exception {
        PrintOwner owner = PrintOwner.form(form.getId());
        Long standard = formats.createStandard(owner, "برگه", PLAIN).getId();
        formats.createWord(owner, "ورد", PLAIN, "a.docx", starter(owner));
        Long word = formats.options(owner).stream().filter(PrintFormatService.Option::word).findFirst().orElseThrow().id();
        long foreign = filing(form.getId(), unitB, "{\"work\":\"محرمانهٔ واحد ب\"}", System.currentTimeMillis());
        for (String page : List.of("/print/" + standard, "/print/" + word + "/word")) {
            assertThat(as(readerDetails(), "/form-submissions/" + filing + page).getStatus()).isEqualTo(200);
            MockHttpServletResponse refused = as(readerDetails(), "/form-submissions/" + foreign + page);
            assertThat(refused.getStatus()).isNotEqualTo(200);
            assertThat(refused.getContentAsString()).doesNotContain("محرمانه");
        }
        AppUserDetails nobody = new AppUserDetails(reader, Set.of("X"), Set.of("GET:/log-sheets/{id}"));
        assertThat(as(nobody, "/form-submissions/" + filing + "/print/" + standard).getStatus()).isNotEqualTo(200);
        for (String page : List.of("/print-formats?ownerType=FORM&ownerId=" + form.getId(), "/print-formats/starter?ownerType=FORM&ownerId=" + form.getId(),
                "/print-formats/export?ownerType=FORM&ownerId=" + form.getId(), "/print-formats/" + word + "/preview?recordId=" + filing)) {
            assertThat(as(readerDetails(), page).getStatus()).as(page).isNotEqualTo(200);
        }
    }

    @Test
    @DisplayName("a record prints with the version in force when it was finished; a correction reaches old records too")
    void versionsInForce() throws Exception {
        PrintOwner owner = PrintOwner.form(form.getId());
        Long id = formats.createStandard(owner, "برگه", new Settings("REV-1", null, false, true, false)).getId();
        jdbc.update("UPDATE print_format_versions SET effective_from = 1000 WHERE print_format_id = ?", id);
        jdbc.update("UPDATE form_submissions SET submitted_at = 5000 WHERE id = ?", filing);
        formats.addVersion(id, new Settings("REV-2", null, false, true, false), null, null);
        long today = filing(form.getId(), unitA, "{\"work\":\"امروز\"}", System.currentTimeMillis() + 1000);
        assertThat(html("/form-submissions/" + filing + "/print/" + id)).contains("REV-1").doesNotContain("REV-2");
        assertThat(html("/form-submissions/" + today + "/print/" + id)).contains("REV-2").doesNotContain("REV-1");
        jdbc.update("UPDATE form_submissions SET submitted_at = 10 WHERE id = ?", filing);
        assertThat(html("/form-submissions/" + filing + "/print/" + id)).as("older than the format itself").contains("REV-1");
        formats.addVersion(id, new Settings("REV-2B", null, false, true, true), null, null);
        assertThat(html("/form-submissions/" + today + "/print/" + id)).contains("REV-2B");
        assertThat(html("/form-submissions/" + filing + "/print/" + id)).contains("REV-1");
    }

    @Test
    @DisplayName("a Word format is uploaded through the page, filled with the record, and a wrong marker is refused with its name")
    void wordThroughThePage() throws Exception {
        PrintOwner owner = PrintOwner.form(form.getId());
        String url = "/print-formats?ownerType=FORM&ownerId=" + form.getId();
        assertThat(html(url)).contains("شرح کار", "{{work}}");
        upload("/print-formats/word", starter(owner), "ownerType", "FORM", "ownerId", String.valueOf(form.getId()), "name", "رسمی");
        assertThat(formats.options(owner)).extracting(PrintFormatService.Option::name).containsExactly("رسمی");
        Long id = formats.options(owner).getFirst().id();
        MockHttpServletResponse file = get0("/form-submissions/" + filing + "/print/" + id + "/word");
        assertThat(file.getStatus()).isEqualTo(200);
        assertThat(file.getHeader("Content-Disposition")).startsWith("attachment");
        assertThat(wordText(file.getContentAsByteArray())).contains("جوشکاری <b>خط</b> بخار", "واحد الف").doesNotContain("{{");
        assertThat(wordText(get0("/print-formats/" + id + "/preview?recordId=" + filing).getContentAsByteArray())).contains("جوشکاری");

        try (XWPFDocument wrong = new XWPFDocument(); var out = new java.io.ByteArrayOutputStream()) {
            wrong.createParagraph().createRun().setText("{{no_such_question}}");
            wrong.write(out);
            assertThatThrownBy(() -> formats.createWord(owner, "غلط", PLAIN, "w.docx", out.toByteArray())).hasMessageContaining("no_such_question");
        }
        assertThat(formats.options(owner)).hasSize(1);
        assertThat(get0("/print-formats/export?ownerType=FORM&ownerId=" + form.getId()).getContentAsByteArray()).isNotEmpty();
    }

    @Test
    @DisplayName("a round without a template has its own formats, apart from every template's")
    void aRoundWithoutATemplate() throws Exception {
        long now = System.currentTimeMillis();
        long template = id("INSERT INTO log_sheet_templates (name) VALUES (?) RETURNING id", "قالب " + stamp);
        long custom = id("INSERT INTO log_sheets (template_name, operational_unit_id, status, created_at, completed_at, submitted_at) VALUES ('لاگ‌شیت موردی', ?, 'SUBMITTED', ?, ?, ?) RETURNING id", unitA, now, now, now);
        long scheduled = id("INSERT INTO log_sheets (template_id, template_name, operational_unit_id, status, created_at, completed_at, submitted_at) VALUES (?, 'بازدید روزانه', ?, 'SUBMITTED', ?, ?, ?) RETURNING id", template, unitA, now, now, now);
        PrintOwner owner = PrintOwner.CUSTOM_SHEETS;
        assertThat(PrintOwner.round(null)).isEqualTo(owner);
        Long id = formats.manage(owner).isEmpty() ? formats.createStandard(owner, "برگهٔ موردی", PLAIN).getId() : formats.manage(owner).getFirst().format().getId();
        assertThat(html("/log-sheets/" + custom)).contains("data-print-menu", "/print/" + id);
        assertThat(html("/log-sheets/" + scheduled)).doesNotContain("data-print-menu");
        assertThat(html("/log-sheets/" + custom + "/print/" + id)).contains("لاگ‌شیت موردی", "واحد الف");
        assertThat(get0("/log-sheets/" + scheduled + "/print/" + id).getStatus()).isNotEqualTo(200);
        assertThat(html("/settings")).contains("/print-formats?ownerType=CUSTOM_SHEET");
        assertThat(html("/print-formats?ownerType=CUSTOM_SHEET")).contains("data-print");
    }

    @Test
    @DisplayName("printing many photographs asks the database as often as printing one, and prints no other record's file")
    void photographsAreReadTogether() throws Exception {
        formFields.create(form.getId(), "photos", "عکس‌ها", "image", null, false, Map.of(), 20);
        PrintOwner owner = PrintOwner.form(form.getId());
        formats.createWord(owner, "با عکس", PLAIN, "f.docx", starter(owner));
        Long word = formats.options(owner).getFirst().id();
        long one = photographed(1, null);
        long many = photographed(6, null);
        long borrowing = photographed(1, photographs.getFirst());

        // Once to fill what a first print prepares; only the counts after it are compared.
        pictures(one, word);
        long[] single = pictures(one, word);
        long[] several = pictures(many, word);
        assertThat(single[0]).isEqualTo(1);
        assertThat(several[0]).isEqualTo(6);
        assertThat(several[1]).as("statements for six photographs").isEqualTo(single[1]);
        assertThat(pictures(borrowing, word)[0]).as("an id of another filing's file").isEqualTo(1);
    }

    @Test
    @DisplayName("an upload past the limit is refused by its size after one byte more than the limit was read")
    void anOversizedUploadIsNotReadWhole() throws Exception {
        long[] read = new long[1];
        InputStream endless = new InputStream() {
            @Override
            public int read() {
                read[0]++;
                return 'x';
            }
        };
        MockMultipartFile file = new MockMultipartFile("file", "f.docx", null, new byte[0]) {
            @Override
            public InputStream getInputStream() {
                return endless;
            }

            @Override
            public byte[] getBytes() {
                throw new AssertionError("the whole upload was read");
            }
        };
        var request = multipart("/print-formats/word").file(file);
        request.param("ownerType", "FORM").param("ownerId", String.valueOf(form.getId())).param("name", "بزرگ");
        var answer = mvc.perform(request.with(csrf()).with(user(adminDetails()))).andReturn();
        assertThat(answer.getFlashMap().toString()).contains("بیشتر است");
        assertThat(read[0]).isEqualTo(formats.maxTemplateBytes() + 1L);
    }

    // ------------------------------------------------------------------

    private final List<String> photographs = new ArrayList<>();

    /** A filing whose photo answer names this many files of its own, and maybe one of another record. */
    private long photographed(int count, String foreign) throws Exception {
        long id = filing(form.getId(), unitA, "{}", System.currentTimeMillis());
        List<String> own = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String file = UUID.randomUUID().toString();
            byte[] png = png(40 + photographs.size());
            String key = storage.store(file, png, "image/png");
            jdbc.update("INSERT INTO attachments (id, form_submission_id, field_key, kind, mime_type, size_bytes, sha256, storage_key, uploaded_at) VALUES (?, ?, 'photos', 'IMAGE', 'image/png', ?, ?, ?, ?)",
                    file, id, png.length, AttachmentStorageService.sha256Hex(png), key, i + 1L);
            keys.add(key);
            photographs.add(file);
            own.add(file);
        }
        if (foreign != null) own.add(foreign);
        jdbc.update("UPDATE form_submissions SET form_data = ?::jsonb WHERE id = ?",
                "{\"photos\":[\"" + String.join("\",\"", own) + "\"]}", id);
        return id;
    }

    private final List<String> keys = new ArrayList<>();

    @AfterEach
    void removeStoredFiles() {
        keys.forEach(storage::delete);
    }

    /** Pictures in the printed file, and statements it took. */
    private long[] pictures(long id, Long format) throws Exception {
        entityManager.flush();
        entityManager.clear();
        var statistics = entityManager.getEntityManagerFactory().unwrap(org.hibernate.SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        long before = statistics.getPrepareStatementCount();
        byte[] docx = get0("/form-submissions/" + id + "/print/" + format + "/word").getContentAsByteArray();
        long statements = statistics.getPrepareStatementCount() - before;
        statistics.setStatisticsEnabled(false);
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(docx))) {
            return new long[]{document.getAllPictures().size(), statements};
        }
    }

    private static byte[] png(int side) throws Exception {
        var image = new java.awt.image.BufferedImage(side, side, java.awt.image.BufferedImage.TYPE_INT_RGB);
        image.setRGB(side / 2, side / 2, side * 1000);
        var out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private byte[] starter(PrintOwner owner) {
        return StarterTemplate.build(owners.catalog(owner), owners.classesOf(owner));
    }

    private void upload(String url, byte[] content, String... parameters) throws Exception {
        var request = multipart(url).file(new MockMultipartFile("file", "f.docx", "application/octet-stream", content));
        for (int i = 0; i < parameters.length; i += 2) {
            request.param(parameters[i], parameters[i + 1]);
        }
        var answer = mvc.perform(request.with(csrf()).with(user(adminDetails()))).andReturn();
        assertThat(answer.getFlashMap().get("printProblems")).isNull();
        assertThat(answer.getFlashMap().get("errorMessage")).isNull();
        asAdmin();
    }

    private static String wordText(byte[] docx) throws Exception {
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(docx)); XWPFWordExtractor text = new XWPFWordExtractor(document)) {
            return text.getText();
        }
    }

    private String html(String url) throws Exception {
        MockHttpServletResponse response = get0(url);
        assertThat(response.getStatus()).as(url).isEqualTo(200);
        return response.getContentAsString(StandardCharsets.UTF_8);
    }

    private MockHttpServletResponse get0(String url) throws Exception {
        return as(adminDetails(), url);
    }

    private MockHttpServletResponse as(AppUserDetails who, String url) throws Exception {
        MockHttpServletResponse response = mvc.perform(get(url).with(user(who))).andReturn().getResponse();
        asAdmin();
        return response;
    }

    private AppUserDetails adminDetails() {
        return new AppUserDetails(admin, Set.of("ADMIN"), Set.of(Capabilities.SCOPE_PLANT_WIDE, Capabilities.SUPERVISE_ANY_UNIT, "GET:/forms", "POST:/forms", "POST:/forms/{id}", "GET:/forms/{id}/fields",
                "GET:/form-submissions/{id}", "GET:/form-submissions/all", "GET:/log-sheets", "GET:/log-sheets/{id}", "GET:/settings", "POST:/settings", "GET:/log-sheet-templates", "POST:/log-sheet-templates", "POST:/log-sheet-templates/{id}"));
    }

    private AppUserDetails readerDetails() {
        return new AppUserDetails(reader, Set.of("X"), Set.of("GET:/form-submissions/{id}", "GET:/form-submissions"));
    }

    private void asAdmin() {
        AppUserDetails details = adminDetails();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private long id(String text, Object... values) {
        return jdbc.queryForObject(text, Long.class, values);
    }

    private User person(String name) {
        return users.findById(id("INSERT INTO users (username, password_hash, personnel_code, full_name, active) VALUES (?, 'x', ?, ?, true) RETURNING id", name, name, name)).orElseThrow();
    }

    private long filing(Long formId, long unit, String answers, long at) {
        return id("INSERT INTO form_submissions (form_definition_id, status, reporter_unit_id, subject_unit_id, source, created_at, updated_at, submitted_at, reported_by_user_id, form_data) VALUES (?, 'SUBMITTED', ?, ?, 'WEB', ?, ?, ?, ?, ?::jsonb) RETURNING id",
                formId, unit, unit, at, at, at, admin.getId(), answers);
    }
}
