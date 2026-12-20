package com.sbdev.billing.common;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Structural + check-digit validation of a regular 15-character GSTIN.
 *
 * <pre>
 *  24 AAAAA0000A 1 Z 8
 *  │  │          │ │ └ check digit (base-36, mod 36)
 *  │  │          │ └── default 'Z'
 *  │  │          └──── entity number (1-9, A-Z)
 *  │  └─────────────── PAN
 *  └────────────────── state code (01-38, 97, 99)
 * </pre>
 */
public final class GstinChecksumValidator {

    public static final int LENGTH = 15;

    private static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final Pattern FORMAT = Pattern.compile("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$");

    private GstinChecksumValidator() {
    }

    /** Trims and upper-cases; returns {@code null} for {@code null}. */
    public static String normalize(String gstin) {
        return gstin == null ? null : gstin.trim().toUpperCase(Locale.ROOT);
    }

    public static boolean isValid(String gstin) {
        String g = normalize(gstin);
        return g != null
                && FORMAT.matcher(g).matches()
                && isValidStateCode(g.substring(0, 2))
                && computeCheckDigit(g.substring(0, LENGTH - 1)) == g.charAt(LENGTH - 1);
    }

    /** Returns the normalized GSTIN or throws {@code 422 INVALID_GSTIN}. */
    public static String validate(String gstin) {
        String g = normalize(gstin);
        if (!isValid(g)) {
            throw new ApiException(ErrorCode.INVALID_GSTIN, "GSTIN '" + gstin + "' is not a valid 15-character GSTIN.");
        }
        return g;
    }

    /** Two-digit state code of a valid GSTIN (e.g. {@code "24"}). */
    public static String stateCode(String gstin) {
        return validate(gstin).substring(0, 2);
    }

    /** Check digit for the first 14 characters (already upper-case). */
    static char computeCheckDigit(String first14) {
        int sum = 0;
        for (int i = 0; i < first14.length(); i++) {
            int value = ALPHABET.indexOf(first14.charAt(i));
            if (value < 0) {
                throw new IllegalArgumentException("invalid GSTIN character: " + first14.charAt(i));
            }
            int product = value * (i % 2 == 0 ? 1 : 2);
            sum += product / 36 + product % 36;
        }
        return ALPHABET.charAt((36 - sum % 36) % 36);
    }

    private static boolean isValidStateCode(String code) {
        int c = Integer.parseInt(code);
        return (c >= 1 && c <= 38) || c == 97 || c == 99;
    }
}
