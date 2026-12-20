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

## 4. Invoice Numbering (Rule 46(b) / 49(b))

- Prefix: uppercase letters, digits, `-` and `/` only. Spaces, `_` and `#` are rejected (`422 INVALID_RULE_46_PREFIX`).
- Formatted number is at most **16 characters** for `GST_INVOICE`, `NON_GST_BILL` (registered), `CREDIT_NOTE`, `DEBIT_NOTE`.
- Unique per `(userId, docNumberScope, seriesType, fyCode, prefix)` — trade names sharing one GSTIN cannot reuse a prefix within an FY (`409 DUPLICATE_SERIES_PREFIX`).
- Numbers are allocated only by `POST /api/v1/documents/finalize`, inside a MongoDB transaction with atomic `$inc` on `series_counters.currentSeq`, so serials stay consecutive and gap-free.
