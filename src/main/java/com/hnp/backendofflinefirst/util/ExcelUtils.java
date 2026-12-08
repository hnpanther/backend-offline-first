package com.hnp.backendofflinefirst.util;

import jakarta.servlet.http.HttpServletResponse;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;

public final class ExcelUtils {

    /** Rows an export keeps in memory while streaming; the rest are already on disk. */
    static final int EXPORT_ROW_WINDOW = 100;

    private ExcelUtils() {
    }

    /**
     * Counts data rows as {@code lastRowNum} of the first sheet (header is row 0).
     * Matches import loops that iterate {@code 1 .. sheet.getLastRowNum()}.
     *
     * <p><b>Read-only, deliberately</b> (issue B-18). {@code new XSSFWorkbook(File)} opens the
     * package read-write, and closing it saves the package back to the file. For a workbook
     * holding only the required parts (no {@code styles.xml}, no {@code docProps} — what a script
     * writes) that rewrite left a part empty, so the batch import, which counts the stored upload
     * here and then reads it again, failed with «Premature end of file» on a file the direct
     * import accepted.
     */
    public static int countDataRows(Path xlsxPath) throws IOException {
        try (OPCPackage pkg = OPCPackage.open(xlsxPath.toFile(), PackageAccess.READ);
             Workbook wb = new XSSFWorkbook(pkg)) {
            return countDataRows(wb.getSheetAt(0));
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Failed to read Excel workbook: " + e.getMessage(), e);
        }
    }

    public static int countDataRows(InputStream xlsxStream) throws IOException {
        try (Workbook wb = new XSSFWorkbook(xlsxStream)) {
            return countDataRows(wb.getSheetAt(0));
        }
    }

    public static int countDataRows(Sheet sheet) {
        if (sheet == null) {
            return 0;
        }
        return Math.max(0, sheet.getLastRowNum());
    }

    public static void assertWithinImportRowLimit(int dataRows, int maxRows) {
        if (maxRows > 0 && dataRows > maxRows) {
            throw new IllegalArgumentException(
                    "Excel file has " + dataRows + " data rows; maximum allowed is " + maxRows + ".");
        }
    }

    public static String cellStr(Row row, int col) {
        if (row == null) return null;
        Cell cell = row.getCell(col, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null) return null;
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue().trim();
            case NUMERIC -> {
                double v = cell.getNumericCellValue();
                yield v == Math.floor(v) ? String.valueOf((long) v) : String.valueOf(v);
            }
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            default -> null;
        };
    }

    public static boolean isEmpty(String s) {
        return s == null || s.isBlank();
    }

    public static boolean isBlankRow(Row row, int maxCols) {
        if (row == null) return true;
        for (int c = 0; c < maxCols; c++) {
            if (!isEmpty(cellStr(row, c))) return false;
        }
        return true;
    }

    public static void writeWorkbook(HttpServletResponse response,
                                     String filename,
                                     String sheetName,
                                     String[] headers,
                                     List<String[]> rows,
                                     int maxRows,
                                     String truncatedMessage) throws IOException {
        boolean truncated = rows.size() > maxRows;
        List<String[]> limited = truncated ? rows.subList(0, maxRows) : rows;

        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment; filename=\"" + filename + "\"");

        // Issue R-21: a streaming workbook keeps EXPORT_ROW_WINDOW rows in memory and writes the
        // rest to a temporary file, instead of a full object model for every cell. Since POI 5.4
        // close() deletes that file, so it goes even if writing to the response fails.
        try (SXSSFWorkbook wb = new SXSSFWorkbook(EXPORT_ROW_WINDOW)) {
            Sheet sheet = wb.createSheet(sheetName);
            int rowIdx = 0;
            if (truncated) {
                Row note = sheet.createRow(rowIdx++);
                note.createCell(0).setCellValue(truncatedMessage);
            }
            Row headerRow = sheet.createRow(rowIdx++);
            for (int i = 0; i < headers.length; i++) {
                headerRow.createCell(i).setCellValue(headers[i]);
            }
            for (String[] data : limited) {
                Row row = sheet.createRow(rowIdx++);
                for (int i = 0; i < data.length; i++) {
                    row.createCell(i).setCellValue(data[i] != null ? data[i] : "");
                }
            }
            wb.write(response.getOutputStream());
        }
    }

    /**
     * One sheet of a report file. A {@link Number} cell is written as a number, so a column can be
     * summed or charted in Excel; anything else as text, {@code null} as an empty cell.
     */
    public record ReportSheet(String name, String[] headers, List<Object[]> rows) {
    }

    /**
     * A report as one workbook of several sheets — a report page with several tables keeps them
     * apart rather than stacked in one grid. Each sheet stops at {@code maxRows} with the same
     * first-row note as {@link #writeWorkbook(HttpServletResponse, String, String, String[], List, int, String)}.
     */
    public static void writeReport(HttpServletResponse response,
                                   String filename,
                                   List<ReportSheet> sheets,
                                   int maxRows,
                                   String truncatedMessage) throws IOException {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment; filename=\"" + filename + "\"");
        try (SXSSFWorkbook wb = new SXSSFWorkbook(EXPORT_ROW_WINDOW)) {
            for (ReportSheet data : sheets) {
                Sheet sheet = wb.createSheet(data.name());
                boolean truncated = data.rows().size() > maxRows;
                int rowIdx = 0;
                if (truncated) {
                    sheet.createRow(rowIdx++).createCell(0).setCellValue(truncatedMessage);
                }
                Row headerRow = sheet.createRow(rowIdx++);
                for (int i = 0; i < data.headers().length; i++) {
                    headerRow.createCell(i).setCellValue(data.headers()[i]);
                }
                List<Object[]> limited = truncated ? data.rows().subList(0, maxRows) : data.rows();
                for (Object[] values : limited) {
                    Row row = sheet.createRow(rowIdx++);
                    for (int i = 0; i < values.length; i++) {
                        Object value = values[i];
                        if (value instanceof Number number) {
                            row.createCell(i).setCellValue(number.doubleValue());
                        } else {
                            row.createCell(i).setCellValue(value == null ? "" : value.toString());
                        }
                    }
                }
            }
            wb.write(response.getOutputStream());
        }
    }

    public static void writeTemplate(HttpServletResponse response, String filename, String[] headers)
            throws IOException {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment; filename=\"" + filename + "\"");
        try (Workbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("template");
            Row header = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                header.createCell(i).setCellValue(headers[i]);
            }
            wb.write(response.getOutputStream());
        }
    }
}
