# Backend Implementation Plan & Progress Tracker (`billing-backend`)

**Package:** `com.sbdev.billing` · **Stack:** Java 21 · Spring Boot `4.2.0` · MongoDB Atlas Free (M0)\
**How to track:** Change `[ ]` to `[x]` when a step is completed, and update the Status column in the dashboard below.

---

## Progress Dashboard

| Phase | Name | Status | Steps Done | Completed Date |
| :--- | :--- | :--- | :--- | :--- |
| **Phase 0** | External Provisioning & Repo Charter | `DONE` | `5 / 5` | 2026-12-20 |
| **Phase 1** | Project Scaffold & Spring Boot `4.2.0` Config | `DONE` | `7 / 7` | 2026-12-20 |
| **Phase 2** | Domain Math, Validators & Standard Error Model | `DONE` | `9 / 9` | 2026-12-20 |
| **Phase 3** | MongoDB Entities, Transactions & Startup Indexes | `NOT STARTED` | `0 / 8` | — |
| **Phase 4** | Firebase Auth, Single-Device Guard & Mode Switching | `NOT STARTED` | `0 / 10` | — |
| **Phase 5** | 4-State Edit Policy, Finalization Transactions & Revisions | `NOT STARTED` | `0 / 7` | — |
| **Phase 6** | Bidirectional Delta Sync & Epoch/Purge Engine | `NOT STARTED` | `0 / 6` | — |
| **Phase 7** | GSTIN Lookup Port, Cache & Rate Limiting | `NOT STARTED` | `0 / 5` | — |
| **Phase 8** | OpenAPI Docs, Health Probes & Integration Tests | `NOT STARTED` | `0 / 6` | — |
| **Phase 9** | Containerization, CI/CD & Render Free Deployment | `NOT STARTED` | `0 / 4` | — |

---

## Phase 0 — External Provisioning & Repo Charter

* \[x\] **MongoDB Atlas Free (M0):** Create cluster (verify `ap-southeast-1` Singapore is Free-tier eligible; otherwise pick `ap-south-1` Mumbai), create DB user, copy SRV URI, allowlist Render/dev IPs.
* \[x\] **Firebase Project:** Enable Google Sign-In, Sign in with Apple (when iOS credentials are ready), and Cloud Messaging; generate service-account JSON for `firebase-admin`.
* \[x\] **`DECISIONS.md`:** Record the locked decision table (`#1`–`#10`, `M1`, `M2`, `O1`–`O3`), 4-state edit policy, and `supplyDate`/`invoiceDate` rules.
* \[x\] **`.env.example`:** Document `MONGODB_URI`, `FIREBASE_SERVICE_ACCOUNT_JSON` (or Base64-encoded JSON), `GSTIN_PROVIDER=mock`, `SPRING_PROFILES_ACTIVE=dev`, `CORS_ALLOWED_ORIGINS`.
* \[x\] **`README.md`:** Local JDK 21 prerequisites, `./gradlew bootRun` command, Swagger UI URL, and two-repo boundary overview.

---

## Phase 1 — Project Scaffold & Spring Boot `4.2.0` Config

* \[x\] **`settings.gradle.kts`:** Set root project name to `billing-backend`.
* \[x\] **`build.gradle.kts`:** Configure Java `21` toolchain, Spring Boot `4.2.0`, `io.spring.dependency-management`, Boot 4 modular starters (`spring-boot-starter-webmvc`, `spring-boot-starter-data-mongodb`, `spring-boot-starter-security`, `spring-boot-starter-validation`, `spring-boot-starter-cache`, `spring-boot-starter-restclient`, `spring-boot-starter-actuator`), BOM-managed `caffeine`, `firebase-admin:9.12.0`, `springdoc-openapi-starter-webmvc-ui:3.3.0`, and Boot 4 test starters (`spring-boot-starter-webmvc-test`, `spring-boot-starter-data-mongodb-test`).
* \[x\] **`src/main/java/com/sbdev/billing/BillingApplication.java`:** Standard `@SpringBootApplication` with `@EnableCaching` and `@ConfigurationPropertiesScan`.
* \[x\] **`src/main/resources/application.yml`:** Set `spring.threads.virtual.enabled: true`, `spring.mongodb.uri: ${MONGODB_URI}`, Caffeine cache spec (`maximumSize=10000,expireAfterWrite=5m`), `server.request.header.forwarded.strategy: framework`, `server.request.header.forwarded.use-prefix: true`, `springdoc` paths, actuator probes, and `billing.*` properties (`sync.max-push-batch: 150`, `sync.max-pull-limit: 200`, `sync.tombstone-retention-days: 90`, `gstin.provider: mock`, `gstin.daily-limit-per-user: 25`).
* \[x\] **`src/main/resources/application-dev.yml` & `application-prod.yml`:** Local debug logging vs. concise prod logging with `server.error.include-stacktrace: never`.
* \[x\] **`config/ClockConfig.java`:** Expose `Clock.systemUTC()` bean for deterministic time-based unit tests (90-day tombstone expiry, FY rollover, cross-month checks).
* \[x\] **`config/AppProperties.java`:** Immutable `@ConfigurationProperties(prefix = "billing")` Java `record`.

---

## Phase 2 — Domain Math, Validators & Standard Error Model

* \[x\] **`common/MoneyMath.java`:** Pure `roundDivHalfUp(long numerator, long denominator)`, `Math.multiplyExact` overflow guard (with `BigInteger` fallback), and `computeGrossPaise(long qtyMillis, long rateMillis)` dividing by `10_000L`.
* \[x\] **`common/GstCalculator.java`:** Pure line-item & document calculator using Symmetric Half-Rate (`20_000L` divisor for CGST/SGST, `10_000L` for IGST), discount handling (`NONE`/`FLAT`/`PERCENT`), `isTaxInclusive` back-calculation, `cessRateBps`, nearest-rupee invoice round-off, `isReverseCharge` (`buyerPayablePaise` excludes GST), and HSN summary aggregation.
* \[x\] **`common/Rule46Validator.java`:** Enforce uppercase letters, digits, `-`, `/` only; reject spaces/`_`/`#`; enforce formatted length ≤ 16 chars for `GST_INVOICE`, `NON_GST_BILL` (registered), `CREDIT_NOTE`, `DEBIT_NOTE`. Compute `docNumberScope`.
* \[x\] **`common/GstinChecksumValidator.java`:** Normalize uppercase, validate 15-char regex, extract 2-digit state code, verify base-36 mod-36 check digit.
* \[x\] **`common/FinancialYearUtil.java`:** Convert `LocalDate` to Indian FY code (`"26-27"` for Apr 1 – Mar 31) and compare `YearMonth` for `CROSS_MONTH_GOODS`.
* \[x\] **`common/UuidV7Generator.java`:** Time-ordered UUIDv7 string generator.
* \[x\] **`common/ErrorCode.java` & `common/ApiException.java`:** Map all RFC 9457 error codes to HTTP statuses + optional extra properties (`activeDeviceName`, `lastSeenAt`).
* \[x\] **`common/GlobalExceptionHandler.java`:** `@RestControllerAdvice` serializing `ApiException`, validation errors, and duplicate-key exceptions into RFC 9457 `ProblemDetail` with a consistent `code` field.
* \[x\] **`src/test/java/.../common/*Test.java`:** JUnit 5 tests covering all 8 shared calculation vectors, overflow edge cases, Rule 46 length boundaries (16 vs 17), GSTIN checksums, and FY rollover.

---

## Phase 3 — MongoDB Entities, Transactions & Startup Indexes

* \[ \] **`config/MongoConfig.java`:** Register `MongoTransactionManager` bean and retry constants for transient MongoDB transaction errors.
* \[ \] **`document/enums/*.java`:** `StorageMode`, `DevicePlatform`, `DeviceStatus`, `RevokedReason`, `GstRegistrationType`, `SupplyDatePrintMode`, `SeriesType`, `DocType`, `NumberStatus`, `QuoteStatus`, `PaymentStatus`, `PaymentMode`, `DiscountType`, `ProductType`, `ExpenseCategory`, `WarningCode`.
* \[ \] **`document/embedded/*.java`:** Immutable Java `record`s: `Address`, `BankDetails`, `CustomerSnapshot`, `LineItemSnapshot`, `DocumentTotals`, `FieldDiff`.
* \[ \] **`document/BaseSyncDocument.java`:** Abstract superclass with `userId`, `businessId`, `clientUpdatedAt`, `serverUpdatedAt`, `isDeleted`, `deletedAt`, `tombstoneExpiresAt` (`Instant`).
* \[ \] **`document/*.java`:** Exact `@Document` classes matching `mongodb-drift-schema-specification.md` (`UserEntity`, `UserDeviceEntity`, `BusinessProfileEntity`, `SeriesCounterEntity`, `BillingDocumentEntity`, `PaymentEntity`, `DocumentRevisionEntity`, `ExpenseEntity`, `CustomerEntity`, `ProductEntity`, `GstinCacheEntity`). Enforce `String` `@Id`, `unitPriceMillis`, `rateMillis`, `fcmFid`, and immutable `DocumentRevisionEntity`.
* \[ \] **`config/MongoCollectionInitializer.java`:** Ordered `ApplicationRunner` pre-creating all 11 collections if missing (required before multi-document transactions).
* \[ \] **`config/MongoIndexConfig.java`:** `ApplicationRunner` explicitly creating all compound, unique, partial unique (`docNumberUpper` `$type: "string"`), and TTL indexes (`tombstoneExpiresAt` `expireAfterSeconds: 0`, `gstin_cache.cachedAt` `expireAfterSeconds: 7776000`).
* \[ \] **`repository/*.java`:** Standard `MongoRepository` interfaces + `SeriesCounterCustomRepository` implementing atomic `findAndModify` (`$inc: { currentSeq: 1 }`) bound to active transactions + delta-pull query methods.

---

## Phase 4 — Firebase Auth, Single-Device Guard & Mode Switching

* \[ \] **`config/FirebaseConfig.java`:** Initialize `FirebaseApp` from `FIREBASE_SERVICE_ACCOUNT_JSON` env var; expose `FirebaseAuth` and `FirebaseMessaging` beans.
* \[ \] **`security/AuthenticatedUser.java`:** Java `record(String uid, String email, String deviceId)`.
* \[ \] **`security/DeviceAccessCache.java`:** Caffeine cache keyed by `uid` with explicit `evict(String uid)` called on every register/mode/takeover/logout/purge write.
* \[ \] **`security/FirebaseAuthFilter.java`:** `OncePerRequestFilter` verifying `Authorization: Bearer <id_token>` via Firebase Admin SDK.
* \[ \] **`security/DeviceGuardFilter.java`:** Enforces `X-Device-Id`, blocks revoked devices (`401 DEVICE_REVOKED`), enforces `activeDeviceId` in `LOCAL_VAULT`, and throttles `lastSeenAt` writes (≤ once per 15 min).
* \[ \] **`config/SecurityConfig.java`:** Stateless `SecurityFilterChain`, CSRF disabled, CORS from `AppProperties`, permitAll on health + Swagger docs, register filters in order.
* \[ \] **`service/FcmNotificationService.java`:** Sends silent data-only `DEVICE_REVOKED` message via `fcmFid` (`fid` API); clears stale `fcmFid` on unregistered errors.
* \[ \] **`dto/session/*.java`:** Request/response `record`s for `register`, `mode`, `takeover`, `logout`.
* \[ \] **`service/SessionService.java`:** Implement `register`, `switchMode`, `takeover`, and `logout` with cache eviction and silent FCM notifications.
* \[ \] **`controller/SessionController.java`:** Expose `/api/v1/session/*` endpoints with OpenAPI docs and `@Valid`.

---

## Phase 5 — 4-State Edit Policy, Finalization Transactions & Revisions

* \[ \] **`service/DocumentTotalsService.java`:** Server-side recalculation via `GstCalculator`, `422 CALCULATION_MISMATCH` guard, and `COMPOSITION` restriction (blocks `GST_INVOICE`).
* \[ \] **`service/StatePolicyValidator.java`:** Enforce all 4 states (`DRAFT`/`PENDING_NUMBER`, `FINAL` unshared/unpaid, `FINAL` shared/paid with `allowSentInvoiceEdit` + reason, `PERIOD_LOCKED`).
* \[ \] **`service/RevisionDiffBuilder.java`:** Build compact `Map<String, FieldDiff>` and immutable `DocumentRevisionEntity`.
* \[ \] **`service/FinalizeService.java`:** `POST /api/v1/documents/finalize` in `TransactionTemplate` with retry (up to 3 attempts) on transient transaction errors: `X-Sync-Epoch` check, idempotency guard (`ALREADY_FINALIZED`), date comparison warnings (`SUPPLY_DATE_DIFFERS`, `EARLIER_THAN_PREV_SERIAL`, `CROSS_MONTH_GOODS`), atomic `findAndModify` increment, Rule 46 validation.
* \[ \] **`service/DocumentService.java`:** Implement `cancel` (retains `docNumber`, records revision) and `editFinal` (4-state guard + atomic revision insert).
* \[ \] **`dto/document/*.java`:** Request/response DTOs for finalize, cancel, and final-edit endpoints.
* \[ \] **`controller/DocumentController.java`:** Expose `/api/v1/documents/finalize`, `/api/v1/documents/{id}/cancel`, and `PATCH /api/v1/documents/{id}/final`.

---

## Phase 6 — Bidirectional Delta Sync & Epoch/Purge Engine

* \[ \] **`dto/sync/*.java`:** `SyncPushRequest` (≤ 150 items), `SyncPushResponse`, `SyncPullResponse`, `PurgeResponse`.
* \[ \] **`service/SyncEpochGuard.java`:** Verify `X-Sync-Epoch == users.syncEpoch` and reject `/sync/pull` cursors older than 90 days with `409 SYNC_RESET_REQUIRED`.
* \[ \] **`service/SyncPushService.java`:** Validate batch size, stamp `serverUpdatedAt`, manage `tombstoneExpiresAt`, enforce LWW on master data, block direct `FINAL` creation in `CLOUD_SYNC`, recompute parent `documents` payment totals on `payments` upsert, and handle idempotent append-only `document_revisions`.
* \[ \] **`service/SyncPullService.java`:** Fetch records with `serverUpdatedAt >= since` across all 8 synced collections respecting `limit`, returning `nextCursor` and `hasMore`.
* \[ \] **`service/SyncPurgeService.java`:** Delete all user business records (preserving `users` and `user_devices`), increment `syncEpoch`, set `purgedAt`, evict `DeviceAccessCache`.
* \[ \] **`controller/SyncController.java`:** Expose `/api/v1/sync/push`, `/api/v1/sync/pull`, and `DELETE /api/v1/sync/purge`.

---

## Phase 7 — GSTIN Lookup Port, Cache & Rate Limiting

* \[ \] **`port/GstinLookupPort.java`:** Interface `Optional<GstinDetails> fetchByGstin(String normalizedGstin)`.
* \[ \] **`adapter/MockGstinLookupAdapter.java`:** Conditional mock adapter (`billing.gstin.provider=mock`) returning deterministic fixture taxpayers.
* \[ \] **`service/GstinRateLimiter.java`:** Caffeine-backed per-user daily counter (live misses only) throwing `429 GSTIN_RATE_LIMITED`.
* \[ \] **`service/GstinService.java`:** Orchestrate checksum → `gstin_cache` → rate limiter → `GstinLookupPort` → save with BSON `Date` `cachedAt`.
* \[ \] **`dto/gstin/*.java` & `controller/GstinController.java`:** Expose `GET /api/v1/gstin/{gstin}`.

---

## Phase 8 — OpenAPI Docs, Health Probes & Integration Tests

* \[ \] **`config/OpenApiConfig.java`:** Configure JWT bearer scheme and global `X-Device-Id` / `X-Sync-Epoch` headers for exporting `openapi.yaml`.
* \[ \] **`controller/HealthController.java`:** Implement `/api/v1/health/live` (zero DB dependency) and `/api/v1/health/ready` (Mongo `ping`).
* \[ \] **`security/SecurityFilterTests.java`:** MockMvc tests (`@MockitoBean`) for auth, `DEVICE_REVOKED`, `DEVICE_LIMIT_REACHED`, and cache eviction.
* \[ \] **`integration/MongoIntegrationTestBase.java`:** Testcontainers MongoDB 8.0 single-node replica-set base class.
* \[ \] **`integration/FinalizeTransactionTests.java`:** Concurrent virtual-thread finalization, idempotent retries, rollback gap-free check, shared-GSTIN prefix collision, and date warning codes.
* \[ \] **`integration/SyncFlowTests.java`:** Push/pull round-trip, concurrent partial payments, `tombstoneExpiresAt` handling, 90-day stale cursor → `409 SYNC_RESET_REQUIRED`, and `purge` epoch bump.

---

## Phase 9 — Containerization, CI/CD & Render Free Deployment

* \[ \] **`.dockerignore`:** Exclude `.gradle`, `build/`, `.git`, `.env`, IDE folders, and logs.
* \[ \] **`Dockerfile`:** Multi-stage build (`eclipse-temurin:21-jdk` → `eclipse-temurin:21-jre-alpine`), non-root user, JVM flags tuned for 512 MB RAM (`-XX:+UseSerialGC`, `-XX:MaxRAMPercentage=60.0`, `-XX:+ExitOnOutOfMemoryError`).
* \[ \] **`.github/workflows/backend.yml`:** CI pipeline running `test` → `image` (GHCR push on `main`) → `deploy` (Render deploy hook + health probe polling).
* \[ \] **Post-deploy smoke test:** Verify Swagger UI behind Render proxy, verify all 11 collections & indexes in Atlas, test `/api/v1/health/ready` cold start, and export `openapi.yaml` into `billing-mobile`.