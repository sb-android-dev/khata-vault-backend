package com.sbdev.billing.common;

import java.time.LocalDate;
import java.time.Month;
import java.time.YearMonth;
import java.util.Objects;

/** Indian financial year (April 1 – March 31) helpers. */
public final class FinancialYearUtil {

    private FinancialYearUtil() {
    }

    /** Calendar year in which the FY containing {@code date} starts (Apr 2026 – Mar 2027 → 2026). */
    public static int fyStartYear(LocalDate date) {
        Objects.requireNonNull(date, "date");
        return date.getMonthValue() >= Month.APRIL.getValue() ? date.getYear() : date.getYear() - 1;
    }

    /** FY code such as {@code "26-27"}. */
    public static String fyCode(LocalDate date) {
        int start = fyStartYear(date);
        return "%02d-%02d".formatted(Math.floorMod(start, 100), Math.floorMod(start + 1, 100));
    }

    public static LocalDate fyStart(LocalDate date) {
        return LocalDate.of(fyStartYear(date), Month.APRIL, 1);
    }

    public static LocalDate fyEnd(LocalDate date) {
        return LocalDate.of(fyStartYear(date) + 1, Month.MARCH, 31);
    }

    public static boolean isSameFy(LocalDate a, LocalDate b) {
        return fyStartYear(a) == fyStartYear(b);
    }

    /**
     * {@code CROSS_MONTH_GOODS}: goods were supplied in an earlier calendar month than the invoice
     * was issued.
     */
    public static boolean isCrossMonth(LocalDate supplyDate, LocalDate invoiceDate) {
        Objects.requireNonNull(supplyDate, "supplyDate");
        Objects.requireNonNull(invoiceDate, "invoiceDate");
        return YearMonth.from(supplyDate).isBefore(YearMonth.from(invoiceDate));
    }
}
