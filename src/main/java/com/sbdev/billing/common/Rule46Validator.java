package com.sbdev.billing.common;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import com.sbdev.billing.document.enums.GstRegistrationType;
import com.sbdev.billing.document.enums.SeriesType;

/**
 * CGST Rule 46(b) / 49(b) serial numbering: a consecutive serial of at most 16 characters using
 * only letters, digits, hyphen/dash and slash, unique within a financial year.
 *
 * <p>Formatted number: {@code PREFIX + sep + fyCode + sep + zero-padded seq}, e.g. {@code GST/26-27/0051}.
 */
public final class Rule46Validator {

    /** Statutory limit for tax invoices, bills of supply and credit/debit notes. */
    public static final int RULE_46_MAX_LENGTH = 16;
    /** Sanity cap for series outside Rule 46 (quotations, unregistered bills). */
    public static final int NON_STATUTORY_MAX_LENGTH = 32;
    public static final int MIN_PADDING = 1;
    public static final int MAX_PADDING = 10;

    private static final Pattern PREFIX = Pattern.compile("^[A-Z0-9/-]+$");
    private static final Pattern DOC_NUMBER = Pattern.compile("^[A-Z0-9/-]+$");
    private static final Pattern FY_CODE = Pattern.compile("^[0-9]{2}-[0-9]{2}$");

    private Rule46Validator() {
    }

    /** Upper-cases and validates a series prefix; throws {@code 422 INVALID_RULE_46_PREFIX}. */
    public static String normalizePrefix(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            throw invalid("Prefix is required.");
        }
        String p = prefix.toUpperCase(Locale.ROOT);
        if (!PREFIX.matcher(p).matches()) {
            throw invalid("Prefix '" + prefix + "' may contain only letters, digits, '-' and '/'.");
        }
        return p;
    }

    public static void validateSeparator(String separator) {
        if (!"/".equals(separator) && !"-".equals(separator)) {
            throw invalid("Separator must be '/' or '-'.");
        }
    }

    /** Whether the 16-character statutory limit applies to this series. */
    public static boolean isStatutory(SeriesType seriesType, GstRegistrationType registrationType) {
        Objects.requireNonNull(seriesType, "seriesType");
        return switch (seriesType) {
            case GST_INVOICE, CREDIT_NOTE, DEBIT_NOTE -> true;
            case NON_GST_BILL -> registrationType != GstRegistrationType.UNREGISTERED;
            case QUOTATION -> false;
        };
    }

    public static int maxLength(SeriesType seriesType, GstRegistrationType registrationType) {
        return isStatutory(seriesType, registrationType) ? RULE_46_MAX_LENGTH : NON_STATUTORY_MAX_LENGTH;
    }

    /**
     * Validates a series configuration up-front: prefix charset, separator, FY code, padding, and
     * that the longest number the padding allows still fits the length limit.
     *
     * @return the normalized (upper-case) prefix
     */
    public static String validateSeries(SeriesType seriesType, GstRegistrationType registrationType,
                                        String prefix, String separator, String fyCode, int padding) {
        String p = normalizePrefix(prefix);
        validateSeparator(separator);
        validateFyCode(fyCode);
        if (padding < MIN_PADDING || padding > MAX_PADDING) {
            throw invalid("Padding must be between " + MIN_PADDING + " and " + MAX_PADDING + ".");
        }
        int length = p.length() + separator.length() + fyCode.length() + separator.length() + padding;
        int max = maxLength(seriesType, registrationType);
        if (length > max) {
            throw invalid("Formatted number would be " + length + " characters (e.g. '"
                    + format(p, separator, fyCode, padding, 1) + "'); the limit is " + max + ".");
        }
        return p;
    }

    /** {@code PREFIX + sep + fyCode + sep + zero-padded seq}. Does not validate. */
    public static String format(String prefix, String separator, String fyCode, int padding, long seq) {
        if (seq < 1) {
            throw new IllegalArgumentException("seq must be >= 1");
        }
        String digits = Long.toString(seq);
        String padded = digits.length() >= padding ? digits : "0".repeat(padding - digits.length()) + digits;
        return prefix + separator + fyCode + separator + padded;
    }

    /** Formats and validates the final number (charset + length). */
    public static String formatAndValidate(SeriesType seriesType, GstRegistrationType registrationType,
                                           String prefix, String separator, String fyCode, int padding, long seq) {
        String number = format(prefix, separator, fyCode, padding, seq);
        validateDocNumber(seriesType, registrationType, number);
        return number;
    }

    public static void validateDocNumber(SeriesType seriesType, GstRegistrationType registrationType, String docNumber) {
        if (docNumber == null || !DOC_NUMBER.matcher(docNumber).matches()) {
            throw invalid("Document number '" + docNumber + "' may contain only upper-case letters, digits, '-' and '/'.");
        }
        int max = maxLength(seriesType, registrationType);
        if (docNumber.length() > max) {
            throw invalid("Document number '" + docNumber + "' is " + docNumber.length()
                    + " characters; the limit is " + max + ".");
        }
    }

    /**
     * Immutable numbering scope: {@code GST:<UPPER_GSTIN>} when the business has a GSTIN (so trade
     * names sharing one GSTIN share one serial space), otherwise {@code BIZ:<businessId>}.
     */
    public static String docNumberScope(String gstin, String businessId) {
        String g = GstinChecksumValidator.normalize(gstin);
        if (g != null && !g.isEmpty()) {
            return "GST:" + g;
        }
        if (businessId == null || businessId.isBlank()) {
            throw new IllegalArgumentException("businessId is required when there is no GSTIN");
        }
        return "BIZ:" + businessId;
    }

    private static void validateFyCode(String fyCode) {
        if (fyCode == null || !FY_CODE.matcher(fyCode).matches()) {
            throw invalid("FY code must look like '26-27'.");
        }
    }

    private static ApiException invalid(String detail) {
        return new ApiException(ErrorCode.INVALID_RULE_46_PREFIX, detail);
    }
}
