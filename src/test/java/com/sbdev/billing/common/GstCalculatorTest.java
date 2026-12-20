package com.sbdev.billing.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.sbdev.billing.common.GstCalculator.DocumentInput;
import com.sbdev.billing.common.GstCalculator.DocumentResult;
import com.sbdev.billing.common.GstCalculator.HsnSummaryRow;
import com.sbdev.billing.common.GstCalculator.LineInput;
import com.sbdev.billing.common.GstCalculator.LineResult;
import com.sbdev.billing.document.enums.DiscountType;

class GstCalculatorTest {

    private static final boolean INTRA = false;
    private static final boolean INTER = true;

    private static DocumentInput doc(List<LineInput> lines, boolean interState) {
        return new DocumentInput(lines, interState, false, false, 0, 0, false);
    }

    /** Shared calculation vectors (mongodb-drift-schema-specification.md §5). Mirror in Dart. */
    @Nested
    class SharedVectors {

        @Test
        void vector1_fractionalRate_intraAndInter() {
            LineInput line = LineInput.of(1_000, 100_500, 1800);

            LineResult intra = GstCalculator.calculateLine(line, INTRA);
            assertThat(intra.grossPaise()).isEqualTo(10050);
            assertThat(intra.cgstPaise()).isEqualTo(905);
            assertThat(intra.sgstPaise()).isEqualTo(905);
            assertThat(intra.igstPaise()).isZero();
            assertThat(intra.lineTotalPaise()).isEqualTo(11860);

            LineResult inter = GstCalculator.calculateLine(line, INTER);
            assertThat(inter.igstPaise()).isEqualTo(1809);
            assertThat(inter.cgstPaise()).isZero();
            assertThat(inter.sgstPaise()).isZero();
            assertThat(inter.lineTotalPaise()).isEqualTo(11859);
        }

        @Test
        void vector2_largeQtySmallRate() {
            LineResult r = GstCalculator.calculateLine(LineInput.of(100_000, 1_005, 1800), INTRA);
            assertThat(r.grossPaise()).isEqualTo(10050);
            assertThat(r.cgstPaise()).isEqualTo(905);
            assertThat(r.sgstPaise()).isEqualTo(905);
        }

        @Test
        void vector3_bulkQuantity() {
            LineResult r = GstCalculator.calculateLine(LineInput.of(10_000_000, 425, 1800), INTRA);
            assertThat(r.grossPaise()).isEqualTo(425000);
            assertThat(r.cgstPaise()).isEqualTo(38250);
            assertThat(r.sgstPaise()).isEqualTo(38250);
            assertThat(r.lineTotalPaise()).isEqualTo(501500);
        }

        @Test
        void vector4_fivePercent_intraAndInter() {
            LineInput line = LineInput.of(1_000, 100_100, 500);

            LineResult intra = GstCalculator.calculateLine(line, INTRA);
            assertThat(intra.grossPaise()).isEqualTo(10010);
            assertThat(intra.cgstPaise()).isEqualTo(250);
            assertThat(intra.sgstPaise()).isEqualTo(250);

            assertThat(GstCalculator.calculateLine(line, INTER).igstPaise()).isEqualTo(501);
        }

        @Test
        void vector5_quarterPercent_roundsHalfUp() {
            LineResult r = GstCalculator.calculateLine(LineInput.of(1_000, 100_000, 25), INTRA);
            assertThat(r.cgstPaise()).isEqualTo(13);
            assertThat(r.sgstPaise()).isEqualTo(13);
        }

        @Test
        void vector6_onePointFivePercent() {
            LineResult r = GstCalculator.calculateLine(LineInput.of(1_000, 100_000, 150), INTRA);
            assertThat(r.cgstPaise()).isEqualTo(75);
            assertThat(r.sgstPaise()).isEqualTo(75);
        }

        @Test
        void vector7_taxInclusive() {
            LineResult r = GstCalculator.calculateLine(LineInput.of(1_000, 118_000, 1800), INTRA, true);
            assertThat(r.taxableValuePaise()).isEqualTo(10000);
            assertThat(r.cgstPaise()).isEqualTo(900);
            assertThat(r.sgstPaise()).isEqualTo(900);
            assertThat(r.lineTotalPaise()).isEqualTo(11800);
        }

        @Test
        void vector8_reverseCharge() {
            DocumentResult r = GstCalculator.calculate(new DocumentInput(
                    List.of(LineInput.of(1_000, 100_000, 1800)), INTRA, false, true, 0, 0, true));
            assertThat(r.lines().getFirst().cgstPaise()).isEqualTo(900);
            assertThat(r.lines().getFirst().sgstPaise()).isEqualTo(900);
            assertThat(r.totals().cgstTotalPaise()).isEqualTo(900);
            assertThat(r.totals().sgstTotalPaise()).isEqualTo(900);
            assertThat(r.totals().grandTotalPaise()).isEqualTo(11800);
            assertThat(r.totals().buyerPayablePaise()).isEqualTo(10000);
        }
    }

    @Nested
    class LineDiscounts {

        @Test
        void flatDiscountReducesTaxableValue() {
            LineInput line = new LineInput("7411", 1_000, 100_000, DiscountType.FLAT, 1_000, 1800, 0);
            LineResult r = GstCalculator.calculateLine(line, INTRA);
            assertThat(r.grossPaise()).isEqualTo(10000);
            assertThat(r.lineDiscountPaise()).isEqualTo(1000);
            assertThat(r.taxableValuePaise()).isEqualTo(9000);
            assertThat(r.cgstPaise()).isEqualTo(810);
            assertThat(r.lineTotalPaise()).isEqualTo(10620);
        }

        @Test
        void percentDiscountIsRoundedHalfUp() {
            // 10050 * 2.5% = 251.25 -> 251
            LineInput line = new LineInput(null, 1_000, 100_500, DiscountType.PERCENT, 250, 0, 0);
            LineResult r = GstCalculator.calculateLine(line, INTRA);
            assertThat(r.lineDiscountPaise()).isEqualTo(251);
            assertThat(r.taxableValuePaise()).isEqualTo(9799);
        }

        @Test
        void hundredPercentDiscountGivesZeroLine() {
            LineInput line = new LineInput(null, 1_000, 100_000, DiscountType.PERCENT, 10_000, 1800, 0);
            LineResult r = GstCalculator.calculateLine(line, INTRA);
            assertThat(r.taxableValuePaise()).isZero();
            assertThat(r.lineTotalPaise()).isZero();
        }

        @Test
        void taxInclusiveDiscountAppliesToInclusivePrice() {
            // 118.00 inclusive, ₹18.00 off -> 100.00 inclusive -> taxable round(10000/1.18) = 8475
            LineInput line = new LineInput(null, 1_000, 118_000, DiscountType.FLAT, 1_800, 1800, 0);
            LineResult r = GstCalculator.calculateLine(line, INTRA, true);
            assertThat(r.taxableValuePaise()).isEqualTo(8475);
            assertThat(r.cgstPaise()).isEqualTo(763); // 762.75 -> 763
            assertThat(r.lineTotalPaise()).isEqualTo(10001); // 1 paisa drift is absorbed by round-off
        }
    }

    @Nested
    class InvoiceDiscount {

        @Test
        void isSplitProRataBeforeTaxWithLargestRemainder() {
            List<LineInput> lines = List.of(
                    LineInput.of(1_000, 100_000, 1800),
                    LineInput.of(1_000, 200_000, 1800),
                    LineInput.of(1_000, 300_000, 1800));
            DocumentResult r = GstCalculator.calculate(new DocumentInput(lines, INTRA, false, false, 1_000, 0, false));

            // exact shares 166.67 / 333.33 / 500 -> floors 166/333/500, leftover 1 -> largest remainder (line 0)
            assertThat(r.lines()).extracting(LineResult::invoiceDiscountSharePaise).containsExactly(167L, 333L, 500L);
            assertThat(r.lines()).extracting(LineResult::taxableValuePaise).containsExactly(9833L, 19667L, 29500L);
            assertThat(r.totals().subtotalPaise()).isEqualTo(60000);
            assertThat(r.totals().invoiceDiscountPaise()).isEqualTo(1000);
            assertThat(r.totals().taxableTotalPaise()).isEqualTo(59000);
            // tax is on the discounted taxable value
            assertThat(r.lines()).extracting(LineResult::cgstPaise).containsExactly(885L, 1770L, 2655L);
            assertThat(r.totals().grandTotalPaise()).isEqualTo(59000 + 2 * (885 + 1770 + 2655));
        }

        @Test
        void tiesGoToLowerLineIndex() {
            long[] shares = GstCalculator.allocateProRata(2, new long[] {100, 100, 100});
            assertThat(shares).containsExactly(1, 1, 0);
        }

        @Test
        void zeroWeightLinesNeverReceiveAShare() {
            // exact 2.5 / 2.5 -> floors 2/2, leftover 1 -> tie -> lower index
            long[] shares = GstCalculator.allocateProRata(5, new long[] {0, 3, 0, 3, 0});
            assertThat(shares).containsExactly(0, 3, 0, 2, 0);
        }

        @Test
        void sharesAlwaysSumExactly() {
            long[] weights = {9_999, 1, 33_333, 77_777, 123, 5};
            for (long amount = 0; amount <= 121_238; amount += 997) {
                long[] shares = GstCalculator.allocateProRata(amount, weights);
                assertThat(Arrays.stream(shares).sum()).isEqualTo(amount);
                for (int i = 0; i < weights.length; i++) {
                    assertThat(shares[i]).isBetween(0L, weights[i]);
                }
            }
        }

        @Test
        void fullDiscountZeroesTheDocument() {
            DocumentResult r = GstCalculator.calculate(new DocumentInput(
                    List.of(LineInput.of(1_000, 100_000, 1800)), INTRA, false, false, 10_000, 0, true));
            assertThat(r.totals().taxableTotalPaise()).isZero();
            assertThat(r.totals().grandTotalPaise()).isZero();
        }

        @Test
        void cannotExceedSubtotal() {
            assertThatThrownBy(() -> GstCalculator.calculate(new DocumentInput(
                    List.of(LineInput.of(1_000, 100_000, 1800)), INTRA, false, false, 10_001, 0, false)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("exceeds subtotal");
        }
    }

    @Nested
    class DocumentTotals {

        @Test
        void specExampleDocument() {
            DocumentResult r = GstCalculator.calculate(doc(List.of(LineInput.of(1_500, 100_000, 1800)), INTRA));
            var t = r.totals();
            assertThat(t.subtotalPaise()).isEqualTo(15000);
            assertThat(t.taxableTotalPaise()).isEqualTo(15000);
            assertThat(t.cgstTotalPaise()).isEqualTo(1350);
            assertThat(t.sgstTotalPaise()).isEqualTo(1350);
            assertThat(t.grandTotalPaise()).isEqualTo(17700);
            assertThat(t.buyerPayablePaise()).isEqualTo(17700);
            assertThat(t.roundOffPaise()).isZero();
        }

        @Test
        void roundOffToNearestRupeeDown() {
            // vector 4 intra: 10010 + 250 + 250 = 10510 -> 10500
            DocumentResult r = GstCalculator.calculate(new DocumentInput(
                    List.of(LineInput.of(1_000, 100_100, 500)), INTRA, false, false, 0, 0, true));
            assertThat(r.totals().roundOffPaise()).isEqualTo(-10);
            assertThat(r.totals().grandTotalPaise()).isEqualTo(10500);
        }

        @Test
        void roundOffFiftyPaiseRoundsUp() {
            DocumentResult r = GstCalculator.calculate(new DocumentInput(
                    List.of(LineInput.of(1_000, 100_500, 0)), INTRA, false, false, 0, 0, true));
            assertThat(r.totals().roundOffPaise()).isEqualTo(50);
            assertThat(r.totals().grandTotalPaise()).isEqualTo(10100);
        }

        @Test
        void noRoundOffWhenDisabled() {
            DocumentResult r = GstCalculator.calculate(doc(List.of(LineInput.of(1_000, 100_100, 500)), INTRA));
            assertThat(r.totals().roundOffPaise()).isZero();
            assertThat(r.totals().grandTotalPaise()).isEqualTo(10510);
        }

        @Test
        void additionalChargesAreAddedAfterTaxAndUntaxed() {
            DocumentResult r = GstCalculator.calculate(new DocumentInput(
                    List.of(LineInput.of(1_000, 100_000, 1800)), INTRA, false, false, 0, 500, false));
            assertThat(r.totals().taxableTotalPaise()).isEqualTo(10000);
            assertThat(r.totals().cgstTotalPaise()).isEqualTo(900);
            assertThat(r.totals().additionalChargesPaise()).isEqualTo(500);
            assertThat(r.totals().grandTotalPaise()).isEqualTo(12300);
        }

        @Test
        void reverseChargeExcludesAllTaxIncludingCessFromBuyerPayable() {
            LineInput line = new LineInput("2402", 1_000, 100_000, DiscountType.NONE, 0, 2800, 1200);
            DocumentResult r = GstCalculator.calculate(new DocumentInput(List.of(line), INTER, false, true, 0, 300, false));
            var t = r.totals();
            assertThat(t.igstTotalPaise()).isEqualTo(2800);
            assertThat(t.cessTotalPaise()).isEqualTo(1200);
            assertThat(t.grandTotalPaise()).isEqualTo(10000 + 2800 + 1200 + 300);
            assertThat(t.buyerPayablePaise()).isEqualTo(10000 + 300);
        }

        @Test
        void cessIsComputedOnTaxableValue() {
            LineInput line = new LineInput(null, 1_000, 100_050, DiscountType.NONE, 0, 2800, 1500);
            LineResult r = GstCalculator.calculateLine(line, INTRA);
            assertThat(r.grossPaise()).isEqualTo(10005);
            assertThat(r.cgstPaise()).isEqualTo(1401);  // 1400.7
            assertThat(r.cessPaise()).isEqualTo(1501);  // 1500.75
            assertThat(r.lineTotalPaise()).isEqualTo(10005 + 1401 + 1401 + 1501);
        }

        @Test
        void taxInclusiveBackCalculationIncludesCess() {
            // 18% GST + 12% cess: inclusive 130.00 -> taxable 130.00 / 1.30 = 100.00
            LineInput line = new LineInput(null, 1_000, 130_000, DiscountType.NONE, 0, 1800, 1200);
            LineResult r = GstCalculator.calculateLine(line, INTER, true);
            assertThat(r.taxableValuePaise()).isEqualTo(10000);
            assertThat(r.igstPaise()).isEqualTo(1800);
            assertThat(r.cessPaise()).isEqualTo(1200);
            assertThat(r.lineTotalPaise()).isEqualTo(13000);
        }

        @Test
        void nonGstLinesCarryNoTax() {
            DocumentResult r = GstCalculator.calculate(doc(List.of(LineInput.of(2_000, 50_000, 0)), INTRA));
            assertThat(r.totals().totalTaxPaise()).isZero();
            assertThat(r.totals().grandTotalPaise()).isEqualTo(10000);
        }
    }

    @Nested
    class HsnSummary {

        @Test
        void groupsByHsnAndRateInFirstSeenOrder() {
            List<LineInput> lines = List.of(
                    new LineInput("7411", 1_000, 100_000, DiscountType.NONE, 0, 1800, 0),
                    new LineInput("7412", 1_000, 50_000, DiscountType.NONE, 0, 1800, 0),
                    new LineInput("7411", 2_000, 100_000, DiscountType.NONE, 0, 1800, 0),
                    new LineInput("7411", 1_000, 100_000, DiscountType.NONE, 0, 500, 0));
            List<HsnSummaryRow> rows = GstCalculator.calculate(doc(lines, INTRA)).hsnSummary();

            assertThat(rows).containsExactly(
                    new HsnSummaryRow("7411", 1800, 30000, 2700, 2700, 0, 0),
                    new HsnSummaryRow("7412", 1800, 5000, 450, 450, 0, 0),
                    new HsnSummaryRow("7411", 500, 10000, 250, 250, 0, 0));
        }
    }

    @Nested
    class Validation {

        @Test
        void rejectsEmptyDocument() {
            assertThatThrownBy(() -> GstCalculator.calculate(doc(List.of(), INTRA)))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void rejectsNonPositiveQuantityAndNegativeRate() {
            assertThatThrownBy(() -> GstCalculator.calculateLine(LineInput.of(0, 100, 0), INTRA))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> GstCalculator.calculateLine(LineInput.of(1_000, -1, 0), INTRA))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void rejectsOutOfRangeRatesAndDiscounts() {
            assertThatThrownBy(() -> GstCalculator.calculateLine(LineInput.of(1_000, 100, 10_001), INTRA))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> GstCalculator.calculateLine(
                    new LineInput(null, 1_000, 100_000, DiscountType.FLAT, 10_001, 0, 0), INTRA))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> GstCalculator.calculateLine(
                    new LineInput(null, 1_000, 100_000, DiscountType.PERCENT, 10_001, 0, 0), INTRA))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> GstCalculator.calculateLine(
                    new LineInput(null, 1_000, 100_000, DiscountType.NONE, 5, 0, 0), INTRA))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void overflowSurfacesAsArithmeticException() {
            assertThatThrownBy(() -> GstCalculator.calculateLine(LineInput.of(Long.MAX_VALUE, Long.MAX_VALUE, 0), INTRA))
                    .isInstanceOf(ArithmeticException.class);
        }

        @Test
        void hugeButRepresentableValuesUseBigIntegerFallback() {
            // 10,000,000 units x ₹10,000,000.000 = ₹10^14 -> 10^16 paise
            LineResult r = GstCalculator.calculateLine(LineInput.of(10_000_000_000L, 10_000_000_000L, 1800), INTER);
            assertThat(r.grossPaise()).isEqualTo(10_000_000_000_000_000L);
            assertThat(r.igstPaise()).isEqualTo(1_800_000_000_000_000L);
        }
    }
}
