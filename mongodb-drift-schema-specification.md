# MongoDB & Drift Schema Specification (`com.sbdev.billing`)

**Last Updated:** December 17, 2026\
**Backend Stack:** Java 21 · Spring Boot `4.2.0` · MongoDB Atlas Free (M0, MongoDB 8.0 3-node replica set)\
**Mobile Stack:** Flutter · Drift (SQLite + FTS5)

---

## 1. Locked Baseline & Architecture Decisions

| ID | Area | Locked Specification |
| :--- | :--- | :--- |
| **#1** | Backend language | **Java 21** (virtual threads enabled, `record` DTOs) |
| **#2** | Spring Boot stack | **Spring Boot `4.2.0`** (`spring-boot-starter-webmvc`, `spring.mongodb.uri`, `firebase-admin:9.12.0`, `springdoc-openapi-starter-webmvc-ui:3.3.0`) |
| **#3** | Device push ID | **`fcmFid`** (Firebase Installation ID in `user_devices`; stale IDs cleared on send failure) |
| **#4** | Numeric types | **Scaled 64-bit integers** (`long`/`Long` Java, `int` Dart/Drift, BSON `Int64`): `*Paise` (`100` = ₹1.00), `*Bps` (`100` = 1.00%), `qtyMillis` (`1,000` = 1.000) |
| **#5** | Compliance dates | Split **`supplyDate` + `invoiceDate`** on `documents`; **`supplyDatePrintMode`** (`IF_DIFFERENT` \| `SHOW_ALWAYS` \| `NEVER`) on `business_profiles` + nullable `supplyDatePrintModeOverride` |
| **#6** | Share-lock (`PENDING_NUMBER`) | **`GST_INVOICE` + `NON_GST_BILL`** in `CLOUD_SYNC` mode (`QUOTATION` stays shareable offline) |
| **#7** | Credit / Debit Notes | Include `CREDIT_NOTE` / `DEBIT_NOTE` in `docType` + `referenceDocumentId` from day one |
| **#8** | Payments & Audit | Separate append-only synced **`payments`** and **`document_revisions`** (compact `changedFields` diff; no `isDeleted` on revisions) |
| **#9** | Assets & Scoping | Local-only logos, signatures & receipts (AES-256 `.zip` backup); **`businessId`** on every collection/index + immutable **`docNumberScope`** (`GST:<UPPER_GSTIN>` or `BIZ:<businessId>`) |
| **#10** | GST extras | `shippingAddressSnapshot`, `isReverseCharge`, `isTaxInclusive`, `cessRateBps`, plus **`gstRegistrationType`** (`REGULAR` \| `COMPOSITION` \| `UNREGISTERED`) + snapshot on `documents` |
| **M1** | Odd-paisa CGST/SGST split | **Symmetric Half-Rate** (`roundDivHalfUp(taxablePaise * gstRateBps, 20_000L)`, `CGST == SGST`) |
| **M2** | Unit-rate precision | **`rateMillis`** (scale `1,000` = ₹1.000) on `products.unitPriceMillis` and `documents.lineItems[].rateMillis`; `grossPaise = roundDivHalfUp(Math.multiplyExact(qtyMillis, rateMillis), 10_000L)` |
| **O1** | Tombstone retention | **90 days** via nullable `tombstoneExpiresAt` BSON `Date` TTL + `409 SYNC_RESET_REQUIRED` for cursors older than 90 days |
| **O2** | GSTIN provider | **`GstinLookupPort`** interface + mock adapter behind feature property (`billing.gstin.provider=mock`) |
| **O3** | Package & hosting | **`com.sbdev.billing`**, Render Free (Singapore) + MongoDB Atlas Free (`ap-southeast-1` Singapore, if Free-tier eligible in UI) |

### 4-State Post-Save Edit Policy

1. **`DRAFT` / `PENDING_NUMBER`** (not yet finalized/shared): Free edit or delete with zero serial gap.
2. **`FINAL` — Unshared & Unpaid:** Editable (including date with soft warning if moved before previous serial's date); `docNumber` is locked in `CLOUD_SYNC`.
3. **`FINAL` — Shared or Payment Linked:** Blocked by default; requires owner override toggle (`allowSentInvoiceEdit == true`) + mandatory reason + `document_revisions` diff (stamps *"Revised"* on PDF).
4. **`PERIOD_LOCKED`** (`invoiceDate <= business.periodLockedUntil`): Read-only; use Credit/Debit Note or explicit owner unlock.

---

## 2. MongoDB Atlas Free (M0) Schema

**Atlas Free Guardrails:**

* **512 MB** uncompressed storage (data + indexes combined), **32 MB** sort memory, **\~100 ops/sec**.
* All primary keys (except `users`, `user_devices`, and `gstin_cache`) are **UUIDv7 stored as plain `String`**.
* **Shared Sync & Soft-Delete Envelope** (present on mutable synced collections):
  * `userId` (`String`, Firebase UID)
  * `businessId` (`String`, UUIDv7)
  * `clientUpdatedAt` (`Long`, UTC epoch ms)
  * `serverUpdatedAt` (`Long`, UTC epoch ms — stamped authoritatively by server)
  * `isDeleted` (`Boolean`)
  * `deletedAt` (`Long`, nullable UTC epoch ms)
  * `tombstoneExpiresAt` (`Date`, BSON `Date`, **null/unset when active**, set to `now + 90 days` only when `isDeleted == true`)

### 2.1 `users` (Account & Mode State)

```json
{
  "_id": "<firebaseUid>",
  "email": "owner@example.com",
  "storageMode": "CLOUD_SYNC",          // "LOCAL_VAULT" | "CLOUD_SYNC"
  "activeDeviceId": null,               // Set only in LOCAL_VAULT mode
  "syncEpoch": 1,                       // Bumped on /sync/purge
  "modeUpdatedAt": 1765957000000,
  "purgedAt": null,
  "createdAt": 1765950000000
}
```

* **Indexes:** `_id` only.

### 2.2 `user_devices` (Single-Device Lock & Push Routing)

```json
{
  "_id": "<firebaseUid>:<deviceId>",    // Composite ID prevents duplicates with zero extra index
  "userId": "<firebaseUid>",
  "deviceId": "inst_9f2a4c...",         // Keystore/Keychain UUID via X-Device-Id header
  "deviceName": "Pixel 8",
  "platform": "ANDROID",                // "ANDROID" | "IOS"
  "fcmFid": "<firebase_installation_id_or_null>",
  "status": "ACTIVE",                   // "ACTIVE" | "REVOKED"
  "revokedReason": null,                // "MODE_SWITCH_TO_LOCAL" | "MOVED_TO_NEW_DEVICE" | "USER_LOGOUT"
  "lastSeenAt": 1765957000000,
  "createdAt": 1765950000000
}
```

* **Indexes:** `{ userId: 1, status: 1 }`

### 2.3 `business_profiles`

```json
{
  "_id": "<uuidv7>",
  "userId": "<firebaseUid>",
  "businessId": "<same_as__id>",
  "name": "Apex Traders",
  "legalName": "Apex Traders Pvt Ltd",
  "gstin": "24AAAAA0000A1Z5",           // null when UNREGISTERED
  "gstRegistrationType": "REGULAR",     // "REGULAR" | "COMPOSITION" | "UNREGISTERED"
  "stateCode": "24",
  "phone": "+9198XXXXXXXX",
  "email": "billing@apextraders.in",
  "address": { "line1": "...", "line2": null, "city": "Ahmedabad", "state": "Gujarat", "stateCode": "24", "pincode": "380001" },
  "bankDetails": { "bankName": "...", "accountNo": "...", "ifsc": "...", "branch": "..." },
  "upiId": "apextraders@okaxis",
  "defaultTerms": "Payment due within 15 days.",
  "supplyDatePrintMode": "IF_DIFFERENT",// "IF_DIFFERENT" | "SHOW_ALWAYS" | "NEVER"
  "periodLockedUntil": null,            // Nullable ISO date "YYYY-MM-DD"
  "allowSentInvoiceEdit": false,        // 4-state owner override toggle
  "clientUpdatedAt": 1765957000000,
  "serverUpdatedAt": 1765957000200,
  "isDeleted": false,
  "deletedAt": null,
  "tombstoneExpiresAt": null
}
```

* **Indexes:** `{ userId: 1, serverUpdatedAt: 1 }` · TTL `{ tombstoneExpiresAt: 1 }` (`expireAfterSeconds: 0`)
* **Local-only fields (never sent to MongoDB):** `logoPath`, `signaturePath`.

### 2.4 `series_counters` (Rule 46(b)/49(b) Atomic Numbering)

```json
{
  "_id": "<uuidv7>",
  "userId": "<firebaseUid>",
  "businessId": "<businessUuidv7>",
  "docNumberScope": "GST:24AAAAA0000A1Z5", // Immutable: "GST:<UPPER_GSTIN>" | "BIZ:<businessId>"
  "seriesType": "GST_INVOICE",             // "GST_INVOICE" | "NON_GST_BILL" | "QUOTATION" | "CREDIT_NOTE" | "DEBIT_NOTE"
  "label": "Main Tax Invoice",
  "prefix": "GST",                         // Validated & stored UPPERCASE; letters/digits/-//
  "separator": "/",                        // "/" | "-"
  "fyCode": "26-27",                       // Indian FY (April–March)
  "padding": 4,                            // Total formatted length <= 16 for GST/BOS/CN/DN
  "currentSeq": 51,                        // Incremented atomically inside Mongo transaction
  "autoResetOnFy": true,
  "isDefault": true,
  "clientUpdatedAt": 1765957000000,
  "serverUpdatedAt": 1765957000200,
  "isDeleted": false,
  "deletedAt": null,
  "tombstoneExpiresAt": null
}
```

* **Indexes:**
  * `{ userId: 1, docNumberScope: 1, seriesType: 1, fyCode: 1, prefix: 1 }` (**unique** — prevents prefix reuse across trade names sharing one GSTIN within an FY)
  * `{ userId: 1, serverUpdatedAt: 1 }`
  * TTL `{ tombstoneExpiresAt: 1 }` (`expireAfterSeconds: 0`)

### 2.5 `documents` (Unified Billing Ledger)

```json
{
  "_id": "<uuidv7>",
  "userId": "<firebaseUid>",
  "businessId": "<businessUuidv7>",
  "docNumberScope": "GST:24AAAAA0000A1Z5", // Immutable snapshot from series/business
  "docType": "GST_INVOICE",                // "GST_INVOICE" | "NON_GST_BILL" | "QUOTATION" | "CREDIT_NOTE" | "DEBIT_NOTE"
  "seriesId": "<seriesUuidv7>",
  "fyCode": "26-27",

  "numberStatus": "FINAL",                 // "DRAFT" | "PENDING_NUMBER" | "FINAL" | "CANCELLED"
  "tempRef": "TMP-0001",                   // Kept for offline traceability; null if created online
  "docNumber": "GST/26-27/0051",           // null while DRAFT or PENDING_NUMBER
  "docNumberUpper": "GST/26-27/0051",      // Normalized uppercase for partial unique index
  "seqNumber": 51,                         // null until finalized

  "supplyDate": "2026-12-17",              // ISO date of goods removal / service delivery
  "invoiceDate": "2026-12-19",             // Rule 46(c)/49(c) Date of Issue (nullable while DRAFT/PENDING_NUMBER)
  "dueDate": "2027-01-03",                 // Valid-until date for QUOTATION
  "supplyDatePrintModeOverride": null,     // null (inherit) | "IF_DIFFERENT" | "SHOW_ALWAYS" | "NEVER"
  "dateMismatchFlag": true,                // Independent of print mode
  "warningCode": "SUPPLY_DATE_DIFFERS",    // null | "SUPPLY_DATE_DIFFERS" | "EARLIER_THAN_PREV_SERIAL" | "CROSS_MONTH_GOODS"

  "quoteStatus": null,                     // null | "DRAFT" | "SENT" | "ACCEPTED" | "CONVERTED" | "EXPIRED"
  "referenceDocumentId": null,             // Quote -> Invoice OR Credit/Debit Note -> Original Invoice
  "isShared": false,
  "revisionNumber": 0,                     // Incremented on post-FINAL owner edit
  "cancelReason": null,

  "paymentStatus": "UNPAID",               // "UNPAID" | "PARTIALLY_PAID" | "PAID" | "OVERDUE"
  "paidAmountPaise": 0,                    // Derived cache recomputed from payments
  "balanceDuePaise": 17700,                // Derived cache: buyerPayablePaise - paidAmountPaise

  "gstRegistrationTypeSnapshot": "REGULAR",// "REGULAR" | "COMPOSITION" | "UNREGISTERED"
  "placeOfSupplyCode": "24",
  "isInterState": false,
  "isReverseCharge": false,
  "isTaxInclusive": false,
  "isPeriodLocked": false,

  "customerId": "<customerUuidv7>",
  "customerSnapshot": {
    "name": "Rajesh Traders",
    "legalName": "Rajesh Traders LLP",
    "phone": "+9198XXXXXXXX",
    "gstin": "24BBBBB0000B1Z2",
    "stateCode": "24",
    "billingAddress": { "line1": "...", "line2": null, "city": "Rajkot", "state": "Gujarat", "stateCode": "24", "pincode": "360001" }
  },
  "shippingAddressSnapshot": null,         // Same address structure (includes stateCode) when ship-to != bill-to
  "lineItems": [
    {
      "productId": "<productUuidv7>",
      "name": "Copper Pipe",
      "hsnSac": "7411",
      "unit": "PCS",
      "qtyMillis": 1500,                   // 1.500 units
      "rateMillis": 100000,                // ₹100.000 (scale 1,000 = ₹1.000)
      "discountType": "NONE",              // "NONE" | "FLAT" | "PERCENT"
      "discountValue": 0,                  // paise if FLAT, bps if PERCENT
      "taxableValuePaise": 15000,
      "gstRateBps": 1800,                  // 0 for NON_GST_BILL
      "cgstPaise": 1350,
      "sgstPaise": 1350,
      "igstPaise": 0,
      "cessRateBps": 0,
      "cessPaise": 0,
      "lineTotalPaise": 17700              // taxable + cgst + sgst + igst + cess
    }
  ],
  "totals": {
    "subtotalPaise": 15000,
    "invoiceDiscountPaise": 0,
    "additionalChargesPaise": 0,
    "taxableTotalPaise": 15000,
    "cgstTotalPaise": 1350,
    "sgstTotalPaise": 1350,
    "igstTotalPaise": 0,
    "cessTotalPaise": 0,
    "roundOffPaise": 0,
    "grandTotalPaise": 17700,              // Invoice value including tax
    "buyerPayablePaise": 17700             // Excludes GST when isReverseCharge == true
  },
  "notes": null,
  "terms": null,
  "finalizedAt": 1766120000000,            // null until FINAL
  "clientUpdatedAt": 1766120000000,
  "serverUpdatedAt": 1766120000512,
  "isDeleted": false,
  "deletedAt": null,
  "tombstoneExpiresAt": null
}
```

* **Indexes:**
  * `{ userId: 1, serverUpdatedAt: 1 }`
  * `{ userId: 1, docNumberScope: 1, fyCode: 1, docNumberUpper: 1 }` (**partial unique** with `partialFilterExpression: { docNumberUpper: { $type: "string" } }`)
  * `{ userId: 1, businessId: 1, docType: 1, invoiceDate: -1 }`
  * TTL `{ tombstoneExpiresAt: 1 }` (`expireAfterSeconds: 0`)

### 2.6 `payments` (Append-Only; Soft-Deleted on Unlink)

```json
{
  "_id": "<uuidv7>",
  "userId": "<firebaseUid>",
  "businessId": "<businessUuidv7>",
  "documentId": "<docUuidv7>",
  "amountPaise": 50000,
  "paymentMode": "UPI",                    // "UPI" | "CASH" | "BANK_TRANSFER" | "CHEQUE" | "CARD"
  "referenceNote": "UTR123456",
  "paidAt": "2026-12-19",
  "clientUpdatedAt": 1766125000000,
  "serverUpdatedAt": 1766125000100,
  "isDeleted": false,
  "deletedAt": null,
  "tombstoneExpiresAt": null
}
```

* **Indexes:** `{ userId: 1, serverUpdatedAt: 1 }` · `{ userId: 1, documentId: 1 }` · TTL `{ tombstoneExpiresAt: 1 }` (`expireAfterSeconds: 0`)

### 2.7 `document_revisions` (Strictly Immutable Audit Trail)

```json
{
  "_id": "<uuidv7>",
  "userId": "<firebaseUid>",
  "businessId": "<businessUuidv7>",
  "documentId": "<docUuidv7>",
  "revisionNumber": 1,
  "editedByDeviceId": "inst_9f2a4c...",
  "reason": "Corrected delivery address",
  "changedFields": {                       // Compact field diff only (saves M0 512 MB)
    "invoiceDate": { "old": "2026-12-17", "new": "2026-12-19" }
  },
  "serverUpdatedAt": 1766126000000
}
```

* **Indexes:** `{ userId: 1, documentId: 1, revisionNumber: 1 }` (**unique**) · `{ userId: 1, serverUpdatedAt: 1 }`
* *No `isDeleted` or `tombstoneExpiresAt` — revisions are never deleted individually (only wiped on `/sync/purge`).*

### 2.8 `expenses`

```json
{
  "_id": "<uuidv7>",
  "userId": "<firebaseUid>",
  "businessId": "<businessUuidv7>",
  "category": "UTILITIES",                 // "RENT" | "INVENTORY" | "TRAVEL" | "SALARY" | "UTILITIES" | "OTHER"
  "title": "Electricity Bill",
  "amountPaise": 240000,
  "paymentMode": "UPI",
  "expenseDate": "2026-12-15",
  "vendorName": "Torrent Power",
  "notes": null,
  "clientUpdatedAt": 1765957000000,
  "serverUpdatedAt": 1765957000100,
  "isDeleted": false,
  "deletedAt": null,
  "tombstoneExpiresAt": null
}
```

* **Indexes:** `{ userId: 1, serverUpdatedAt: 1 }` · TTL `{ tombstoneExpiresAt: 1 }` (`expireAfterSeconds: 0`)
* **Local-only field:** `receiptPath`.

### 2.9 `customers`

```json
{
  "_id": "<uuidv7>",
  "userId": "<firebaseUid>",
  "businessId": "<businessUuidv7>",
  "name": "Rajesh Traders",
  "legalName": "Rajesh Traders LLP",
  "phone": "+9198XXXXXXXX",
  "email": null,
  "gstin": "24BBBBB0000B1Z2",
  "stateCode": "24",
  "billingAddress": { "line1": "...", "line2": null, "city": "Rajkot", "state": "Gujarat", "stateCode": "24", "pincode": "360001" },
  "shippingAddress": null,
  "clientUpdatedAt": 1765957000000,
  "serverUpdatedAt": 1765957000100,
  "isDeleted": false,
  "deletedAt": null,
  "tombstoneExpiresAt": null
}
```

* **Indexes:** `{ userId: 1, serverUpdatedAt: 1 }` · TTL `{ tombstoneExpiresAt: 1 }` (`expireAfterSeconds: 0`)

### 2.10 `products`

```json
{
  "_id": "<uuidv7>",
  "userId": "<firebaseUid>",
  "businessId": "<businessUuidv7>",
  "name": "Copper Pipe",
  "type": "GOODS",                         // "GOODS" | "SERVICES"
  "hsnSac": "7411",
  "unit": "PCS",
  "unitPriceMillis": 100000,               // ₹100.000 (scale 1,000 = ₹1.000)
  "defaultGstRateBps": 1800,
  "defaultCessRateBps": 0,
  "clientUpdatedAt": 1765957000000,
  "serverUpdatedAt": 1765957000100,
  "isDeleted": false,
  "deletedAt": null,
  "tombstoneExpiresAt": null
}
```

* **Indexes:** `{ userId: 1, serverUpdatedAt: 1 }` · TTL `{ tombstoneExpiresAt: 1 }` (`expireAfterSeconds: 0`)

### 2.11 `gstin_cache` (Global Shared Cache)

```json
{
  "_id": "24AAAAA0000A1Z5",                // Normalized uppercase 15-char GSTIN
  "legalName": "Apex Traders Pvt Ltd",
  "tradeName": "Apex Traders",
  "stateCode": "24",
  "status": "Active",
  "taxpayerType": "Regular",
  "address": { "line1": "...", "line2": null, "city": "Ahmedabad", "state": "Gujarat", "stateCode": "24", "pincode": "380001" },
  "cachedAt": "2026-12-17T07:45:00Z"       // BSON Date (required for TTL)
}
```

* **Indexes:** TTL `{ cachedAt: 1 }` (`expireAfterSeconds: 7776000` — 90 days)

---

## 3. Flutter Drift (SQLite + FTS5) Schema

**SQLite Conventions:**

* Booleans stored as `INTEGER` (`0` / `1`), ISO dates as `TEXT` (`'YYYY-MM-DD'`), epoch ms as `INTEGER`, nested snapshots/addresses as JSON `TEXT`.
* **`sync_status` (`INTEGER`):** `0 = LOCAL_ONLY`, `1 = PENDING_UPLOAD`, `2 = SYNCED`.
* **Avoid strict SQLite `FOREIGN KEY` constraints across synced parent/child tables** (`documents` ↔ `payments`, `document_revisions`) because paginated `/sync/pull` batches can deliver a child before its parent arrives.
* **Outbox strategy:** Query `sync_status = 1` for `/sync/push` and `number_status = 'PENDING_NUMBER'` ordered by `created_at ASC` for `/documents/finalize`.
* **Pull overlap:** Request `/sync/pull?since=(last_sync_cursor - 5000)` and upsert by `id` inside a Drift transaction.

| Drift Table | Columns (Snake Case Mirrors MongoDB) | Local-Only Extra Columns | Key SQLite Indexes |
| :--- | :--- | :--- | :--- |
| **`local_meta`** *(singleton `id = 1`)* | `user_id` (`TEXT?`), `active_business_id` (`TEXT?`), `device_id` (`TEXT`), `storage_mode` (`TEXT`), `sync_epoch` (`INT`), `last_sync_cursor` (`INT`), `guest_invoice_count` (`INT`), `is_device_revoked` (`INT`) | All local state | PK: `id` |
| **`business_profiles`** | `id` (PK), `name`, `legal_name`, `gstin?`, `gst_registration_type`, `state_code`, `phone?`, `email?`, `address_json`, `bank_details_json?`, `upi_id?`, `default_terms?`, `supply_date_print_mode`, `period_locked_until?`, `allow_sent_invoice_edit`, `client_updated_at`, `server_updated_at?`, `is_deleted`, `deleted_at?` | `logo_path?`, `signature_path?`, `sync_status` | `(sync_status)`, `(is_deleted)` |
| **`series_counters`** | `id` (PK), `business_id`, `doc_number_scope`, `series_type`, `label`, `prefix`, `separator`, `fy_code`, `padding`, `current_seq`, `auto_reset_on_fy`, `is_default`, `client_updated_at`, `server_updated_at?`, `is_deleted`, `deleted_at?` | `local_temp_seq`, `sync_status` | UNIQUE `(doc_number_scope, series_type, fy_code, prefix)`, `(business_id, is_deleted)` |
| **`documents`** | `id` (PK), `business_id`, `doc_number_scope`, `doc_type`, `series_id`, `fy_code`, `number_status`, `temp_ref?`, `doc_number?`, `doc_number_upper?`, `seq_number?`, `supply_date`, `invoice_date?`, `due_date?`, `supply_date_print_mode_override?`, `date_mismatch_flag`, `warning_code?`, `quote_status?`, `reference_document_id?`, `is_shared`, `revision_number`, `cancel_reason?`, `payment_status`, `paid_amount_paise`, `balance_due_paise`, `gst_registration_type_snapshot`, `place_of_supply_code`, `is_inter_state`, `is_reverse_charge`, `is_tax_inclusive`, `is_period_locked`, `customer_id?`, `customer_snapshot_json`, `shipping_address_json?`, `line_items_json`, `totals_json`, `notes?`, `terms?`, `created_at`, `finalized_at?`, `client_updated_at`, `server_updated_at?`, `is_deleted`, `deleted_at?` | `local_review_flag` (`0`/`1`), `sync_status` | PARTIAL UNIQUE `(doc_number_scope, fy_code, doc_number_upper) WHERE doc_number_upper IS NOT NULL`, `(business_id, doc_type, invoice_date DESC)`, `(number_status, created_at ASC)`, `(local_review_flag)`, `(sync_status)` |
| **`payments`** | `id` (PK), `business_id`, `document_id`, `amount_paise`, `payment_mode`, `reference_note?`, `paid_at`, `client_updated_at`, `server_updated_at?`, `is_deleted`, `deleted_at?` | `sync_status` | `(document_id, is_deleted)`, `(sync_status)` |
| **`document_revisions`** | `id` (PK), `business_id`, `document_id`, `revision_number`, `edited_by_device_id`, `reason`, `changed_fields_json`, `server_updated_at?` | `created_at`, `sync_status` | UNIQUE `(document_id, revision_number)`, `(sync_status)` |
| **`expenses`** | `id` (PK), `business_id`, `category`, `title`, `amount_paise`, `payment_mode`, `expense_date`, `vendor_name?`, `notes?`, `client_updated_at`, `server_updated_at?`, `is_deleted`, `deleted_at?` | `receipt_path?`, `sync_status` | `(business_id, expense_date DESC)`, `(sync_status)` |
| **`customers`** | `id` (PK), `business_id`, `name`, `legal_name?`, `phone?`, `email?`, `gstin?`, `state_code?`, `billing_address_json`, `shipping_address_json?`, `client_updated_at`, `server_updated_at?`, `is_deleted`, `deleted_at?` | `sync_status` | `(business_id, name)`, `(sync_status)` |
| **`products`** | `id` (PK), `business_id`, `name`, `type`, `hsn_sac?`, `unit`, `unit_price_millis`, `default_gst_rate_bps`, `default_cess_rate_bps`, `client_updated_at`, `server_updated_at?`, `is_deleted`, `deleted_at?` | `sync_status` | `(business_id, name)`, `(sync_status)` |
| **`hsn_sac_fts`** *(Virtual)* | Defined in `.drift` SQL file (not Dart DSL); bundled read-only lookup seeded from app assets | Not synced | FTS5 internal index |

```sql
-- lib/core/database/hsn_sac.drift
CREATE VIRTUAL TABLE hsn_sac_fts USING fts5(
    code,
    description,
    type
);
```

---

## 4. REST API Contract & Error Codes

### Required Headers

* **Authenticated routes:** `Authorization: Bearer <firebase_id_token>`, `X-Device-Id: <uuid>`
* **Sync & finalize routes:** also `X-Sync-Epoch: <int>`

### Endpoints

| Method & Path | Purpose |
| :--- | :--- |
| `GET /api/v1/health/live` · `GET /api/v1/health/ready` | Liveness & Mongo readiness probes (unauthenticated) |
| `POST /api/v1/session/register` | Register/update device (`fcmFid`, `deviceName`, `platform`); blocks 2nd device in `LOCAL_VAULT` (`409 DEVICE_LIMIT_REACHED`) |
| `POST /api/v1/session/mode` | Switch `LOCAL_VAULT ↔ CLOUD_SYNC`; revokes other devices, evicts cache, sends silent FCM `DEVICE_REVOKED`, optionally purges cloud data |
| `POST /api/v1/session/takeover` | Transfer `LOCAL_VAULT` ownership to current device and revoke old device |
| `POST /api/v1/session/logout` | Mark current device `REVOKED` (`USER_LOGOUT`), clear `fcmFid`, evict cache |
| `POST /api/v1/sync/push` | Batch upsert (max 150 items/request); rejects `FINAL` creation bypassing `/documents/finalize` |
| `GET /api/v1/sync/pull?since={epochMs}&limit=200` | Delta pull across collections incl. tombstones & `document_revisions` + `nextCursor` + `hasMore` |
| `DELETE /api/v1/sync/purge` | Wipe all user business data, bump `syncEpoch`, set `purgedAt`, return new `syncEpoch` |
| `POST /api/v1/documents/finalize` | Transactional, idempotent batch allocation of consecutive `docNumber` for `PENDING_NUMBER` bills |
| `POST /api/v1/documents/{id}/cancel` | Transition `FINAL` doc to `CANCELLED` (retaining `docNumber`), write revision entry |
| `PATCH /api/v1/documents/{id}/final` | Owner-gated edit of a `FINAL` doc under the 4-state rule (mandatory reason + `document_revisions` diff) |
| `GET /api/v1/gstin/{gstin}` | Checksum validation → `gstin_cache` → rate-limited `GstinLookupPort` |

### RFC 9457 `ProblemDetail` Error Codes

* `401 DEVICE_REVOKED`
* `409 DEVICE_LIMIT_REACHED`
* `409 SYNC_RESET_REQUIRED`
* `409 PERIOD_LOCKED`
* `409 INVALID_STATE_TRANSITION`
* `409 DUPLICATE_SERIES_PREFIX`
* `422 INVALID_RULE_46_PREFIX`
* `422 INVALID_GSTIN`
* `422 CALCULATION_MISMATCH`
* `429 GSTIN_RATE_LIMITED`

---

## 5. Shared Calculation Test Vectors (Mirror in Java 21 & Dart)

1. `1.000 × ₹100.500 @ 18%` intra-state → `gross=10050`, `cgst=905`, `sgst=905`, `lineTotal=11860`; inter-state → `igst=1809`, `lineTotal=11859`
2. `100.000 × ₹1.005 @ 18%` intra-state → `gross=10050`, `cgst=905`, `sgst=905`
3. `10,000.000 × ₹0.425 @ 18%` intra-state → `gross=425000`, `cgst=38250`, `sgst=38250`, `lineTotal=501500`
4. `1.000 × ₹100.100 @ 5%` intra-state → `gross=10010`, `cgst=250`, `sgst=250`; inter-state → `igst=501`
5. `1.000 × ₹100.000 @ 0.25%` intra-state → `cgst=13`, `sgst=13` (half-up from `12.5`)
6. `1.000 × ₹100.000 @ 1.5%` intra-state → `cgst=75`, `sgst=75`
7. Tax-inclusive `1.000 × ₹118.000 @ 18%` intra-state → `taxable=10000`, `cgst=900`, `sgst=900`, `lineTotal=11800`
8. Reverse charge `isReverseCharge = true`, `1.000 × ₹100.000 @ 18%` → tax fields retained, `grandTotalPaise=11800`, `buyerPayablePaise=10000`