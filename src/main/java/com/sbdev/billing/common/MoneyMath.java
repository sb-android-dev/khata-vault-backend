package com.sbdev.billing.common;

import java.math.BigInteger;

/**
 * Pure scaled-integer arithmetic shared (bit-for-bit) with the Dart client.
 *
 * <p>Rounding is <b>half-up, away from zero</b>: {@code 12.5 -> 13}, {@code -12.5 -> -13}.
 * All money values in the system are non-negative, so in practice this is plain half-up.
 *
 * <p>Products use {@link Math#multiplyExact} first and fall back to {@link BigInteger} only on
 * overflow; a result that does not fit in a {@code long} throws {@link ArithmeticException}.
 */
public final class MoneyMath {

    /** {@code qtyMillis (x1000) * rateMillis (x1000) = x1_000_000}; paise are x100, so divide by 10_000. */
    public static final long GROSS_DIVISOR = 10_000L;
    /** Basis points: 10_000 bps = 100%. */
    public static final long BPS_DIVISOR = 10_000L;
    /** Symmetric half-rate (M1): CGST = SGST = taxable * rateBps / 20_000. */
    public static final long HALF_RATE_DIVISOR = 20_000L;
    public static final long PAISE_PER_RUPEE = 100L;

    private static final BigInteger TWO = BigInteger.valueOf(2);

    private MoneyMath() {
    }

    /** {@code round(numerator / denominator)}, half away from zero. {@code denominator} must be positive. */
    public static long roundDivHalfUp(long numerator, long denominator) {
        requirePositive(denominator);
        long q = numerator / denominator;
        long r = Math.abs(numerator % denominator);
        // r >= denominator - r  <=>  2r >= denominator, without overflowing.
        if (r >= denominator - r) {
            q += numerator < 0 ? -1 : 1;
        }
        return q;
    }

    /** {@code round(a * b / denominator)}, half away from zero, overflow-safe. */
    public static long mulDivHalfUp(long a, long b, long denominator) {
        requirePositive(denominator);
        try {
            return roundDivHalfUp(Math.multiplyExact(a, b), denominator);
        } catch (ArithmeticException overflow) {
            return roundDivHalfUp(BigInteger.valueOf(a).multiply(BigInteger.valueOf(b)), BigInteger.valueOf(denominator))
                    .longValueExact();
        }
    }

    /** M2: {@code grossPaise = round(qtyMillis * rateMillis / 10_000)}. */
    public static long computeGrossPaise(long qtyMillis, long rateMillis) {
        return mulDivHalfUp(qtyMillis, rateMillis, GROSS_DIVISOR);
    }

    /** {@code round(amount * bps / 10_000)}. */
    public static long applyBps(long amountPaise, long bps) {
        return mulDivHalfUp(amountPaise, bps, BPS_DIVISOR);
    }

    /** M1: one half of a GST rate (CGST or SGST), {@code round(taxable * bps / 20_000)}. */
    public static long applyHalfBps(long taxablePaise, long bps) {
        return mulDivHalfUp(taxablePaise, bps, HALF_RATE_DIVISOR);
    }

    /** Rounds paise to the nearest whole rupee (50 paise rounds up). */
    public static long roundToRupee(long paise) {
        return Math.multiplyExact(roundDivHalfUp(paise, PAISE_PER_RUPEE), PAISE_PER_RUPEE);
    }

    static BigInteger roundDivHalfUp(BigInteger numerator, BigInteger denominator) {
        BigInteger[] qr = numerator.divideAndRemainder(denominator);
        BigInteger q = qr[0];
        if (qr[1].abs().multiply(TWO).compareTo(denominator) >= 0) {
            q = q.add(BigInteger.valueOf(numerator.signum()));
        }
        return q;
    }

    private static void requirePositive(long denominator) {
        if (denominator <= 0) {
            throw new IllegalArgumentException("denominator must be positive: " + denominator);
        }
    }
}
