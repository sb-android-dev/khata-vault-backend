package com.sbdev.billing.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class GstinChecksumValidatorTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "27AAPFU0939F1ZV",
            "29AAGCB7383J1Z4",
            "27AAACR5055K1Z7",
            "24AAAAA0000A1Z8", // spec placeholder with corrected check digit
            "24BBBBB0000B1ZZ",
    })
    void acceptsValidGstins(String gstin) {
        assertThat(GstinChecksumValidator.isValid(gstin)).isTrue();
    }

    @Test
    void normalizesCaseAndWhitespace() {
        assertThat(GstinChecksumValidator.validate("  27aapfu0939f1zv ")).isEqualTo("27AAPFU0939F1ZV");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "24AAAAA0000A1Z5",  // spec placeholder: wrong check digit (expected 8)
            "24BBBBB0000B1Z2",  // spec placeholder: wrong check digit (expected Z)
            "27AAPFU0939F1ZW",  // one-off check digit
            "27AAPFU0939F1Z",   // 14 chars
            "27AAPFU0939F1ZVX", // 16 chars
            "27AAPFU0939F0ZV",  // entity number 0 not allowed
            "27AAPFU0939F1YV",  // 14th char must be Z
            "2AAAPFU0939F1ZV",  // state code not numeric
            "27AAPF10939F1ZV",  // PAN structure broken
            "27-APFU0939F1ZV",
    })
    void rejectsInvalidGstins(String gstin) {
        assertThat(GstinChecksumValidator.isValid(gstin)).isFalse();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsBlank(String gstin) {
        assertThat(GstinChecksumValidator.isValid(gstin)).isFalse();
    }

    @Test
    void validatesStateCodeRange() {
        assertThat(GstinChecksumValidator.isValid(withCheckDigit("00AAPFU0939F1Z"))).isFalse();
        assertThat(GstinChecksumValidator.isValid(withCheckDigit("39AAPFU0939F1Z"))).isFalse();
        assertThat(GstinChecksumValidator.isValid(withCheckDigit("01AAPFU0939F1Z"))).isTrue();
        assertThat(GstinChecksumValidator.isValid(withCheckDigit("38AAPFU0939F1Z"))).isTrue();
        assertThat(GstinChecksumValidator.isValid(withCheckDigit("97AAPFU0939F1Z"))).isTrue();
        assertThat(GstinChecksumValidator.isValid(withCheckDigit("99AAPFU0939F1Z"))).isTrue();
    }

    @Test
    void validateThrowsInvalidGstinProblem() {
        assertThatThrownBy(() -> GstinChecksumValidator.validate("24AAAAA0000A1Z5"))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_GSTIN));
    }

    @Test
    void extractsStateCode() {
        assertThat(GstinChecksumValidator.stateCode("24aaaaa0000a1z8")).isEqualTo("24");
    }

    private static String withCheckDigit(String first14) {
        return first14 + GstinChecksumValidator.computeCheckDigit(first14);
    }
}
