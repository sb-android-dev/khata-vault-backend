package com.sbdev.billing.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FinancialYearUtilTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
            "2026-04-01, 26-27",
            "2026-12-20, 26-27",
            "2027-03-31, 26-27",
            "2027-04-01, 27-28",
            "2026-03-31, 25-26",
            "2026-01-01, 25-26",
            "1999-04-01, 99-00",
            "2000-03-31, 99-00",
            "2009-06-15, 09-10",
    })
    void fyCodeRollsOverOnFirstApril(LocalDate date, String expected) {
        assertThat(FinancialYearUtil.fyCode(date)).isEqualTo(expected);
    }

    @Test
    void fyBoundaries() {
        LocalDate d = LocalDate.of(2027, 2, 14);
        assertThat(FinancialYearUtil.fyStart(d)).isEqualTo(LocalDate.of(2026, 4, 1));
        assertThat(FinancialYearUtil.fyEnd(d)).isEqualTo(LocalDate.of(2027, 3, 31));
        assertThat(FinancialYearUtil.isSameFy(LocalDate.of(2026, 4, 1), LocalDate.of(2027, 3, 31))).isTrue();
        assertThat(FinancialYearUtil.isSameFy(LocalDate.of(2027, 3, 31), LocalDate.of(2027, 4, 1))).isFalse();
    }

    @ParameterizedTest(name = "supply {0}, invoice {1} -> {2}")
    @CsvSource({
            "2026-11-30, 2026-12-01, true",
            "2026-12-31, 2027-01-01, true",
            "2026-10-15, 2026-12-01, true",
            "2026-12-01, 2026-12-31, false",
            "2026-12-17, 2026-12-17, false",
            "2027-01-02, 2026-12-31, false",
    })
    void crossMonthGoods(LocalDate supply, LocalDate invoice, boolean expected) {
        assertThat(FinancialYearUtil.isCrossMonth(supply, invoice)).isEqualTo(expected);
    }
}
