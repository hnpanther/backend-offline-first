package com.hnp.backendofflinefirst.util;

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue R-21: exports stream through a window of rows rather than building every cell in memory.
 * The file must still be an ordinary workbook with every row, the Persian text intact, and the
 * truncation note when the ceiling cut it short.
 */
class ExcelUtilsStreamingTest {

    @Test
    void aStreamedExportHoldsEveryRowPastTheWindow() throws Exception {
        int rows = ExcelUtils.EXPORT_ROW_WINDOW * 3 + 7;
        List<String[]> data = new ArrayList<>();
        for (int i = 0; i < rows; i++) {
            data.add(new String[]{"P-" + i, "پمپ " + i, i % 2 == 0 ? null : "روشن"});
        }
        MockHttpServletResponse response = new MockHttpServletResponse();

        ExcelUtils.writeWorkbook(response, "assets.xlsx", "دارایی‌ها",
                new String[]{"کد", "نام", "وضعیت"}, data, rows, "بریده شد");

        try (XSSFWorkbook read = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
            Sheet sheet = read.getSheet("دارایی‌ها");
            assertThat(sheet.getLastRowNum()).isEqualTo(rows);
            assertThat(sheet.getRow(0).getCell(1).getStringCellValue()).isEqualTo("نام");
            assertThat(sheet.getRow(rows).getCell(1).getStringCellValue()).isEqualTo("پمپ " + (rows - 1));
            assertThat(sheet.getRow(1).getCell(2).getStringCellValue()).isEmpty();
        }
        assertThat(response.getHeader("Content-Disposition")).contains("assets.xlsx");
    }

    @Test
    void aTruncatedExportSaysSoOnItsFirstRow() throws Exception {
        List<String[]> data = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            data.add(new String[]{"P-" + i});
        }
        MockHttpServletResponse response = new MockHttpServletResponse();

        ExcelUtils.writeWorkbook(response, "a.xlsx", "s", new String[]{"کد"}, data, 4, "فقط ۴ ردیف نخست");

        try (XSSFWorkbook read = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
            Sheet sheet = read.getSheet("s");
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("فقط ۴ ردیف نخست");
            // note + header + four rows
            assertThat(sheet.getLastRowNum()).isEqualTo(5);
        }
    }
}
