# Payroll Deduction Portability

A fullstack technical challenge simulating consent, future discount schedules and asynchronous payroll-deduction portability between creditors.

## Status
F01 (bootstrap), F02 (Central mock), F03 (opt-in and schedule query), F04 (portability registration and idempotency), F05 (asynchronous confirmation and recovery), F06 (operation history, audit and error feedback) and F07 (React dashboard) are implemented. Delivery documentation (F08) is pending. See [specifications](docs/specifications.md), [architecture](docs/architecture.md), [Central mock contract](docs/central-mock.md) and [AI harness](docs/ai-harness.md).

## Structure
| Path | Purpose |
|---|---|
| `backend/` | Portability API (Spring Boot), port 8080, database `portability` |
| `central-mock/` | Independent simulated Central (Spring Boot), port 8081, database `central`; see [contract](docs/central-mock.md) |
| `frontend/` | React + TypeScript UI (Vite); served by nginx on port 3000 in Compose |
| `docker/postgres/init-databases.sh` | Creates the two isolated databases, each with its own owner role |
| `compose.yaml` | PostgreSQL + the three applications |

One PostgreSQL instance hosts two databases. Each application connects with its own role, and neither role can connect to the other's database. Each application owns its Flyway migrations in `src/main/resources/db/migration`.

## Prerequisites
- Docker with Compose v2 (checked with Docker 29.4.2, Compose 5.1.3)
- For local development without Docker: JDK 25 and Node.js 22+ (checked with Temurin 25.0.4 and Node 22.23.2). Maven comes with the included wrapper (`mvnw`).

## Run with Docker Compose
```sh
cp .env.example .env   # then change the passwords and the HMAC secret
docker compose up -d --build --wait
```
- Frontend: http://localhost:3000 (nginx forwards `/api/` to the backend)
- Backend health: http://localhost:8080/actuator/health
- Central mock health: http://localhost:8081/actuator/health

Ports are bound to 127.0.0.1 only. Stop with `docker compose down`; add `-v` to delete the database volume. The init script only runs when the volume is first created.

## Local development
With PostgreSQL running from Compose (`docker compose up -d postgres`) and the passwords from `.env` exported:
```sh
cd backend && PORTABILITY_DB_PASSWORD=... CENTRAL_HMAC_SECRET=... ./mvnw spring-boot:run
cd central-mock && CENTRAL_DB_PASSWORD=... CENTRAL_HMAC_SECRET=... ./mvnw spring-boot:run
cd frontend && npm install && npm run dev   # http://localhost:5173, /api is forwarded to :8080
```
Configuration environment variables (defaults in each `application.yml`): `PORTABILITY_DB_URL`, `PORTABILITY_DB_USER`, `PORTABILITY_DB_PASSWORD` (required), `PORTABILITY_API_PORT`, `CENTRAL_BASE_URL` (default `http://localhost:8081`), `CENTRAL_CONNECT_TIMEOUT` (PT2S), `CENTRAL_READ_TIMEOUT` (PT5S); `CENTRAL_DB_URL`, `CENTRAL_DB_USER`, `CENTRAL_DB_PASSWORD` (required), `CENTRAL_PORT`, `CENTRAL_HMAC_SECRET` (required by both applications, same value, at least 32 bytes), `CENTRAL_DECISION_DELAY`, `CENTRAL_TIMEOUT_RESPONSE_DELAY`.

## Tests and builds
```sh
cd backend && ./mvnw verify        # needs Docker for Testcontainers
cd central-mock && ./mvnw verify   # needs Docker for Testcontainers
cd frontend && npm run build && npm run lint && npm test
docker compose --env-file .env.example config --quiet
```
If the default `java` is not version 25, set `JAVA_HOME` to a JDK 25 before running `./mvnw`.

Central mock tests (28) run over real HTTP against PostgreSQL. They cover the HMAC contract (every response signature is verified), authorization, schedule access, idempotent replay and conflict, concurrent same-key submissions, concurrent reservation of one installment, eligibility rejections, confirm/reject effects on accounts, single decision, and the timeout scenario.

Backend tests (66) cover read endpoints and audit history (chronological events, no sensitive data, database-level append-only enforcement for UPDATE/DELETE/TRUNCATE, duplicate Central protocol handled as a recoverable failure, Problem Details with a `code` for every error), durable processing (timeout recovery with the same key and payload, capped exponential backoff, bounded Retry-After polling, confirm/reject with reservation release, status-check failures that never reject, concurrent schedulers, the race with the initial submission, crash recovery after claim expiry, discarding a stale worker's outcome, terminal states never reprocessed), operation registration (REQUESTED is committed before the Central call, signed submission with a stable key, identical retry, conflicting payload, concurrent same-key and same-installment requests, eligibility and authorization, and uncertain failures kept REQUESTED), plus the HMAC signer (same reference value as the Central's), the Central adapter against a local HTTP stub (signed requests, response verification before reading, timeout, connection refused, 5xx, malformed or incomplete responses), opt-in creation, repetition and concurrency, schedule access control and filtering, and Problem Details mapping.

Frontend tests (25, Vitest + Testing Library on jsdom, `fetch` stubbed) cover the Idempotency-Key kept across retries after a lost response and a technical failure, a new key for a changed payload and after success, a single request for repeated clicks, business refusals versus technical failures (Problem `code`), detail polling that stops at a terminal state, chronological events, schedule eligibility and selection, the unauthorized-beneficiary message, and the formatting helpers.

## API (implemented so far)
| Endpoint | Result |
|---|---|
| `POST /api/v1/authorizations` `{beneficiaryId, agreementId}` | `201` with `{id, beneficiaryId, agreementId, externalAuthorizationId, createdAt}`. A repeat returns `200` with the stored record and does not call the Central. `404 AGREEMENT_NOT_FOUND` |
| `GET /api/v1/beneficiaries/{id}/schedule` | `200 [{installmentId, agreementId, amount, deductionDate, status, eligible, creditor, receivingAccount{bank, branch, account}}]`, limited to locally authorized agreements. `403 BENEFICIARY_NOT_AUTHORIZED` without opt-in (the Central is not called) |
| `GET /api/v1/operations[?beneficiaryId=]` | `200`: the 100 most recent operations, newest first: `{id, beneficiaryId, status, protocol, assigneeCreditor, installmentIds, totalAmount, rejectionReason, lastIntegrationFailure, createdAt, updatedAt, completedAt}`. No account data |
| `GET /api/v1/operations/{id}` | `200`: details: status, protocol, destination account, installment snapshots (with original creditor and account), `rejectionReason`, `lastIntegrationFailure`, `consecutiveFailures`, `submissionAttempts`, `nextAttemptAt`, timestamps. `404 OPERATION_NOT_FOUND` |
| `GET /api/v1/operations/{id}/events` | `200`: audit events in write order: `{sequence, type, previousStatus, currentStatus, details, occurredAt}`. `404 OPERATION_NOT_FOUND` |
| `POST /api/v1/operations` + `Idempotency-Key` `{beneficiaryId, installmentIds[], assigneeCreditor, destinationAccount{bank, branch, account}}` | `202` with the local operation `{id, status, protocol, installments[snapshot], lastIntegrationFailure, createdAt, updatedAt, ...}`. `status` is `PENDING` when the Central accepted it, or `REQUESTED` with `lastIntegrationFailure` when the outcome is unknown. An identical retry returns the same operation without calling the Central. `409 IDEMPOTENCY_KEY_CONFLICT`, `409 INSTALLMENT_IN_ACTIVE_OPERATION` (`installmentIds`), `422 INSTALLMENT_NOT_ELIGIBLE` (`reasons`), `403` |

Errors are always Problem Details (`application/problem+json`) with a `code` property, including framework errors: `400 INVALID_REQUEST` (invalid IDs or body, missing header, malformed UUID or JSON), `404 NOT_FOUND` (unknown route), `405 METHOD_NOT_ALLOWED`. Business errors: `403`, `404`, `409`, `422`. Central technical failures are separate: `504 CENTRAL_TIMEOUT`, `503 CENTRAL_UNAVAILABLE`, `502 CENTRAL_INVALID_SIGNATURE`, `502 CENTRAL_UNEXPECTED_RESPONSE`. Opt-in and schedule calls are synchronous and not retried automatically; the user can retry safely. `eligible` means `ABERTA` with a future deduction date. Installments held by an active local operation (`REQUESTED` or `PENDING`) are also not eligible.

### Portability registration (F04)
1. Validate and normalize the request (trimmed text; installment order is irrelevant). Compute a SHA-256 request hash over length-prefixed fields.
2. Look up the key. An identical request returns the stored operation; a different one is `409`.
3. Check, without a transaction: the beneficiary's opt-in; that no installment is in an active local operation; and that each installment is in the authorized Central schedule, `ABERTA`, with a deduction date after today (UTC).
4. Transaction 1: insert the operation as `REQUESTED`, the installment snapshots (`active = true`) and a `REQUESTED` event. Duplicates are stopped by the unique idempotency key (the request is then treated as a replay) and by a partial unique index allowing one active row per installment (`409`).
5. Without a transaction, submit to the Central. The Idempotency-Key is the local operation ID, stable for every attempt.
6. Transaction 2: on `202`, move to `PENDING` with the protocol and a `SUBMITTED` event. On a technical failure, stay `REQUESTED`, keep the installments reserved, and record `INTEGRATION_FAILURE` with the failure kind. The outcome may be unknown, so nothing is rejected locally.

Operations use optimistic locking (`version`); every transition is conditional. All timestamps come from a UTC clock with microsecond ticks, and Hibernate's JDBC time zone is UTC.

### Asynchronous confirmation and recovery (F05)
A Spring `@Scheduled` task (every second) drives active operations. Its state lives in PostgreSQL, so no extra infrastructure is needed and work survives restarts.
- **Claims:** a short transaction selects due, unclaimed (or expired-claim) `REQUESTED`/`PENDING` rows with `FOR UPDATE SKIP LOCKED` and stamps a `claim_token` + `claimed_until`. The Central call runs without a transaction. The outcome is committed only if the claim is still held (plus `version`), otherwise it is discarded. The initial request inserts its operation already claimed, so the scheduler never submits it concurrently. After a crash or restart the claim expires and another run resumes the work.
- **`REQUESTED`:** resubmits the stored payload (sorted installments) with the same Central Idempotency-Key (the operation ID). A `202` moves it to `PENDING`.
- **`PENDING`:** polls `GET /operacoes-portabilidade/{protocol}`. The next check uses `Retry-After` bounded to [1 s, 1 min], or 2 s. `CONFIRMADA`/`REJEITADA` commit `CONFIRMED`/`REJECTED` (with the reason), release the installment reservations and append the event in one transaction.
- **Failures** (timeout, unavailable, invalid signature, unexpected response, unknown protocol or status) leave the status unchanged, append `INTEGRATION_FAILURE`, and schedule a retry with backoff `initial-delay × multiplier^(n−1)`, capped at `max-delay` (2 s, 4 s, 8 s … 1 min). They are retried indefinitely and never become a rejection. Signatures are verified before any response is read, and a status response must name the requested protocol.

- Settings (`operations.processing.*`): `claim-duration` (PT30S, must exceed the Central connect and read timeouts; checked at startup), `retry.initial-delay` (PT2S), `retry.multiplier` (2.0), `retry.max-delay` (PT1M), `polling.default-interval` (PT2S), `polling.min-interval` (PT1S), `polling.max-interval` (PT1M), `batch-size` (20), `scheduler-interval` (PT1S). Environment overrides: `OPERATIONS_CLAIM_DURATION`, `OPERATIONS_RETRY_INITIAL_DELAY`, `OPERATIONS_RETRY_MAX_DELAY`.

### Audit history (F06)
- Events: `REQUESTED`, `SUBMITTED`, `INTEGRATION_FAILURE`, `CONFIRMED`, `REJECTED`, each written in the same transaction as the state change. A database identity column (`sequence_number`) defines their order; it is global, so one operation's sequence can have gaps.
- Append-only at the database level: triggers reject `UPDATE`, `DELETE` and `TRUNCATE` on `operation_events`. This applies to every role, including the table owner. A superuser or the owner can still drop the trigger; production would separate the migration owner from a restricted application role.
- Safe details: messages are purpose-built (installment IDs, protocol, failure kind and a safe message, the Central's rejection reason) and never include accounts, payloads, secrets or signatures. A sanitizer also removes control characters, masks hexadecimal runs of 32+ characters (HMAC-like values) and caps the length at 500.
- A Central protocol already assigned to another operation is recorded as `INTEGRATION_FAILURE` (`UNEXPECTED_RESPONSE`). The operation stays `REQUESTED` and is retried with backoff instead of failing with HTTP 500.

## Dashboard (F07)
Portuguese UI at http://localhost:3000, in one page: 1) opt-in per agreement and schedule lookup; 2) schedule with agreement, amount, deduction date, status, current creditor and account, and eligibility (only eligible rows can be selected); 3) portability request with the new creditor and destination account; 4) operation list with details, installment snapshots and the event history.
- Idempotency: the key (`crypto.randomUUID()`) belongs to one logical submission, identified by its normalized payload. It is kept for retries ("Tentar novamente" or another click) after a lost response or a technical failure, replaced when the payload changes, and discarded after a `202`. A ref blocks a second submission while one is in flight, and the button is disabled.
- Status: `REQUESTED` and `PENDING` are both shown as "Pendente". The detail polls every 3 s and the list every 5 s while something is pending; polling stops at `CONFIRMED`/`REJECTED`. A terminal transition refreshes the schedule and the list.
- Feedback: business refusals (4xx codes such as `INSTALLMENT_NOT_ELIGIBLE`, `BENEFICIARY_NOT_AUTHORIZED`) appear as a red "Solicitação recusada" alert without a retry. Technical failures (`CENTRAL_*`, 5xx, no response) appear as a dashed amber "Falha técnica — é seguro tentar novamente" alert with a retry. An operation with `lastIntegrationFailure` is marked "Falha de integração recuperável — não é uma rejeição", while a Central rejection shows "Rejeição de negócio" and its reason.
- State: React hooks and `fetch` only; no router or state library. Styling is plain CSS (responsive grid, horizontally scrolling tables on small screens, visible focus, status conveyed by text and not only by color).

## Central simulation
Outcomes are deterministic per seeded beneficiary: `BEN-001` confirms, `BEN-002` rejects, and `BEN-003` delays the first `202` to simulate a lost response. Confirmation changes the installments' receiving account; rejection keeps it. Delays are configurable. Full contract, HMAC canonical form, seed data and scenarios: [docs/central-mock.md](docs/central-mock.md).

## Dependency versions
| Dependency | Version | Rationale |
|---|---|---|
| Spring Boot (parent/BOM) | 4.2.1 | Latest stable 4.x; manages the versions below |
| Starters | webmvc, data-jpa, flyway, actuator | REST, JPA, migrations, health endpoint |
| Flyway (+ `flyway-database-postgresql`) | 12.11.0 | Managed by Boot; PostgreSQL support is a separate module |
| PostgreSQL JDBC driver | 42.7.15 | Managed by Boot |
| Testcontainers (`testcontainers-postgresql`, `-junit-jupiter`) | 2.0.5 | Managed by Boot; tests run against real PostgreSQL |
| Maven wrapper / Maven | 3.3.4 / 3.9.12 | Reproducible builds without a local Maven |
| PostgreSQL image | 18-alpine | Current major version |
| React / React DOM | 19.3.1 | From the official `create-vite` 9.4.1 `react-ts` template |
| Vite / `@vitejs/plugin-react` | 8.4.4 / 6.3.1 | Template default |
| TypeScript | 7.0.2 | Template default |
| oxlint | 1.98.0 | Template default linter |
| Vitest / jsdom | 5.1.2 / 31.3.0 | Frontend tests (dev only); Vitest reuses the Vite config |
| `@testing-library/react` / `@testing-library/dom` | 16.3.3 / 10.4.2 | Render components and query them by accessible role and label (dev only) |
| Runtime images | eclipse-temurin:25-jre, node:22-alpine (build), nginx:1.29-alpine | |

The README sections required at delivery (sample workflow, Central simulation, trade-offs, future improvements) will be added in F08.
