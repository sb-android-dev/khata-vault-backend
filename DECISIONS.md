# Architecture Decisions (`billing-backend`)

These decisions are **locked**. Changing one requires updating this file, `mongodb-drift-schema-specification.md`, and the mobile app in the same change.

Full schema reference: [`mongodb-drift-schema-specification.md`](mongodb-drift-schema-specification.md)

---

## 1. Locked Decision Table

| ID | Area | Decision |
| :--- | :--- | :--- |
| **#1** | Backend language | Java 21. Virtual threads enabled. DTOs are `record`s. |
| **#2** | Spring Boot stack | Spring Boot `4.2.0` with modular starters (`spring-boot-starter-webmvc`, …), `spring.mongodb.uri`, `firebase-admin:9.12.0`, `springdoc-openapi-starter-webmvc-ui:3.3.0`. |
| **#3** | Device push ID | `fcmFid` (Firebase Installation ID) stored in `user_devices`. Stale IDs are cleared when a send fails as unregistered. |
| **#4** | Numeric types | Scaled 64-bit integers only — never `double`/`BigDecimal` on the wire or in storage. `*Paise` (`100` = ₹1.00), `*Bps` (`100` = 1.00%), `qtyMillis` (`1,000` = 1.000). Java `long`, Dart/Drift `int`, BSON `Int64`. |
| **#5** | Compliance dates | `documents` carries both `supplyDate` and `invoiceDate`. `business_profiles.supplyDatePrintMode` (`IF_DIFFERENT` \| `SHOW_ALWAYS` \| `NEVER`) with nullable per-document `supplyDatePrintModeOverride`. |
| **#6** | Share-lock | In `CLOUD_SYNC`, `GST_INVOICE` and `NON_GST_BILL` stay `PENDING_NUMBER` (not shareable) until the server assigns a number. `QUOTATION` is shareable offline. |
| **#7** | Credit / Debit Notes | `CREDIT_NOTE` / `DEBIT_NOTE` are `docType` values from day one, linked via `referenceDocumentId`. |
| **#8** | Payments & audit | `payments` (append-only, soft-deleted on unlink) and `document_revisions` (immutable, compact `changedFields` diff, no `isDeleted`) are separate synced collections. |
| **#9** | Assets & scoping | Logos, signatures and receipts are local-only (AES-256 `.zip` backup). Every collection and index is scoped by `businessId`. `docNumberScope` is immutable: `GST:<UPPER_GSTIN>` or `BIZ:<businessId>`. |
| **#10** | GST extras | `shippingAddressSnapshot`, `isReverseCharge`, `isTaxInclusive`, `cessRateBps`, and `gstRegistrationType` (`REGULAR` \| `COMPOSITION` \| `UNREGISTERED`) with a snapshot on `documents`. |
| **M1** | Odd-paisa CGST/SGST split | Symmetric half-rate: `cgst = sgst = roundDivHalfUp(taxablePaise * gstRateBps, 20_000L)`. IGST uses divisor `10_000L`. |
| **M2** | Unit-rate precision | `rateMillis` (`1,000` = ₹1.000) on `products.unitPriceMillis` and `lineItems[].rateMillis`. `grossPaise = roundDivHalfUp(Math.multiplyExact(qtyMillis, rateMillis), 10_000L)`. |
| **O1** | Tombstone retention | 90 days. Nullable BSON `Date` `tombstoneExpiresAt` with TTL index; pull cursors older than 90 days get `409 SYNC_RESET_REQUIRED`. |
| **O2** | GSTIN provider | `GstinLookupPort` interface; mock adapter selected by `billing.gstin.provider=mock`. |
| **O3** | Package & hosting | `com.sbdev.billing`. Render Free (Singapore) + MongoDB Atlas Free in **AWS `ap-southeast-1` (Singapore)** — provisioned, cluster `khata-vault-cluster`, database `khatavault`. |

---

## 2. Four-State Post-Save Edit Policy

| State | Condition | Allowed |
| :--- | :--- | :--- |
| **1. Draft** | `numberStatus` is `DRAFT` or `PENDING_NUMBER` | Free edit or delete. No serial gap is created. |
| **2. Final, untouched** | `FINAL`, `isShared == false`, no linked payments | Editable, including dates. Moving `invoiceDate` before the previous serial's date gives a soft warning (`EARLIER_THAN_PREV_SERIAL`). `docNumber` is locked in `CLOUD_SYNC`. |
| **3. Final, sent or paid** | `FINAL` and (`isShared == true` or a payment is linked) | Blocked by default. Allowed only when `business_profiles.allowSentInvoiceEdit == true`, with a mandatory reason. Writes a `document_revisions` diff, increments `revisionNumber`, and the PDF is stamped *"Revised"*. |
| **4. Period locked** | `invoiceDate <= business.periodLockedUntil` | Read-only (`409 PERIOD_LOCKED`). Correct with a Credit/Debit Note, or the owner explicitly unlocks the period. |

`CANCELLED` documents keep their `docNumber` (no reuse) and get a revision entry.

---

## 3. `supplyDate` / `invoiceDate` Rules

- **`supplyDate`** — date goods were removed or services delivered. Always set.
- **`invoiceDate`** — Rule 46(c)/49(c) date of issue. Nullable while `DRAFT` / `PENDING_NUMBER`; set at finalization.
- **`dateMismatchFlag`** — `true` whenever `supplyDate != invoiceDate`, independent of print mode.
- **Printing** — the effective mode is `supplyDatePrintModeOverride ?? business.supplyDatePrintMode`:
  - `IF_DIFFERENT`: print supply date only when it differs from invoice date.
  - `SHOW_ALWAYS`: always print it.
  - `NEVER`: never print it.
- **Warning codes** set during finalization (`warningCode`):
  - `SUPPLY_DATE_DIFFERS` — the dates differ.
  - `EARLIER_THAN_PREV_SERIAL` — `invoiceDate` is before the previous serial's `invoiceDate` in the same series.
  - `CROSS_MONTH_GOODS` — goods supplied in an earlier calendar month than the invoice month.
- **Financial year** — Indian FY, April 1 – March 31, encoded as `fyCode` (e.g. `"26-27"`).

---

## 4. Calculation Algorithm (decided 2026-12-20, mirror exactly in Dart)

Reference implementation: `common/GstCalculator.java` + `common/MoneyMath.java`; tests in `GstCalculatorTest`.

1. **Rounding** is half-up, away from zero, on scaled integers only (`roundDivHalfUp`). Products use `Math.multiplyExact`, falling back to `BigInteger` on overflow.
2. **Gross** (M2): `round(qtyMillis * rateMillis / 10_000)`.
3. **Line discount**: `NONE` = 0 (value must be 0) · `FLAT` = `discountValue` paise (0..gross) · `PERCENT` = `round(gross * bps / 10_000)` (0..10 000 bps). `net = gross - lineDiscount`.
4. **Tax-inclusive** lines: `base = round(net * 10_000 / (10_000 + gstRateBps + cessRateBps))`; otherwise `base = net`. Tax is then computed forward from the taxable value, so `lineTotal` may differ from the entered inclusive price by a paisa; invoice round-off absorbs it.
5. **Invoice discount — pre-tax, pro-rata.** `invoiceDiscountPaise` (≤ subtotal) is split across lines in proportion to `base` with the **largest-remainder method** (ties → lower line index; zero-base lines get 0). `taxableValuePaise = base - share`. It always reduces the pre-tax value, including for tax-inclusive documents.
6. **Tax** on `taxableValuePaise`: intra-state `cgst = sgst = round(taxable * gstRateBps / 20_000)` (M1); inter-state `igst = round(taxable * gstRateBps / 10_000)`; `cess = round(taxable * cessRateBps / 10_000)`.
7. `lineTotal = taxable + cgst + sgst + igst + cess`.
8. **Additional charges — post-tax, untaxed.** Added after tax with no GST. A taxable charge (e.g. freight, SAC 9965) must be entered as a normal line item.
9. **Totals**: `subtotal = Σ base` (before invoice discount) · `taxableTotal = subtotal - invoiceDiscount` · `preRound = taxableTotal + Σ tax + additionalCharges`.
10. **Round-off** (when enabled): `grandTotal = nearest rupee of preRound` (50 paise rounds up); `roundOff = grandTotal - preRound` (may be negative).
11. **Reverse charge**: tax is still computed and shown; `buyerPayable = grandTotal - (cgst + sgst + igst + cess)`. Otherwise `buyerPayable = grandTotal`.
12. **HSN summary**: grouped by `(hsnSac, gstRateBps)` in order of first appearance.

Input limits: `qtyMillis > 0`, `rateMillis ≥ 0`, `gstRateBps` 0..10 000, `cessRateBps` 0..50 000, at least one line.

> **Note:** the sample GSTINs in `mongodb-drift-schema-specification.md` (`24AAAAA0000A1Z5`, `24BBBBB0000B1Z2`) fail the mod-36 check digit. Valid equivalents: `24AAAAA0000A1Z8`, `24BBBBB0000B1ZZ`.

---

## 5. Invoice Numbering (Rule 46(b) / 49(b))

- Prefix: uppercase letters, digits, `-` and `/` only. Spaces, `_` and `#` are rejected (`422 INVALID_RULE_46_PREFIX`).
- Formatted number is at most **16 characters** for `GST_INVOICE`, `NON_GST_BILL` (registered, incl. `COMPOSITION`), `CREDIT_NOTE`, `DEBIT_NOTE`. Other series (`QUOTATION`, unregistered `NON_GST_BILL`) have a 32-character sanity cap.
- Format: `PREFIX + sep + fyCode + sep + zero-padded seq` (e.g. `GST/26-27/0051`); padding 1..10. A series is rejected at creation if its longest padded number would exceed the limit, and each number is re-checked at finalization (a sequence can outgrow its padding).
- Unique per `(userId, docNumberScope, seriesType, fyCode, prefix)` — trade names sharing one GSTIN cannot reuse a prefix within an FY (`409 DUPLICATE_SERIES_PREFIX`).
- Numbers are allocated only by `POST /api/v1/documents/finalize`, inside a MongoDB transaction with atomic `$inc` on `series_counters.currentSeq`, so serials stay consecutive and gap-free.
