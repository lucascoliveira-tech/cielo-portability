# Payroll Deduction Portability

A fullstack technical challenge that simulates payroll-deduction (consignado) portability. A beneficiary grants consent, consults the future discount schedule, and moves selected installments to a new creditor. An external Central confirms or rejects the operation asynchronously over a signed HTTP integration.

All data is fictional. The Central is an independent simulation, not a real integration.

## Contents
[Requirement coverage](#requirement-coverage) · [Architecture](#architecture) · [Run](#run-with-docker-compose) · [Sample workflow](#sample-workflow) · [Smoke test](#smoke-test) · [Tests](#tests-and-builds) · [API](#api) · [Design details](#design-details) · [Central simulation](#central-simulation) · [Decisions and trade-offs](#architectural-decisions-and-trade-offs) · [Known limitations](#known-limitations) · [Future improvements](#future-improvements) · [Dependencies](#dependencies) · [AI-assisted development](#ai-assisted-development)

## Requirement coverage
Requirements are summarized in [docs/specifications.md](docs/specifications.md). Each one was checked by automated tests and by the smoke test against the full Compose stack.

| ID | Requirement | Implementation | Evidence |
|---|---|---|---|
| RF01 | Opt-in with beneficiary and agreement, persisting the Central's authorization ID | `POST /api/v1/authorizations`; repeat returns the stored record | AuthorizationApiTest (creation, repetition, concurrency); smoke test |
| RF02 | Authorized schedule with ID, amount, date, agreement, status; denied without authorization | `GET /api/v1/beneficiaries/{id}/schedule`, `403` without opt-in; dashboard table with eligibility and current creditor | ScheduleApiTest; App.test; smoke test (403) |
| RF03 | Select eligible installments; submit creditor and destination account | Dashboard selection and form; `POST /api/v1/operations` validates ownership and eligibility | OperationApiTest; PortabilityForm.test |
| RF04 | Local operation, Central submission, protocol tracking; pending/confirmed/rejected shown | `REQUESTED` → `PENDING` → `CONFIRMED`/`REJECTED`; durable scheduler; dashboard polling | OperationProcessingTest; OperationDetail.test; smoke test |
| RF05 | Receiving account changes only on confirmation | The Central transfers accounts when it confirms; rejection releases without change | Central OperationApiTest; smoke test (confirmation and rejection) |
| RF06 | History and append-only audit with redacted details | `GET /api/v1/operations/{id}/events`; database triggers; sanitizer | OperationQueryApiTest, AuditDetailsTest; manual UPDATE/DELETE/TRUNCATE check |
| RF07 | Technical failure feedback separated from business rejection | Problem `code`s (`CENTRAL_*` vs business codes); distinct UI alerts | errors.test, PortabilityForm.test; Problem Details assertions in the API tests; smoke test (503) |
| RNF01 | HMAC integrity; invalid signatures rejected | HMAC-SHA256 on requests and responses, constant-time comparison | HmacSignerTest (both apps), SignatureFilterTest, HttpCentralGatewayTest |
| RNF02 | One local and one Central operation per key, including a lost `202` | Unique key + request hash; stable Central key (operation ID); claimed initial insert | Concurrency tests in both apps; smoke test (identical retry, timeout) |
| RNF03 | Prompt `202`, asynchronous decision, polling with backoff and Retry-After | Capped exponential backoff; Retry-After bounded to [1 s, 1 min] | OperationProcessingTest |
| RNF04 | Distinct failure kinds, recoverable state, survives restart | Four failure kinds; failures never reject; claims expire and resume | HttpCentralGatewayTest, OperationProcessingTest (crash recovery); smoke test (Central stopped) |
| RNF05 | Auditable transitions; append-only history | Event in the same transaction as each transition; triggers | OperationQueryApiTest |
| RNF06 | Tests for idempotency, failures, transitions, account effects, integrity, concurrency | 74 backend, 36 Central, 38 frontend tests | [Tests](#tests-and-builds) |
| RNF07 | README: run, decisions, libraries, simulation, trade-offs, improvements | This file | — |
| RNF08 | Specs, architecture, agent rules, prompts and outcomes | `docs/`, `AGENTS.md`, [AI harness](docs/ai-harness.md) | — |

## Architecture
```mermaid
flowchart TD
    User["User / Browser"]
    subgraph Compose["Docker Compose · local development"]
        UI["Frontend · React + TypeScript / nginx<br/>Host port 3000"]
        API["Portability API · Java 25 / Spring Boot 4<br/>REST, business rules, durable scheduler<br/>Host port 8080"]
        Central["Central Mock · Java 25 / Spring Boot 4<br/>Authorization, schedule, async decisions<br/>Host port 8081"]
        subgraph PG["PostgreSQL 18 · host port 5432"]
            PDB[("portability<br/>operations, reservations, audit")]
            CDB[("central<br/>consents, installments, accounts")]
        end
        UI -->|"/api · REST / JSON"| API
        API <-->|"Signed HTTP · HMAC-SHA256<br/>202 + protocol, status polling"| Central
        API <-->|"JPA / Flyway"| PDB
        Central <-->|"JPA / Flyway"| CDB
    end
    User -->|"HTTP · localhost:3000"| UI
    classDef browser fill:#f1f5f9,stroke:#64748b,color:#172033
    classDef service fill:#dbeafe,stroke:#2563eb,color:#172033
    classDef mock fill:#fef3c7,stroke:#d97706,color:#172033
    classDef db fill:#ccfbf1,stroke:#0f766e,color:#172033
    class User browser
    class UI,API service
    class Central mock
    class PDB,CDB db
```

**Container diagram (C4-style).** The browser communicates with nginx, which serves React and proxies API calls. The API owns operation state, durable scheduling and audit events; the independent Central owns the simulated schedule and account changes. The two databases reside in one PostgreSQL instance but use separate database roles. All published host ports bind to loopback only. See [detailed architectural decisions](docs/architecture.md).
| Path | Purpose |
|---|---|
| `backend/` | Portability API (Spring Boot). Pragmatic hexagonal layout: `domain` (entities, repositories), `application` (services, the `CentralGateway` port, scheduler-driven processor), `adapter.central` (signed HTTP client), `adapter.web` (REST, Problem Details), `adapter.scheduling` |
| `central-mock/` | Independent simulated Central (Spring Boot) with its own database and scenarios; see [contract](docs/central-mock.md) |
| `frontend/` | React + TypeScript dashboard (Vite), served by nginx |
| `docker/postgres/init-databases.sh` | Creates the two isolated databases, each with its own owner role |
| `compose.yaml` | PostgreSQL and the three applications, with health checks |
| `scripts/smoke-test.sh` | End-to-end smoke test of the running stack |

One PostgreSQL instance hosts two databases. Each application connects with its own role, and neither role can connect to the other's database. Each application owns its Flyway migrations (`src/main/resources/db/migration`).

## Run with Docker Compose
For an AI-assisted local start, use the [startup prompt](docs/start-prompt.md) with Claude Code or Codex. It preserves existing database volumes and credentials and leaves the stack running for manual acceptance.

Prerequisites: Docker with Compose v2 (checked with Docker 29.4.2, Compose 5.1.3). Nothing else is needed: the images build the Java and frontend code.
```sh
cp .env.example .env   # replace every value with your own; the HMAC secret needs at least 32 bytes
docker compose up -d --build --wait
```
For example, `openssl rand -hex 32` generates a suitable secret. `--wait` returns once PostgreSQL and both Spring applications (Actuator health) are healthy and nginx is running. Verify the dashboard HTTP response separately; nginx does not have a Compose healthcheck.

- Dashboard: http://localhost:3000 (nginx forwards `/api/` to the backend)
- Backend health: http://localhost:8080/actuator/health
- Central mock health: http://localhost:8081/actuator/health

Ports are bound to 127.0.0.1 only. Stop with `docker compose down`; add `-v` to delete the database volume. The init script only runs when the volume is first created.

### Local development
Requires JDK 25 and Node.js 22+ (checked with Temurin 25.0.4 and Node 22.23.2); Maven comes with the wrapper (`mvnw`). With PostgreSQL from Compose (`docker compose up -d postgres`) and the values from `.env` exported:
```sh
cd central-mock && CENTRAL_DB_PASSWORD=... CENTRAL_HMAC_SECRET=... ./mvnw spring-boot:run
cd backend && PORTABILITY_DB_PASSWORD=... CENTRAL_HMAC_SECRET=... ./mvnw spring-boot:run
cd frontend && npm install && npm run dev   # http://localhost:5173, /api is forwarded to :8080
```
Configuration environment variables (defaults in each `application.yml`): `PORTABILITY_DB_URL`, `PORTABILITY_DB_USER`, `PORTABILITY_DB_PASSWORD` (required), `PORTABILITY_API_PORT`, `CENTRAL_BASE_URL` (default `http://localhost:8081`), `CENTRAL_CONNECT_TIMEOUT` (PT2S), `CENTRAL_READ_TIMEOUT` (PT5S), `OPERATIONS_CLAIM_DURATION`, `OPERATIONS_RETRY_INITIAL_DELAY`, `OPERATIONS_RETRY_MAX_DELAY`; `CENTRAL_DB_URL`, `CENTRAL_DB_USER`, `CENTRAL_DB_PASSWORD` (required), `CENTRAL_PORT`, `CENTRAL_HMAC_SECRET` (required by both applications, same value, at least 32 bytes), `CENTRAL_DECISION_DELAY` (PT10S), `CENTRAL_TIMEOUT_RESPONSE_DELAY` (PT15S).

## Sample workflow
With the stack running, open http://localhost:3000 (UI in Portuguese):
1. **Opt-in.** Enter `BEN-001` and `CONV-001`, then press "Registrar autorização". The schedule loads automatically. "Consultar agenda" shows the schedule of an already authorized beneficiary; without opt-in it shows "Beneficiário sem autorização".
2. **Schedule.** `PAR-0101` (already deducted) is "Não elegível" and cannot be selected; `PAR-0102..0104` are eligible. Select `PAR-0102` and `PAR-0103`; the total is shown.
3. **Request.** Fill in the new creditor, e.g. `Banco Gama (ficticio)`, and the account, e.g. bank `903`, branch `0003`, account `12345-6`. Press "Solicitar portabilidade". The operation appears as "Pendente" with its details and events.
4. **Decision.** About 10 s later (`CENTRAL_DECISION_DELAY`), the detail turns "Confirmada" with no reload, polling stops, and the schedule shows the new creditor for both installments.
5. **Other outcomes.** `BEN-002`/`CONV-003` is rejected: the detail shows "Rejeição de negócio" with the Central's reason, and the installments become eligible again. For `BEN-003`/`CONV-004`, the first answer is lost: the request returns after the 5 s read timeout as "Pendente" with "Falha de integração recuperável — não é uma rejeição", is resubmitted automatically with the same key, and is confirmed.
6. **Central down.** `docker compose stop central-mock`. "Consultar agenda" shows the technical alert "Central indisponível" with "Tentar novamente". Pending operations stay pending, with the failure shown, until `docker compose start central-mock`.

## Smoke test
`scripts/smoke-test.sh` checks the main scenarios through nginx, the same path the UI uses. It needs only `curl`, `sed`, `grep` and Docker Compose:
```sh
docker compose up -d --build --wait
sh scripts/smoke-test.sh   # about 1 minute; stops and restarts central-mock during step 4
```
If the stack was started with other options, pass them through `COMPOSE`, e.g. `COMPOSE="docker compose -p demo" sh scripts/smoke-test.sh`. `API` and `WAIT_SECONDS` can also be overridden. It exits non-zero on the first failed check. It can be run repeatedly, because terminal operations release their installments.

| Step | Scenario | Checks |
|---|---|---|
| 0 | Unauthorized beneficiary | `403 BENEFICIARY_NOT_AUTHORIZED` |
| 1 | Confirmation (`BEN-001`, `PAR-0104`) | Identical retry returns the same operation; `CONFIRMED`; the schedule shows the new creditor; events `REQUESTED SUBMITTED CONFIRMED` |
| 2 | Rejection (`BEN-002`, `PAR-0302`) | `REJECTED` with the Central's reason; the receiving account is unchanged |
| 3 | Timeout recovery (`BEN-003`, `PAR-0402`) | First response `REQUESTED` + `CENTRAL_TIMEOUT`; confirmed after automatic resubmission; events include `INTEGRATION_FAILURE` |
| 4 | Central unavailable | With `PENDING` work and the Central stopped: schedule `503 CENTRAL_UNAVAILABLE`; the operation stays `PENDING` with `CENTRAL_UNAVAILABLE`; after restart it is `CONFIRMED` |

## Tests and builds
```sh
cd backend && ./mvnw verify        # needs Docker for Testcontainers
cd central-mock && ./mvnw verify   # needs Docker for Testcontainers
cd frontend && npm ci && npm run build && npm run lint && npm test
docker compose --env-file .env.example config --quiet
```
If the default `java` is not version 25, set `JAVA_HOME` to a JDK 25 before running `./mvnw`.

- **Central mock (36)**, over real HTTP against PostgreSQL:
  - the HMAC contract, with every response signature verified;
  - authorization and schedule access;
  - idempotent replay and conflict, concurrent same-key submissions, and an unambiguous request hash;
  - concurrent reservation of one installment and eligibility rejections, including the UTC date boundary;
  - the 50-installment limit and a rejection reason bounded to its column;
  - confirm/reject effects on accounts, a single decision per operation, and the timeout scenario.
- **Backend (74)**, against PostgreSQL (Testcontainers) and a signed local HTTP stub of the Central:
  - **Registration:** REQUESTED committed before the Central call, a stable key, identical retry, conflicting payload, concurrent same-key and same-installment requests (including a forced interleaving where the same key commits first), eligibility and authorization, and uncertain failures kept REQUESTED.
  - **Durable processing:** timeout recovery with the same key and payload, capped backoff, bounded Retry-After, confirm/reject with reservation release, status-check failures that never reject, concurrent schedulers, the race with the initial submission, crash recovery after claim expiry, a stale worker's outcome discarded, and terminal states never reprocessed.
  - **Central adapter:** signed requests, response verification before reading, timeout, connection refused, 5xx, malformed or incomplete responses, and protocols that are not canonical UUIDs (kept REQUESTED and resubmitted).
  - **Audit:** chronological events, no sensitive data (the Central's free-text reason is not copied), and UPDATE/DELETE/TRUNCATE blocked in the database.
  - **Time:** the application clock is UTC and eligibility at the day boundary follows the UTC date.
  - **Other:** read endpoints, Problem Details codes, opt-in, and schedule access control.
- **Frontend (38)**, with Vitest and Testing Library on jsdom, and `fetch` stubbed:
  - the Idempotency-Key kept across retries and across a remount (page reload), with no account data in sessionStorage, and in memory when storage writes fail;
  - a new key for a changed payload and after success, a single request for repeated submits, and the 50-installment limit;
  - business versus technical feedback;
  - detail polling that stops at a terminal state only after the final event is shown, and chronological events;
  - late responses for a previous beneficiary ignored (including a late success that must not remove a newer submission's key), the submission banner cleared at a terminal state, and distinct banner text for a failed submission versus a failed status check;
  - schedule eligibility and selection, the unauthorized message, and the formatting helpers.

## API
| Endpoint | Result |
|---|---|
| `POST /api/v1/authorizations` `{beneficiaryId, agreementId}` | `201` with `{id, beneficiaryId, agreementId, externalAuthorizationId, createdAt}`. A repeat returns `200` with the stored record and does not call the Central. `404 AGREEMENT_NOT_FOUND` |
| `GET /api/v1/beneficiaries/{id}/schedule` | `200 [{installmentId, agreementId, amount, deductionDate, status, eligible, creditor, receivingAccount{bank, branch, account}}]`, limited to locally authorized agreements. `403 BENEFICIARY_NOT_AUTHORIZED` without opt-in (the Central is not called) |
| `POST /api/v1/operations` + `Idempotency-Key` `{beneficiaryId, installmentIds[1–50], assigneeCreditor, destinationAccount{bank, branch, account}}` | `202` with the operation detail. `status` is `PENDING` when the Central accepted it, or `REQUESTED` with `lastIntegrationFailure` when the outcome is unknown. An identical retry returns the same operation without calling the Central, also when it races with the request that created it (the key is checked again before a reservation or eligibility refusal). `409 IDEMPOTENCY_KEY_CONFLICT`, `409 INSTALLMENT_IN_ACTIVE_OPERATION` (`installmentIds`), `422 INSTALLMENT_NOT_ELIGIBLE` (`reasons`), `403` |
| `GET /api/v1/operations[?beneficiaryId=]` | `200`: the 100 most recent operations, newest first: `{id, beneficiaryId, status, protocol, assigneeCreditor, installmentIds, totalAmount, rejectionReason, lastIntegrationFailure, createdAt, updatedAt, completedAt}`. No account data |
| `GET /api/v1/operations/{id}` | `200`: status, protocol, destination account, installment snapshots (with original creditor and account), `rejectionReason`, `lastIntegrationFailure`, `consecutiveFailures`, `submissionAttempts`, `nextAttemptAt`, timestamps. `404 OPERATION_NOT_FOUND` |
| `GET /api/v1/operations/{id}/events` | `200`: audit events in write order: `{sequence, type, previousStatus, currentStatus, details, occurredAt}`. `404 OPERATION_NOT_FOUND` |

Errors are always Problem Details (`application/problem+json`) with a `code`:
- **Framework errors:** `400 INVALID_REQUEST` (invalid IDs or body, missing header, malformed UUID or JSON), `404 NOT_FOUND`, `405 METHOD_NOT_ALLOWED`.
- **Business errors:** `403`, `404`, `409`, `422`.
- **Central technical failures:** `504 CENTRAL_TIMEOUT`, `503 CENTRAL_UNAVAILABLE`, `502 CENTRAL_INVALID_SIGNATURE`, `502 CENTRAL_UNEXPECTED_RESPONSE`.

Opt-in and schedule calls are synchronous and not retried automatically; the user can retry safely. `eligible` means `ABERTA` with a deduction date after today (UTC) and not held by an active local operation (`REQUESTED` or `PENDING`).

## Design details
### Portability registration
1. Validate and normalize the request (trimmed text; installment order is irrelevant). Compute a SHA-256 request hash over length-prefixed fields.
2. Look up the Idempotency-Key. An identical request returns the stored operation; a different one is `409`.
3. Check, without a transaction: the beneficiary's opt-in; that no installment is in an active local operation; and that each installment is in the authorized Central schedule, `ABERTA`, with a future deduction date.
4. **Transaction 1:** insert the operation as `REQUESTED` (already claimed by this request), the installment snapshots (`active = true`) and a `REQUESTED` event. Duplicates are stopped by two constraints:
   - the unique idempotency key: the request is then treated as a replay;
   - a partial unique index allowing one active row per installment: `409`.
5. Without a transaction, submit to the Central. The Central Idempotency-Key is the local operation ID, stable for every attempt.
6. **Transaction 2:**
   - On `202`, move to `PENDING` with the protocol and a `SUBMITTED` event.
   - On a technical failure, stay `REQUESTED` with installments reserved, and record `INTEGRATION_FAILURE`. The outcome may be unknown, so nothing is rejected locally.

Operations use optimistic locking (`version`), and every transition is conditional. Timestamps come from a UTC clock with microsecond ticks, and Hibernate's JDBC time zone is UTC.

### Asynchronous confirmation and recovery
A Spring `@Scheduled` task (every second) drives active operations. Its state lives in PostgreSQL, so work survives restarts without extra infrastructure.
- **Claims:**
  - A short transaction selects due, unclaimed (or expired-claim) `REQUESTED`/`PENDING` rows with `FOR UPDATE SKIP LOCKED` and stamps `claim_token` + `claimed_until`.
  - The Central call runs without a transaction.
  - The outcome commits only if the claim is still held, guarded by `version`.
  - After a crash or restart, the claim expires (30 s) and another run resumes the work. The claim duration must exceed the connect and read timeouts; this is checked at startup.
- **`REQUESTED`:** resubmits the stored payload with the same Central key. A `202` with a canonical UUID protocol moves it to `PENDING`; any other protocol could never be polled, so it is an `UNEXPECTED_RESPONSE` failure and the operation stays `REQUESTED`.
- **`PENDING`:** polls `GET /operacoes-portabilidade/{protocol}`.
  - The next check uses `Retry-After`, bounded to [1 s, 1 min], or 2 s by default.
  - `CONFIRMADA`/`REJEITADA` commits in one transaction: `CONFIRMED`/`REJECTED` (the reason, bounded to 1000 characters, is stored on the operation), the reservation release and the event.
  - A status response must name the requested protocol.
- **Failures** (timeout, unavailable, invalid signature, unexpected response, unknown status, or a reused protocol):
  - The status is unchanged and `INTEGRATION_FAILURE` is appended.
  - A retry is scheduled with backoff `2 s × 2^(n−1)`, capped at 1 min.
  - They are retried indefinitely and never become a rejection.
- **Settings** (`operations.processing.*`): `claim-duration` (PT30S), `retry.initial-delay` (PT2S), `retry.multiplier` (2.0), `retry.max-delay` (PT1M), `polling.default-interval` (PT2S), `polling.min-interval` (PT1S), `polling.max-interval` (PT1M), `batch-size` (20), `scheduler-interval` (PT1S).

### HMAC integrity
Every request and response between the API and the Central carries `X-Signature`, an HMAC-SHA256 in lowercase hex:
- **Requests** sign `METHOD\nPATH\nIDEMPOTENCY_KEY\nBODY`.
- **Responses** sign `STATUS\nBODY`.

Both sides verify in constant time (`MessageDigest.isEqual`) before reading anything. The Central refuses unsigned or invalid requests with `401`. The API treats an invalid response signature as `CENTRAL_INVALID_SIGNATURE`, never as a business result. The secret comes only from the environment and must have at least 32 bytes. Contract and reference vector: [docs/central-mock.md](docs/central-mock.md).

### Audit history
- **Events:** `REQUESTED`, `SUBMITTED`, `INTEGRATION_FAILURE`, `CONFIRMED` and `REJECTED`, each written in the same transaction as its state change. A database identity column (`sequence_number`) orders them. It is global, so one operation's sequence can have gaps.
- **Append-only in the database:** triggers reject `UPDATE`, `DELETE` and `TRUNCATE` on `operation_events` for every role. A role able to drop triggers could still bypass this (see [Known limitations](#known-limitations)).
- **Safe details:** messages are purpose-built and never include accounts, payloads, secrets or signatures. They hold installment IDs, the protocol, and the failure kind with a safe message. The Central's rejection reason is untrusted free text, so it is stored on the operation (shown in the detail) and never copied into the append-only events. A sanitizer also removes control characters, masks hexadecimal runs of 32+ characters and caps the length at 500.

### Dashboard
One Portuguese page with four sections:
1. opt-in per agreement and schedule lookup;
2. the schedule with eligibility, where only eligible rows can be selected;
3. the request form: new creditor and destination account;
4. operations, with details, installment snapshots and the event history.

- **Idempotency:** a key (`crypto.randomUUID()`) belongs to one logical submission, identified by a SHA-256 fingerprint of the normalized payload.
  - The key and the fingerprint are kept in `sessionStorage`, never the account data. A retry ("Tentar novamente", another click, or a resubmission after a page reload in the same tab) reuses the key.
  - The key changes when the payload changes, and it is cleared after `202` or on `IDEMPOTENCY_KEY_CONFLICT`, only while it is still the stored key, so a late response for an earlier submission cannot remove a newer submission's key.
  - If storage writes fail (blocked or full), the in-memory copy is used until the page is reloaded.
  - An in-flight guard and a disabled button prevent double submission. At most 50 installments can be submitted, like the API.
- **Status:** `REQUESTED` and `PENDING` both display as "Pendente". The detail polls every 3 s and the list every 5 s while something is pending, without overlapping requests. The history is read after the detail, so a terminal status is never shown with an incomplete history before polling stops. A terminal transition refreshes the list and schedule, and the submission banner disappears. While pending, the banner says whether the submission will be resent (`REQUESTED` with a failure) or only the status check will be repeated (`PENDING` with a failure). Late responses for a previously selected beneficiary are ignored.
- **Feedback:**
  - Business refusals appear as a red "Solicitação recusada" alert, with no retry.
  - Technical failures (`CENTRAL_*`, 5xx, no response) appear as a dashed amber "Falha técnica — é seguro tentar novamente" alert, with a retry.
  - Pending operations with a failure show "Falha de integração recuperável — não é uma rejeição". Central rejections show "Rejeição de negócio" with the reason.
- **Implementation:** React hooks and `fetch`; no router or state library. Plain responsive CSS, labelled controls, live regions, visible focus, and text badges, so status never relies on color alone.

## Central simulation
Outcomes are deterministic per seeded beneficiary:
- `BEN-001` confirms (`CONV-001`, `CONV-002`).
- `BEN-002` rejects (`CONV-003`).
- `BEN-003` delays its first `202` beyond the API read timeout after committing it (`CONV-004`). This simulates a lost response; the replay with the same key returns the original protocol immediately.

Decisions happen `CENTRAL_DECISION_DELAY` after acceptance (default 10 s). Confirmation transfers the installments' receiving account to the new creditor; rejection keeps it. Ineligible requests are accepted with `202` and rejected immediately with a reason. Unavailability is simulated by stopping the container. Seed data, endpoints and the HMAC contract: [docs/central-mock.md](docs/central-mock.md).

## Architectural decisions and trade-offs
| Decision | Why | Cost / trade-off |
|---|---|---|
| Durable database-backed scheduler (claims with `SKIP LOCKED`, leases, `version`) instead of a message broker | Recovery after restarts and safe concurrency with no extra infrastructure | Polling latency (1 s tick) and claim rules to maintain; throughput is bounded by the database |
| `REQUESTED` committed before the Central call; the Central key is the local operation ID | A lost `202` is recoverable: resubmission with the same key returns the same protocol | An operation can stay `REQUESTED` while the Central is unreachable; it is retried, never rejected |
| No database transaction around HTTP calls | No connection held during remote latency; short locks | Outcomes must be guarded by the claim token and `version` |
| Uncertain failures retried indefinitely with capped backoff | Never fabricates a rejection after an unknown outcome | No dead-letter or alerting; a permanently broken integration retries every minute |
| Independent Central mock over real HTTP with its own database | Real network, signature and fault boundaries; deterministic scenarios | A second application to run; not a model of a real Central |
| HMAC header instead of a body signature field (allowed adaptation) | Covers method, path, key and raw body for requests and responses; simple to verify | Shared secret, no replay window or key rotation |
| One PostgreSQL instance, two databases and roles | Logical isolation with a light footprint | Not physical isolation |
| Database triggers for append-only audit | Enforced for every role, not only application code | Bypassed by a role able to drop triggers |
| Eligibility checked against the Central's schedule at submission | The Central is the source of truth for installments | Opt-in, schedule and submission need the Central to be available |
| Tests with Testcontainers and a signed HTTP stub rather than mocks | Exercise SQL constraints, locking and the real HTTP/HMAC path | Docker required; slower than unit tests. Mockito (from the approved baseline) turned out unnecessary |
| Frontend without router or state library | One page with local state; fewer dependencies | State lives in `App` and components; a larger UI would need more structure |

## Known limitations
- Simulation only: no real Central, authentication or user identity. The dashboard is open to anyone who can reach `127.0.0.1:3000`, and the API trusts the beneficiary ID it receives.
- HMAC uses one shared secret, with no timestamp or nonce (no replay protection) and no rotation. `Retry-After` is not covered by the signature; its value is bounded instead.
- Opt-in is per agreement, and the schedule lists only authorized agreements. There is no revocation.
- The list returns the newest 100 operations without pagination. Polling intervals in the UI are fixed.
- Failures are retried indefinitely, with no dead-letter queue, metrics or alerting.
- Audit append-only enforcement relies on triggers; production would separate the migration owner from a restricted application role.
- The Central's rejection reason is free text stored (bounded) on the operation and shown in its detail, so it is not redacted; it is not copied into audit events.
- Changing the Central's idempotency hash format (F09) means replays of operations registered by an older Central version would be conflicts; the mock should start from a fresh database (`docker compose down -v`) after upgrading.
- Event details, ineligibility reasons and the Central's rejection reason are shown as returned by the API (English for API-generated text) under Portuguese summaries.
- The browser keeps the idempotency key per tab (`sessionStorage`); another tab or a new browser session starts a new logical submission. The backend still prevents two active operations for the same installment. After a reload, installments already held by the stored operation are shown as not eligible, and the operation appears in the list.
- The stored fingerprint is an unsalted SHA-256 of the payload. It contains no account data, but low-entropy fields could in principle be guessed by someone with access to that browser tab's storage.
- `crypto.randomUUID` and `crypto.subtle` need a secure context (HTTPS or `localhost`), which is how the stack is exposed.
- No end-to-end browser test is committed. The browser checks recorded in the AI harness were run with a throwaway script.

## Future improvements
- Authentication and authorization for the dashboard and API, binding the beneficiary to the authenticated user.
- HMAC with timestamp and nonce (replay protection), key identifiers for rotation, or mTLS; secrets from a secret manager.
- A dead-letter state after a retry budget, with metrics (pending age, failure rate), alerting and structured logs with correlation IDs.
- Pagination and filters for operations; Server-Sent Events instead of polling if latency matters.
- Separate migration and application database roles; read-only audit role.
- Consent revocation and expiry; Central webhooks as an alternative to polling.
- A committed browser end-to-end suite (e.g. Playwright) running against Compose in CI.

## Dependencies
| Dependency | Version | Rationale |
|---|---|---|
| Spring Boot (parent/BOM) | 4.2.1 | Latest stable 4.x; manages the versions below |
| Starters | webmvc, data-jpa, flyway, actuator | REST, JPA, migrations, health endpoint |
| Flyway (+ `flyway-database-postgresql`) | 12.11.0 | Managed by Boot; PostgreSQL support is a separate module |
| PostgreSQL JDBC driver | 42.7.15 | Managed by Boot |
| Testcontainers (`testcontainers-postgresql`) + `spring-boot-testcontainers` | 2.0.5 | Managed by Boot; tests run against real PostgreSQL |
| Maven wrapper / Maven | 3.3.4 / 3.9.12 | Reproducible builds without a local Maven |
| PostgreSQL image | 18-alpine | Current major version |
| React / React DOM | 19.3.1 | From the official `create-vite` 9.4.1 `react-ts` template |
| Vite / `@vitejs/plugin-react` | 8.4.4 / 6.3.1 | Template default |
| TypeScript | 7.0.2 | Template default |
| oxlint | 1.98.0 | Template default linter |
| Vitest / jsdom | 5.1.2 / 31.3.0 | Frontend tests (dev only); Vitest reuses the Vite config |
| `@testing-library/react` / `@testing-library/dom` | 16.3.3 / 10.4.2 | Render components and query them by accessible role and label (dev only) |
| Runtime images | eclipse-temurin:25-jre, node:22-alpine (build), nginx:1.29-alpine | |

No other runtime libraries are used. The HTTP client is the JDK `HttpClient`, HMAC uses the JDK `Mac`, JSON is handled by Jackson via Boot, and the browser uses native `fetch` and Web Crypto.

## AI-assisted development
The project used ChatGPT for planning, specifications and prompt coordination, Claude Code for incremental implementation and corrective maintenance, and OpenAI Codex for independent code review and verification. Lucas Oliveira retained technical approval and release control. The final independent verdict was READY after all 12 findings were resolved.

- [AI-assisted development history](docs/ai-development-history.md): roles, chronology, findings and final validation evidence.
- [AI harness and handoff](docs/ai-harness.md): actual prompts, decisions, commands, results (including failures) and limitations.
- [Agent instructions](AGENTS.md): shared engineering constraints and quality gates.
