package com.hnp.backendofflinefirst.reporting.query;

import com.hnp.backendofflinefirst.util.DateUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** One cell of a result as the panel writes it and as an Excel file holds it: dates always Jalali. */
public final class ReportCells {

    private ReportCells() {
    }

    public static String text(Object cell) {
        return switch (cell) {
            case null -> "";
            case Boolean yes -> yes ? "بله" : "خیر";
            case Instant at -> DateUtils.jalaliDateTime(at.toEpochMilli());
            case LocalDateTime local -> DateUtils.jalaliDateTime(local.atZone(DateUtils.TEHRAN).toInstant().toEpochMilli());
            case LocalDate day -> DateUtils.jalaliDate(day.atTime(12, 0).atZone(DateUtils.TEHRAN).toInstant().toEpochMilli());
            case BigDecimal number -> number.toPlainString();
            default -> String.valueOf(cell);
        };
    }

    /** A number stays a number while Excel can hold it exactly; everything else is text, never a formula. */
    public static Object excel(Object cell) {
        return cell instanceof BigDecimal number && number.precision() <= 15 && Math.abs(number.scale()) <= 15 ? number : text(cell);
    }
}
