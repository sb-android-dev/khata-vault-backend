package com.sbdev.billing.common;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;

import com.sbdev.billing.document.enums.DiscountType;

/**
 * Pure line-item and document GST calculator. The Dart client runs the identical algorithm; any
 * change here must be mirrored there and covered by the shared test vectors.
 *
 * <h2>Algorithm (per document)</h2>
 * <ol>
 *   <li><b>Gross</b> (M2): {@code round(qtyMillis * rateMillis / 10_000)}.</li>
 *   <li><b>Line discount</b>: NONE = 0; FLAT = {@code discountValue} paise; PERCENT =
 *       {@code round(gross * discountValue / 10_000)}. {@code net = gross - lineDiscount}.</li>
 *   <li><b>Line base</b> (pre-tax value): {@code net} when tax-exclusive; when tax-inclusive
 *       {@code round(net * 10_000 / (10_000 + gstRateBps + cessRateBps))}.</li>
 *   <li><b>Invoice discount</b> (pre-tax, pro-rata): {@code invoiceDiscountPaise} is split across
 *       lines in proportion to line base, using the largest-remainder method (ties go to the
 *       lower line index) so the shares sum exactly. {@code taxable = base - share}.</li>
 *   <li><b>Tax</b> on {@code taxable}: intra-state CGST = SGST = {@code round(taxable * gstRateBps / 20_000)}
 *       (M1 symmetric half-rate); inter-state IGST = {@code round(taxable * gstRateBps / 10_000)};
 *       cess = {@code round(taxable * cessRateBps / 10_000)}.</li>
 *   <li>{@code lineTotal = taxable + cgst + sgst + igst + cess}.</li>
 *   <li><b>Additional charges</b> are added after tax and are not taxed.</li>
 *   <li><b>Round-off</b> (optional): {@code grandTotal} is rounded to the nearest rupee (50 paise up).</li>
 *   <li><b>Reverse charge</b>: tax is still computed and shown, but {@code buyerPayable = grandTotal - totalTax}.</li>
 * </ol>
 * All rounding is half-up ({@link MoneyMath}). Invalid input throws {@link IllegalArgumentException}.
 */
public final class GstCalculator {

    public static final long MAX_GST_RATE_BPS = 10_000L;
    public static final long MAX_CESS_RATE_BPS = 50_000L;
    public static final long MAX_PERCENT_DISCOUNT_BPS = 10_000L;

    private GstCalculator() {
    }

    // ------------------------------------------------------------------ inputs

    public record LineInput(
            String hsnSac,
            long qtyMillis,
            long rateMillis,
            DiscountType discountType,
            long discountValue,
            long gstRateBps,
            long cessRateBps) {

        public static LineInput of(long qtyMillis, long rateMillis, long gstRateBps) {
            return new LineInput(null, qtyMillis, rateMillis, DiscountType.NONE, 0, gstRateBps, 0);
        }
    }

    public record DocumentInput(
            List<LineInput> lines,
            boolean interState,
            boolean taxInclusive,
            boolean reverseCharge,
            long invoiceDiscountPaise,
            long additionalChargesPaise,
            boolean applyRoundOff) {

        public DocumentInput {
            lines = List.copyOf(Objects.requireNonNull(lines, "lines"));
        }
    }

    // ------------------------------------------------------------------ outputs

    public record LineResult(
            long grossPaise,
            long lineDiscountPaise,
            long invoiceDiscountSharePaise,
            long taxableValuePaise,
            long cgstPaise,
            long sgstPaise,
            long igstPaise,
            long cessPaise,
            long lineTotalPaise) {
    }

    public record Totals(
            long subtotalPaise,
            long invoiceDiscountPaise,
            long additionalChargesPaise,
            long taxableTotalPaise,
            long cgstTotalPaise,
            long sgstTotalPaise,
            long igstTotalPaise,
            long cessTotalPaise,
            long roundOffPaise,
            long grandTotalPaise,
            long buyerPayablePaise) {

        public long totalTaxPaise() {
            return Math.addExact(Math.addExact(cgstTotalPaise, sgstTotalPaise), Math.addExact(igstTotalPaise, cessTotalPaise));
        }
    }

    /** One row per (HSN/SAC, GST rate), in order of first appearance. */
    public record HsnSummaryRow(
            String hsnSac,
            long gstRateBps,
            long taxableValuePaise,
            long cgstPaise,
            long sgstPaise,
            long igstPaise,
            long cessPaise) {
    }

    public record DocumentResult(List<LineResult> lines, Totals totals, List<HsnSummaryRow> hsnSummary) {
    }

    // ------------------------------------------------------------------ API

    public static DocumentResult calculate(DocumentInput doc) {
        Objects.requireNonNull(doc, "doc");
        if (doc.lines().isEmpty()) {
            throw new IllegalArgumentException("document must have at least one line");
        }
        requireNonNegative(doc.invoiceDiscountPaise(), "invoiceDiscountPaise");
        requireNonNegative(doc.additionalChargesPaise(), "additionalChargesPaise");

        int n = doc.lines().size();
        long[] gross = new long[n];
        long[] lineDiscount = new long[n];
        long[] base = new long[n];
        long subtotal = 0;
        for (int i = 0; i < n; i++) {
            LineInput line = doc.lines().get(i);
            validateLine(line, i);
            gross[i] = MoneyMath.computeGrossPaise(line.qtyMillis(), line.rateMillis());
            lineDiscount[i] = lineDiscount(line, gross[i], i);
            long net = gross[i] - lineDiscount[i];
            base[i] = doc.taxInclusive()
                    ? MoneyMath.mulDivHalfUp(net, MoneyMath.BPS_DIVISOR,
                            MoneyMath.BPS_DIVISOR + line.gstRateBps() + line.cessRateBps())
                    : net;
            subtotal = Math.addExact(subtotal, base[i]);
        }

        if (doc.invoiceDiscountPaise() > subtotal) {
            throw new IllegalArgumentException(
                    "invoiceDiscountPaise " + doc.invoiceDiscountPaise() + " exceeds subtotal " + subtotal);
        }
        long[] share = allocateProRata(doc.invoiceDiscountPaise(), base);

        List<LineResult> results = new ArrayList<>(n);
        long taxableTotal = 0, cgstTotal = 0, sgstTotal = 0, igstTotal = 0, cessTotal = 0;
        for (int i = 0; i < n; i++) {
            LineInput line = doc.lines().get(i);
            LineResult r = taxLine(gross[i], lineDiscount[i], share[i], base[i] - share[i],
                    line.gstRateBps(), line.cessRateBps(), doc.interState());
            results.add(r);
            taxableTotal = Math.addExact(taxableTotal, r.taxableValuePaise());
            cgstTotal = Math.addExact(cgstTotal, r.cgstPaise());
            sgstTotal = Math.addExact(sgstTotal, r.sgstPaise());
            igstTotal = Math.addExact(igstTotal, r.igstPaise());
            cessTotal = Math.addExact(cessTotal, r.cessPaise());
        }

        long totalTax = Math.addExact(Math.addExact(cgstTotal, sgstTotal), Math.addExact(igstTotal, cessTotal));
        long preRound = Math.addExact(Math.addExact(taxableTotal, totalTax), doc.additionalChargesPaise());
        long grandTotal = doc.applyRoundOff() ? MoneyMath.roundToRupee(preRound) : preRound;
        long roundOff = grandTotal - preRound;
        long buyerPayable = doc.reverseCharge() ? grandTotal - totalTax : grandTotal;

        Totals totals = new Totals(subtotal, doc.invoiceDiscountPaise(), doc.additionalChargesPaise(), taxableTotal,
                cgstTotal, sgstTotal, igstTotal, cessTotal, roundOff, grandTotal, buyerPayable);
        return new DocumentResult(List.copyOf(results), totals, hsnSummary(doc.lines(), results));
    }

    /** Single tax-exclusive line with no invoice-level adjustments. */
    public static LineResult calculateLine(LineInput line, boolean interState) {
        return calculateLine(line, interState, false);
    }

    /** Single line with no invoice-level adjustments. */
    public static LineResult calculateLine(LineInput line, boolean interState, boolean taxInclusive) {
        return calculate(new DocumentInput(List.of(line), interState, taxInclusive, false, 0, 0, false))
                .lines().getFirst();
    }

    // ------------------------------------------------------------------ internals

    private static LineResult taxLine(long gross, long lineDiscount, long share, long taxable,
                                      long gstRateBps, long cessRateBps, boolean interState) {
        long cgst = 0, sgst = 0, igst = 0;
        if (interState) {
            igst = MoneyMath.applyBps(taxable, gstRateBps);
        } else {
            cgst = MoneyMath.applyHalfBps(taxable, gstRateBps);
            sgst = cgst;
        }
        long cess = MoneyMath.applyBps(taxable, cessRateBps);
        long lineTotal = Math.addExact(Math.addExact(taxable, Math.addExact(cgst, sgst)), Math.addExact(igst, cess));
        return new LineResult(gross, lineDiscount, share, taxable, cgst, sgst, igst, cess, lineTotal);
    }

    private static long lineDiscount(LineInput line, long gross, int i) {
        long value = line.discountValue();
        return switch (line.discountType()) {
            case NONE -> {
                if (value != 0) {
                    throw new IllegalArgumentException("line " + i + ": discountValue must be 0 when discountType is NONE");
                }
                yield 0;
            }
            case FLAT -> {
                if (value < 0 || value > gross) {
                    throw new IllegalArgumentException("line " + i + ": FLAT discount must be within 0.." + gross);
                }
                yield value;
            }
            case PERCENT -> {
                if (value < 0 || value > MAX_PERCENT_DISCOUNT_BPS) {
                    throw new IllegalArgumentException("line " + i + ": PERCENT discount must be within 0..10000 bps");
                }
                yield MoneyMath.applyBps(gross, value);
            }
        };
    }

    private static void validateLine(LineInput line, int i) {
        Objects.requireNonNull(line, "line " + i);
        Objects.requireNonNull(line.discountType(), "line " + i + ": discountType");
        if (line.qtyMillis() <= 0) {
            throw new IllegalArgumentException("line " + i + ": qtyMillis must be positive");
        }
        requireNonNegative(line.rateMillis(), "line " + i + ": rateMillis");
        if (line.gstRateBps() < 0 || line.gstRateBps() > MAX_GST_RATE_BPS) {
            throw new IllegalArgumentException("line " + i + ": gstRateBps must be within 0..10000");
        }
        if (line.cessRateBps() < 0 || line.cessRateBps() > MAX_CESS_RATE_BPS) {
            throw new IllegalArgumentException("line " + i + ": cessRateBps must be within 0..50000");
        }
    }

    /**
     * Largest-remainder split of {@code amount} across {@code weights}. Shares are non-negative,
     * sum exactly to {@code amount}, and a zero-weight line always gets 0. Ties go to the lower index.
     */
    static long[] allocateProRata(long amount, long[] weights) {
        int n = weights.length;
        long[] shares = new long[n];
        if (amount == 0) {
            return shares;
        }
        long totalWeight = 0;
        for (long w : weights) {
            totalWeight = Math.addExact(totalWeight, w);
        }
        if (totalWeight <= 0) {
            throw new IllegalArgumentException("cannot allocate " + amount + " across zero total weight");
        }
        BigInteger bigAmount = BigInteger.valueOf(amount);
        BigInteger bigTotal = BigInteger.valueOf(totalWeight);
        BigInteger[] remainders = new BigInteger[n];
        long allocated = 0;
        for (int i = 0; i < n; i++) {
            BigInteger[] qr = bigAmount.multiply(BigInteger.valueOf(weights[i])).divideAndRemainder(bigTotal);
            shares[i] = qr[0].longValueExact();
            remainders[i] = qr[1];
            allocated += shares[i];
        }
        long leftover = amount - allocated;
        int[] order = IntStream.range(0, n).boxed()
                .sorted(Comparator.<Integer, BigInteger>comparing(i -> remainders[i]).reversed()
                        .thenComparing(Comparator.naturalOrder()))
                .mapToInt(Integer::intValue)
                .toArray();
        for (int k = 0; k < leftover; k++) {
            shares[order[k]]++;
        }
        return shares;
    }

    private static List<HsnSummaryRow> hsnSummary(List<LineInput> lines, List<LineResult> results) {
        record Key(String hsnSac, long gstRateBps) {
        }
        Map<Key, long[]> acc = new LinkedHashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            LineInput in = lines.get(i);
            LineResult r = results.get(i);
            long[] a = acc.computeIfAbsent(new Key(in.hsnSac(), in.gstRateBps()), k -> new long[5]);
            a[0] = Math.addExact(a[0], r.taxableValuePaise());
            a[1] = Math.addExact(a[1], r.cgstPaise());
            a[2] = Math.addExact(a[2], r.sgstPaise());
            a[3] = Math.addExact(a[3], r.igstPaise());
            a[4] = Math.addExact(a[4], r.cessPaise());
        }
        return acc.entrySet().stream()
                .map(e -> new HsnSummaryRow(e.getKey().hsnSac(), e.getKey().gstRateBps(),
                        e.getValue()[0], e.getValue()[1], e.getValue()[2], e.getValue()[3], e.getValue()[4]))
                .toList();
    }

    private static void requireNonNegative(long value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must not be negative");
        }
    }
}
