package com.sbdev.billing.common;

import static com.sbdev.billing.document.enums.GstRegistrationType.COMPOSITION;
import static com.sbdev.billing.document.enums.GstRegistrationType.REGULAR;
import static com.sbdev.billing.document.enums.GstRegistrationType.UNREGISTERED;
import static com.sbdev.billing.document.enums.SeriesType.CREDIT_NOTE;
import static com.sbdev.billing.document.enums.SeriesType.DEBIT_NOTE;
import static com.sbdev.billing.document.enums.SeriesType.GST_INVOICE;
import static com.sbdev.billing.document.enums.SeriesType.NON_GST_BILL;
import static com.sbdev.billing.document.enums.SeriesType.QUOTATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class Rule46ValidatorTest {

    @Test
    void formatsWithZeroPadding() {
        assertThat(Rule46Validator.format("GST", "/", "26-27", 4, 51)).isEqualTo("GST/26-27/0051");
        assertThat(Rule46Validator.format("INV", "-", "26-27", 3, 1)).isEqualTo("INV-26-27-001");
        assertThat(Rule46Validator.format("INV", "/", "26-27", 2, 12345)).isEqualTo("INV/26-27/12345");
    }

    @Test
    void normalizesPrefixToUpperCase() {
        assertThat(Rule46Validator.normalizePrefix("gst")).isEqualTo("GST");
        assertThat(Rule46Validator.normalizePrefix("Ab-1/x")).isEqualTo("AB-1/X");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GS T", "GST_1", "GST#", "", "  ", "GST.", "₹GST", "GST\\"})
    void rejectsIllegalPrefixCharacters(String prefix) {
        assertInvalid(() -> Rule46Validator.normalizePrefix(prefix));
    }

    @Test
    void rejectsNullPrefixAndBadSeparator() {
        assertInvalid(() -> Rule46Validator.normalizePrefix(null));
        assertInvalid(() -> Rule46Validator.validateSeparator("_"));
        assertInvalid(() -> Rule46Validator.validateSeparator(""));
        assertInvalid(() -> Rule46Validator.validateSeparator(null));
    }

    @Test
    void sixteenCharactersIsAcceptedSeventeenIsRejected() {
        // "ABCDEF/26-27/" is 13 chars; padding 3 -> 16, padding 4 -> 17
        assertThat(Rule46Validator.validateSeries(GST_INVOICE, REGULAR, "abcdef", "/", "26-27", 3)).isEqualTo("ABCDEF");
        assertInvalid(() -> Rule46Validator.validateSeries(GST_INVOICE, REGULAR, "ABCDEF", "/", "26-27", 4));

        Rule46Validator.validateDocNumber(GST_INVOICE, REGULAR, "ABCDEF/26-27/001");
        assertInvalid(() -> Rule46Validator.validateDocNumber(GST_INVOICE, REGULAR, "ABCDEF/26-27/0001"));
    }

    @Test
    void sixteenCharacterLimitAppliesToStatutorySeriesOnly() {
        assertThat(Rule46Validator.isStatutory(GST_INVOICE, REGULAR)).isTrue();
        assertThat(Rule46Validator.isStatutory(CREDIT_NOTE, REGULAR)).isTrue();
        assertThat(Rule46Validator.isStatutory(DEBIT_NOTE, COMPOSITION)).isTrue();
        assertThat(Rule46Validator.isStatutory(NON_GST_BILL, COMPOSITION)).isTrue();
        assertThat(Rule46Validator.isStatutory(NON_GST_BILL, REGULAR)).isTrue();
        assertThat(Rule46Validator.isStatutory(NON_GST_BILL, UNREGISTERED)).isFalse();
        assertThat(Rule46Validator.isStatutory(QUOTATION, REGULAR)).isFalse();

        // 17 chars is fine where Rule 46 does not apply
        Rule46Validator.validateSeries(QUOTATION, REGULAR, "ABCDEF", "/", "26-27", 4);
        Rule46Validator.validateSeries(NON_GST_BILL, UNREGISTERED, "ABCDEF", "/", "26-27", 4);
        assertInvalid(() -> Rule46Validator.validateSeries(NON_GST_BILL, COMPOSITION, "ABCDEF", "/", "26-27", 4));
        assertInvalid(() -> Rule46Validator.validateSeries(CREDIT_NOTE, REGULAR, "ABCDEF", "/", "26-27", 4));
    }

    @Test
    void finalNumberIsRecheckedWhenSequenceOutgrowsPadding() {
        assertThat(Rule46Validator.formatAndValidate(GST_INVOICE, REGULAR, "ABCDEF", "/", "26-27", 3, 999))
                .isEqualTo("ABCDEF/26-27/999");
        assertInvalid(() -> Rule46Validator.formatAndValidate(GST_INVOICE, REGULAR, "ABCDEF", "/", "26-27", 3, 1000));
    }

    @Test
    void validatesPaddingAndFyCode() {
        assertInvalid(() -> Rule46Validator.validateSeries(QUOTATION, REGULAR, "Q", "/", "26-27", 0));
        assertInvalid(() -> Rule46Validator.validateSeries(QUOTATION, REGULAR, "Q", "/", "26-27", 11));
        assertInvalid(() -> Rule46Validator.validateSeries(QUOTATION, REGULAR, "Q", "/", "2026-27", 4));
        assertInvalid(() -> Rule46Validator.validateSeries(QUOTATION, REGULAR, "Q", "/", null, 4));
    }

    @Test
    void rejectsLowerCaseDocNumbers() {
        assertInvalid(() -> Rule46Validator.validateDocNumber(GST_INVOICE, REGULAR, "gst/26-27/0001"));
        assertInvalid(() -> Rule46Validator.validateDocNumber(GST_INVOICE, REGULAR, null));
    }

    @Test
    void docNumberScope() {
        assertThat(Rule46Validator.docNumberScope("24aaaaa0000a1z8", "biz-1")).isEqualTo("GST:24AAAAA0000A1Z8");
        assertThat(Rule46Validator.docNumberScope(null, "0193b1c2-7d3e-7abc-8def-0123456789ab"))
                .isEqualTo("BIZ:0193b1c2-7d3e-7abc-8def-0123456789ab");
        assertThat(Rule46Validator.docNumberScope("  ", "biz-1")).isEqualTo("BIZ:biz-1");
        assertThatThrownBy(() -> Rule46Validator.docNumberScope(null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    private static void assertInvalid(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_RULE_46_PREFIX));
    }
}
