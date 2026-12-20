# KhataVault — `billing-backend`

Sync and authority server for the KhataVault billing app (GST invoices, bills, quotations, credit/debit notes, payments, expenses).

**Stack:** Java 21 · Spring Boot `4.2.0` · MongoDB Atlas Free (M0) · Firebase Auth + Cloud Messaging · Render Free (Singapore)

| Doc | Purpose |
| :--- | :--- |
| [`DECISIONS.md`](DECISIONS.md) | Locked architecture decisions and business rules |
| [`mongodb-drift-schema-specification.md`](mongodb-drift-schema-specification.md) | MongoDB + Drift schema, API contract, test vectors |
| [`backend-implementation-plan-tracker.md`](backend-implementation-plan-tracker.md) | Phase-by-phase implementation tracker |

---

## Two-Repo Boundary

| Repo | Owns |
| :--- | :--- |
| **`billing-backend`** (this repo) | Auth & device guard, gap-free invoice numbering (`/documents/finalize`), 4-state edit policy, delta sync (`/sync/push`, `/sync/pull`, `/sync/purge`), GSTIN lookup, MongoDB schema & indexes. Publishes `openapi.yaml`. |
| **`billing-mobile`** | Flutter UI, Drift (SQLite + FTS5) offline store, PDF generation, local-only assets (logos, signatures, receipts), outbox sync client. Consumes `openapi.yaml`. |

Shared contract: the schema spec, the API error codes, and the calculation test vectors must produce identical results in Java and Dart.

---

## Prerequisites

- **JDK 21** (e.g. Eclipse Temurin 21). Check with `java -version`.
- No Gradle install needed — use the included wrapper (`./gradlew`, or `gradlew.bat` on Windows).
- A MongoDB Atlas cluster (replica set — required for transactions) and a Firebase project with a service account.
- Docker (optional) — for Testcontainers integration tests and building the image.

## Local Setup

1. Copy `.env.example` to `.env` and fill in `MONGODB_URI` and `FIREBASE_SERVICE_ACCOUNT_JSON` (or `_BASE64`).
2. Nothing to export: `application.yml` imports `./.env` automatically (`spring.config.import: optional:file:.env[.properties]`). Real environment variables still take precedence. Profile defaults to `dev`.
3. Run:

   ```bash
   ./gradlew bootRun
   ```

   On Windows PowerShell: `.\gradlew.bat bootRun`

4. Run tests:

   ```bash
   ./gradlew test
   ```

## Useful URLs (local)

| URL | Purpose |
| :--- | :--- |
| http://localhost:8080/swagger-ui.html | Swagger UI |
| http://localhost:8080/v3/api-docs | OpenAPI JSON |
| http://localhost:8080/v3/api-docs.yaml | OpenAPI YAML (export to `billing-mobile`) |
| http://localhost:8080/api/v1/health/live | Liveness probe |
| http://localhost:8080/api/v1/health/ready | Readiness probe (Mongo ping) |

## Environment Variables

See [`.env.example`](.env.example).
