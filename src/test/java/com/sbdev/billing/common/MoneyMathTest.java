package com.sbdev.billing.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MoneyMathTest {

    @ParameterizedTest(name = "{0} / {1} = {2}")
    @CsvSource({
            "125, 10, 13",
            "124, 10, 12",
            "126, 10, 13",
            "120, 10, 12",
            "0, 10, 0",
            "5, 10, 1",
            "4, 10, 0",
            "-125, 10, -13",
            "-124, 10, -12",
            "-5, 10, -1",
            "250000, 20000, 13",   // 12.5 -> 13 (vector 5)
            "249999, 20000, 12",
    })
    void roundDivHalfUp_roundsHalfAwayFromZero(long numerator, long denominator, long expected) {
        assertThat(MoneyMath.roundDivHalfUp(numerator, denominator)).isEqualTo(expected);
    }

    @Test
    void roundDivHalfUp_doesNotOverflowNearLongMax() {
        // (2^63 - 1) / 2 = 4611686018427387903.5 -> rounds up
        assertThat(MoneyMath.roundDivHalfUp(Long.MAX_VALUE, 2)).isEqualTo(4_611_686_018_427_387_904L);
        assertThat(MoneyMath.roundDivHalfUp(Long.MIN_VALUE, 2)).isEqualTo(Long.MIN_VALUE / 2);
        assertThat(MoneyMath.roundDivHalfUp(Long.MAX_VALUE, Long.MAX_VALUE)).isEqualTo(1);
    }

    @Test
    void roundDivHalfUp_rejectsNonPositiveDenominator() {
        assertThatThrownBy(() -> MoneyMath.roundDivHalfUp(1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MoneyMath.roundDivHalfUp(1, -10)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest(name = "{0} x {1} -> {2} paise")
    @CsvSource({
            "1000, 100500, 10050",        // vector 1: 1.000 x 100.500
            "100000, 1005, 10050",        // vector 2: 100.000 x 1.005
            "10000000, 425, 425000",      // vector 3: 10,000.000 x 0.425
            "1500, 100000, 15000",        // spec example: 1.500 x 100.000
            "1, 1, 0",                    // 0.0001 paise -> 0
            "1, 5000, 1",                 // 0.001 x 5.000 = 0.5 paise -> 1
            "1, 4999, 0",
    })
    void computeGrossPaise(long qtyMillis, long rateMillis, long expected) {
        assertThat(MoneyMath.computeGrossPaise(qtyMillis, rateMillis)).isEqualTo(expected);
    }

    @Test
    void computeGrossPaise_fallsBackToBigIntegerWhenProductOverflows() {
        // 10^10 * 10^10 = 10^20 overflows long; / 10^4 = 10^16 fits.
        assertThat(MoneyMath.computeGrossPaise(10_000_000_000L, 10_000_000_000L)).isEqualTo(10_000_000_000_000_000L);
        // Product overflows and rounding matters: (2^62 + 1) * 3 / 10_000
        long a = (1L << 62) + 1;
        long expected = new java.math.BigDecimal(java.math.BigInteger.valueOf(a).multiply(java.math.BigInteger.valueOf(3)))
                .divide(java.math.BigDecimal.valueOf(10_000), 0, java.math.RoundingMode.HALF_UP).longValueExact();
        assertThat(MoneyMath.computeGrossPaise(a, 3)).isEqualTo(expected);
    }

    @Test
    void computeGrossPaise_throwsWhenResultDoesNotFitInLong() {
        assertThatThrownBy(() -> MoneyMath.computeGrossPaise(Long.MAX_VALUE, Long.MAX_VALUE))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void halfRateIsSymmetricAndUsesTwentyThousandDivisor() {
        assertThat(MoneyMath.applyHalfBps(10050, 1800)).isEqualTo(905);  // 904.5 -> 905
        assertThat(MoneyMath.applyBps(10050, 1800)).isEqualTo(1809);     // IGST
        assertThat(MoneyMath.applyHalfBps(10010, 500)).isEqualTo(250);   // 250.25 -> 250
        assertThat(MoneyMath.applyBps(10010, 500)).isEqualTo(501);       // 500.5 -> 501
    }

    @ParameterizedTest(name = "{0} paise -> {1}")
    @CsvSource({
            "11860, 11900",
            "11849, 11800",
            "11850, 11900",
            "10510, 10500",
            "100, 100",
            "0, 0",
            "49, 0",
            "50, 100",
    })
    void roundToRupee(long paise, long expected) {
        assertThat(MoneyMath.roundToRupee(paise)).isEqualTo(expected);
    }
}
