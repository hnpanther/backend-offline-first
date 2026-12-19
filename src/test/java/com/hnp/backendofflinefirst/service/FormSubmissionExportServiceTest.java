package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.repository.FormSubmissionListRow;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.util.DateUtils;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import jakarta.persistence.EntityManager;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * One form's Excel file carries the rows of its line groups, one sheet per group (2026-12-13):
 * before, a group was the cell «۲ ردیف» and the readings an asset-parameter form collects were not in
 * the file at all.
 */
class FormSubmissionExportServiceTest {

    private static final long FORM = 7L;

    FormSubmissionService submissions = mock(FormSubmissionService.class);
    FormSubmissionRepository repository = mock(FormSubmissionRepository.class);
    FormDefinitionService definitions = mock(FormDefinitionService.class);
    FormFieldService fields = mock(FormFieldService.class);
    ReferenceLabelService labels = mock(ReferenceLabelService.class);
    AppSettingsService settings = mock(AppSettingsService.class);
    FormSubmissionExportService service;

    @BeforeEach
    void setUp() {
        service = new FormSubmissionExportService(submissions, repository, definitions, fields, labels, settings,
                new DateUtils());
        ReflectionTestUtils.setField(service, "entityManager", mock(EntityManager.class));
        when(settings.getExcelExportMaxRows()).thenReturn(1_000);
        FormDefinition form = new FormDefinition();
        form.setId(FORM);
        form.setTitle("بازدید پمپ");
        when(definitions.findByIds(any())).thenReturn(List.of(form));
        when(labels.operationalUnitLabelsFor(any())).thenReturn(Map.of(3L, "واحد سه"));
        when(fields.activeDefinitions(FORM)).thenReturn(List.of(
                field("pump", "تجهیز", "asset", null),
                field("readings", "قرائت‌ها", "lines", LineGroups.definition(LineGroups.KIND_ASSET_PARAMETERS, "pump",
                        0, 20, List.of(Map.of("key", "note", "label", "یادداشت", "dataType", "text")))),
                field("parts", "قطعات: مصرفی/یدکی", "lines", LineGroups.definition(LineGroups.KIND_FREE, null,
                        0, 20, List.of(Map.of("key", "name", "label", "نام قطعه", "dataType", "text"),
                                Map.of("key", "qty", "label", "تعداد", "dataType", "number"))))));
    }

    @Test
    @DisplayName("each line group is a sheet of its own, one Excel row per line, the reading as a number")
    void eachLineGroupIsASheetOfOneRowPerLine() throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("pump", Map.of("assetId", 11, "assetCode", "P-101", "assetName", "پمپ تغذیه"));
        data.put("readings", List.of(
                line("r1", "temp", "دما", "°C", 82.5, "DANGER", "RATE", "داغ"),
                line("r2", "vib", "لرزش", "mm/s", 2, "OK", null, null)));
        data.put("parts", List.of(Map.of("rowId", "p1", "name", "بیرینگ", "qty", 2)));
        filings(Map.of(41L, data));

        Map<String, List<List<String>>> workbook = export();

        assertThat(workbook.keySet()).containsExactly("ارسال‌ها", "قرائت‌ها", "قطعات- مصرفی-یدکی");
        assertThat(workbook.get("ارسال‌ها").get(1)).contains("2 ردیف", "1 ردیف");

        List<List<String>> readings = workbook.get("قرائت‌ها");
        assertThat(readings.getFirst()).containsExactly("شناسه ارسال", "وضعیت", "ثبت نهایی", "واحد مربوط", "ردیف",
                "تجهیز", "پارامتر", "مقدار", "واحد اندازه‌گیری", "وضعیت قرائت", "علت", "یادداشت");
        assertThat(readings).hasSize(3);
        assertThat(readings.get(1)).startsWith("41", "ثبت نهایی").contains("واحد سه", "1", "دما", "82.5", "°C", "خطر", "داغ");
        assertThat(readings.get(1).get(5)).contains("P-101");
        assertThat(readings.get(1).get(10)).isEqualTo("تغییر نسبت به قرائت قبلی");
        assertThat(readings.get(2)).contains("2", "لرزش", "عادی");

        assertThat(workbook.get("قطعات- مصرفی-یدکی").get(1)).containsSubsequence("41", "1", "بیرینگ", "2");
    }

    @Test
    @DisplayName("a sheet stops at the ceiling with the note, and the whole-plant file has no line sheets")
    void theCeilingHoldsPerSheetAndEveryFormAtOnceHasNone() throws Exception {
        when(settings.getExcelExportMaxRows()).thenReturn(2);
        Map<String, Object> data = Map.of("readings", List.of(
                line("a", "t", "دما", null, 1, "OK", null, null),
                line("b", "t", "دما", null, 2, "OK", null, null),
                line("c", "t", "دما", null, 3, "OK", null, null)));
        filings(Map.of(1L, data));

        List<List<String>> readings = export().get("قرائت‌ها");
        assertThat(readings.getFirst().getFirst()).as("the note says the file was cut").isNotEqualTo("شناسه ارسال");
        assertThat(readings.stream().filter(row -> row.size() > 5 && row.get(5).isEmpty() && "دما".equals(row.get(6))))
                .hasSize(2);

        when(submissions.pageVisibleFiltered(anyLong(), eq(null), any(com.hnp.backendofflinefirst.domain.FormSubmissionListFilter.class), any())).thenReturn(new PageImpl<>(List.of()));
        MockHttpServletResponse response = new MockHttpServletResponse();
        service.export(1L, null, null, response);
        assertThat(read(response.getContentAsByteArray()).keySet()).containsExactly("ارسال‌ها");
    }

    @Test
    void aSheetNameIsSafeAndUnique() {
        Set<String> taken = new java.util.HashSet<>(Set.of("ارسال‌ها"));
        FieldDefinition group = field("g", "ارسال‌ها", "lines", null);
        assertThat(FormSubmissionExportService.sheetName(group, taken)).isEqualTo("ارسال‌ها 2");
        FieldDefinition weird = field("w", "a/b\\c?d*e[f]g:h — and a label far longer than Excel allows", "lines", null);
        String name = FormSubmissionExportService.sheetName(weird, taken);
        assertThat(name).hasSizeLessThanOrEqualTo(31).doesNotContain("/", "\\", "?", "*", "[", "]", ":");
    }

    // -----------------------------------------------------------------------------------------

    private void filings(Map<Long, Map<String, Object>> byId) {
        List<FormSubmissionListRow> rows = new ArrayList<>();
        List<FormSubmission> entities = new ArrayList<>();
        byId.forEach((id, data) -> {
            rows.add(new FormSubmissionListRow(id, FORM, FormSubmissionStatus.SUBMITTED, "گزارشگر", 3L, 3L,
                    1_700_000_000_000L, 1_700_000_100_000L, null));
            FormSubmission filing = new FormSubmission();
            filing.setId(id);
            filing.setFormData(new LinkedHashMap<>(data));
            entities.add(filing);
        });
        when(submissions.pageVisibleFiltered(anyLong(), eq(FORM), any(com.hnp.backendofflinefirst.domain.FormSubmissionListFilter.class), any())).thenReturn(new PageImpl<>(rows));
        when(repository.findAllById(any())).thenReturn(entities);
    }

    private Map<String, List<List<String>>> export() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        service.export(1L, FORM, null, response);
        return read(response.getContentAsByteArray());
    }

    private static Map<String, List<List<String>>> read(byte[] bytes) throws Exception {
        Map<String, List<List<String>>> sheets = new LinkedHashMap<>();
        DataFormatter formatter = new DataFormatter();
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            for (Sheet sheet : workbook) {
                List<List<String>> rows = new ArrayList<>();
                sheet.forEach(row -> {
                    List<String> cells = new ArrayList<>();
                    for (int i = 0; i < row.getLastCellNum(); i++) {
                        cells.add(row.getCell(i) == null ? "" : formatter.formatCellValue(row.getCell(i)));
                    }
                    rows.add(cells);
                });
                sheets.put(sheet.getSheetName(), rows);
            }
        }
        return sheets;
    }

    private static Map<String, Object> line(String rowId, String key, String label, String unit, Object value,
                                            String severity, String cause, String note) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put(LineGroups.ROW_ID, rowId);
        line.put(LineGroups.PARAMETER_KEY, key);
        line.put(LineGroups.PARAMETER_LABEL, label);
        if (unit != null) line.put(LineGroups.PARAMETER_UNIT, unit);
        line.put(LineGroups.VALUE, value);
        line.put(LineGroups.PARAMETER_SEVERITY, severity);
        if (cause != null) line.put(LineGroups.PARAMETER_BREACH_CAUSE, cause);
        if (note != null) line.put("note", note);
        return line;
    }

    private static FieldDefinition field(String key, String label, String type, Map<String, Object> validation) {
        FieldDefinition field = new FieldDefinition();
        field.setKey(key);
        field.setLabel(label);
        field.setDataType(type);
        field.setValidation(validation);
        return field;
    }
}
