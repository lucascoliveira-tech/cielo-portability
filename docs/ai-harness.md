# AI harness and handoff

## Tools and restrictions
Primary implementation: Claude Code. Fallback: Codex when Claude usage limit is reached. Planning and specification support: ChatGPT. Shared instructions: AGENTS.md; CLAUDE.md imports that file. Human owner: Lucas Oliveira. Follow the approved specs, keep tasks small, avoid unnecessary dependencies, and report actual verification.

## Recorded planning
- ChatGPT compared the approved design with the source challenge and drafted the initial specs, architecture and agent instructions.
- Human approved the stack, pragmatic hexagonal architecture, independent Central mock, durable polling, idempotency and business rules during planning.
- Human requested a simple, independent project; no Imperium framework or additional agent orchestration.
- Human selected Claude Code first, Codex for continuity.
- Source check: the original challenge includes assignee creditor, destination account, signed messages, async protocol, error display, append-only audit and tests. These are represented in the baseline.
- No source code has been generated or executed. No build or test results exist yet.

## Handoff
Current task: F04 — Portability registration and idempotency (API). Status: implemented and verified locally, awaiting human review (not committed). F03 was committed by the owner as `fce9f4b`.
Next action: after human review and commit, run F05 — Asynchronous confirmation and recovery. It needs a durable scheduler that claims due operations. It resubmits REQUESTED operations with the same key (`operation.centralIdempotencyKey()`) and capped exponential backoff via `next_attempt_at` and `submission_attempts`. It polls PENDING operations (respecting `Retry-After`) and records CONFIRMED/REJECTED with events, setting `operation_installments.active = false` on terminal states. It must recover after restart.

For each implementation session append a short entry:
- Date, tool and actual prompt (or link to a committed prompt).
- Relevant decisions and files changed.
- Commands actually executed and their results (including failures).
- Remaining gaps, next task and human review status.

When switching tools: read AGENTS.md, specs, architecture and this log; inspect git status/diff and recent commits; resume the next unfinished task and preserve working code. Never report a planned action as completed.

## Session log

### 2026-12-20 — F01 Project Bootstrap (Claude Code, Opus 5.5)
Prompt (user): "Read AGENTS.md and docs/bootstrap-prompt.md. Execute F01 only, following the approved specifications and architecture. Keep the implementation simple. Avoid overengineering and unnecessary dependencies. Run the required validations, update the AI harness with actual results, and stop for human review. Do not commit or push changes." The F01 prompt itself is committed in `docs/bootstrap-prompt.md`.

Decisions:
- Spring Boot 4.2.1 (latest stable 4.x on Maven Central at the time); Boot 4 modular starters: webmvc, data-jpa, flyway, actuator; `flyway-database-postgresql`, PostgreSQL driver. Test: `spring-boot-starter-webmvc-test`, `spring-boot-testcontainers`, Testcontainers 2.0.5 PostgreSQL. All versions are managed by the Boot BOM. Maven wrapper 3.3.4 (only-script), Maven 3.9.12.
- Health check: Actuator `/actuator/health` only (no other endpoints exposed). It includes the database check.
- Database boundaries: one `postgres:18-alpine` container; an init script creates the `portability` and `central` databases, each owned by its own login role, with PUBLIC connect revoked. Each app has its own Flyway location (empty for now) and `ddl-auto: validate`, `open-in-view: false`.
- Secrets: passwords only from environment; `.env.example` has placeholders; Compose fails with a clear message if they are not set. Host ports bound to 127.0.0.1.
- Frontend: official `create-vite` 9.4.1 `react-ts` template (React 19.3.1, Vite 8.4.4, TypeScript 7.0.2, oxlint). Demo content removed and replaced with a placeholder page. Vite dev proxy and nginx forward `/api` to the backend.
- Packages: `dev.challenge.portability` (backend), `dev.challenge.central` (central-mock). No business code, no migrations yet.

Files: `compose.yaml`, `.env.example`, `docker/postgres/init-databases.sh`, `backend/**`, `central-mock/**`, `frontend/**`, `README.md`, `docs/ai-harness.md`.

Commands executed and results (JAVA_HOME set to Temurin 25.0.4; the machine's default `java` is 17):
- `backend: ./mvnw -B verify`: BUILD SUCCESS, Tests run: 1, Failures: 0 (Testcontainers PostgreSQL 18; health status UP; Flyway validated 0 migrations).
- `central-mock: ./mvnw -B verify`: BUILD SUCCESS, Tests run: 1, Failures: 0.
- `frontend: npm install`: 0 vulnerabilities; `npm run build`: success; `npx oxlint`: exit 0. (The first `npm install` was moved to the background. When checked, it had no output yet and `node_modules` was absent, so it was rerun in the foreground and succeeded. The background run later also finished with exit code 0 and 0 vulnerabilities.)
- `docker compose --env-file .env.example config --quiet`: valid. Without the env file it fails, as intended, with "required variable ... is missing a value".
- `docker compose -p f01check --env-file .env.example up -d --build --wait`: PostgreSQL reported healthy and the three app containers were running (Compose printed "Healthy" for all four, but the apps define no healthcheck). Backend and central `/actuator/health`: `{"status":"UP"}`. Frontend `/` served the app. `localhost:3000/api/x` returned the backend's Spring JSON 404, so the proxy works. `pg_database` showed `portability|portability` and `central|central`. Connecting as `portability` to `central` was refused: "User does not have CONNECT privilege". Stack removed with `down -v --rmi local`.

Limitations and gaps: no business logic, schema or API endpoints (by design). Compose does not define application healthchecks. Central integration settings (base URL, HMAC shared secret) are deferred to F02/F04, after the signature contract is finalized. Testcontainers tests require a running Docker daemon.
Human review: pending.

### 2026-12-20 — F02 Central mock (Claude Code, Opus 5.5)
Prompt (user): "Read AGENTS.md, docs/specifications.md, docs/architecture.md and docs/ai-harness.md. Implement F02 only: the independent Central Mock. Requirements: Implement the four approved REST endpoints. Use PostgreSQL and Flyway with fictional seed data. Implement beneficiary authorization and installment eligibility. Persist idempotency keys and prevent duplicate operations, including concurrent requests. Return HTTP 202 with a protocol and simulate asynchronous confirmation or rejection with configurable delays. Update receiving accounts only after confirmation. Provide deterministic timeout and rejection scenarios. Define and document a simple HMAC-SHA256 contract using the X-Signature header, covering requests and responses. Use an environment-provided secret and constant-time signature comparison. Write automated tests for critical scenarios. Keep the implementation simple. Do not add unnecessary dependencies or abstractions. Run all relevant validations and update the documentation and AI harness with actual results. Do not implement F03, modify unrelated components, commit or push. Stop for human review."

Decisions (documented in `docs/central-mock.md`; routine assumptions open to owner review):
- HMAC contract: request message `METHOD\nPATH\nIDEMPOTENCY_KEY\nBODY`, response message `STATUS\nBODY`, lowercase hex in `X-Signature`, secret `CENTRAL_HMAC_SECRET` (at least 32 bytes, required at startup), `MessageDigest.isEqual`. Implemented as one servlet filter that verifies requests and signs all responses, including errors. Not covered: other headers (`Retry-After`), replay prevention, key rotation.
- Scenarios are deterministic per seeded beneficiary: `BEN-001` CONFIRM, `BEN-002` REJECT, `BEN-003` TIMEOUT. TIMEOUT delays only the first 202, after commit, to simulate a lost response. Delays come from `CENTRAL_DECISION_DELAY` (default PT10S) and `CENTRAL_TIMEOUT_RESPONSE_DELAY` (default PT15S).
- Well-formed but ineligible requests return 202 + protocol and are stored as REJEITADA immediately with a reason, so the API sees one asynchronous flow. Structural errors return 400.
- Repeated authorization returns 200 with the existing ID (201 only when created). Status endpoint returns 200 with `Retry-After` while PENDENTE (not 204). The schedule also returns `credor` and `contaRecebimento` so that the effect of a confirmation is visible, and shows `EM_PORTABILIDADE` for reserved installments.
- Concurrency: unique `idempotency_key` + catch-and-replay for same-key races; `SELECT ... FOR UPDATE` in ID order + `installments.reserved_by` for installment reservation; `FOR UPDATE SKIP LOCKED` claim + guarded state transitions for single decision.
- Package-by-feature (`beneficiary`, `operation`, `signature`) without ports/adapters: the mock is a test double, and the hexagonal structure applies to the portability API. No new dependencies; validation is done manually instead of adding `spring-boot-starter-validation`.

Files: `central-mock/**` (migrations V1 schema, V2 fictional seed; entities, repositories, services, controllers, signature filter; tests), `compose.yaml` (central-mock env only), `.env.example`, `docs/central-mock.md` (new), `docs/architecture.md` (one link line), `README.md`, `docs/ai-harness.md`. Backend and frontend untouched.

Commands executed and results (JAVA_HOME = Temurin 25.0.4):
- `central-mock: ./mvnw -B -q compile`: success.
- `central-mock: ./mvnw -B verify`: BUILD SUCCESS, Tests run: 28, Failures: 0, Errors: 0 (SignatureFilterTest 6, HmacSignerTest 4, CentralMockApplicationTest 1, BeneficiaryApiTest 4, OperationApiTest 13). Passed on the first run.
- `central-mock: ./mvnw -B test` repeated 3 more times: 28/28 each time. The only WARN logs are the expected duplicate-key errors from the concurrent same-key test (9 per run), which shows the race path is exercised.
- HmacSignerTest compares the signer with an independent reference computed with `openssl dgst -sha256 -hmac`.
- `docker compose --env-file .env.example config --quiet`: valid.
- `CENTRAL_DECISION_DELAY=PT3S docker compose -p f02check --env-file .env.example up -d --build --wait postgres central-mock`: healthy. A curl/openssl script (independent of the Java signer) checked: unsigned request 401; authorize 201; schedule 200; submit 202; status PENDENTE with `Retry-After: 3`; after 5 s status CONFIRMADA; PAR-0102 moved to the new creditor and account. All response signatures were valid. TIMEOUT scenario: first POST timed out on the client after 2 s (curl exit 28); replay with the same key returned the same protocol 202 in about 5 ms. No errors in the container logs. Stack removed with `down -v --rmi local`.
- Backend and frontend were not rebuilt (unchanged).

Limitations and gaps: no scenarios for malformed responses or invalid response signatures from the Central. Those API error paths will need stubbed responses in F05/F06 tests. Unavailable Central is simulated by stopping the container. Eligibility uses the JVM's default time zone for "today". Seed deduction dates (June–August 2027) become ineligible once they pass. The decision batch runs in one transaction.
Human review: pending.

### 2026-12-20 — F03 Opt-in and schedule query (Claude Code, Opus 5.5)
Prompt (user): "Read AGENTS.md, the approved specifications, architecture, central-mock contract and AI harness documentation. Implement F03 only in the backend: Register beneficiary authorization through the Central Mock. Persist the authorization and external identifier. Handle repeated authorization requests consistently. Consult the discount schedule only for authorized beneficiaries and agreements. Implement the HTTP client using the documented HMAC contract. Verify response signatures before processing responses. Handle timeouts, unavailable Central, invalid signatures and unexpected responses. Use Flyway migrations and automated integration tests. Keep the implementation simple and reuse the approved architecture. Run validations, update the documentation and AI harness, and stop for human review. Do not implement F04, commit or push."

Decisions (routine assumptions open to owner review):
- Pragmatic hexagonal layout in `backend`: `domain` (Authorization entity + Spring Data repository, ScheduledInstallment with the eligibility rule), `application` (AuthorizationService, `CentralGateway` port, failure and business exceptions), `adapter.central` (JDK `HttpClient` gateway, HmacSigner, CentralProperties), `adapter.web` (controllers, Problem Details handler). The port is the one interface; it keeps HTTP/HMAC out of the use cases.
- HmacSigner is copied unchanged from central-mock: the applications are deployed independently, and a shared module would be extra build structure. Both copies are checked against the same `openssl` reference value.
- HTTP client: JDK `java.net.http.HttpClient` (no new dependency), HTTP/1.1, connect timeout PT2S, request timeout PT5S (configurable). The exact request bytes are signed. The response signature is verified before the status or body is read. Mapping: connect timeout, refused connection or I/O error, and 502/503/504 map to UNAVAILABLE; request timeout maps to TIMEOUT; a bad or missing signature maps to INVALID_SIGNATURE; any other status, invalid JSON or incomplete fields map to UNEXPECTED_RESPONSE. A badly signed business error (for example 404) is not trusted as a business outcome.
- Opt-in: a stored pair returns 200 without calling the Central. A new pair calls the Central outside any DB transaction, then inserts. Concurrent inserts resolve via the unique `(beneficiary_id, agreement_id)` constraint, and the Central returns the same ID for the pair. No automatic retry for these synchronous calls; the user can retry safely.
- Schedule: 403 without a local authorization (the Central is not called). Otherwise the Central schedule is filtered to locally authorized agreements, with `eligible` = ABERTA and deduction date after today (JVM default time zone). Exclusion of installments in active local operations is left to F04.
- IDs are validated as 1–20 letters, digits or hyphens, so the signed path always equals the path the Central sees. Validation is manual; no new validation dependency.
- Errors: Problem Details with a `code` property. Technical: 504 CENTRAL_TIMEOUT, 503 CENTRAL_UNAVAILABLE, 502 CENTRAL_INVALID_SIGNATURE, 502 CENTRAL_UNEXPECTED_RESPONSE. Business: 400, 403 BENEFICIARY_NOT_AUTHORIZED, 404 AGREEMENT_NOT_FOUND. Failures are logged with the safe message only.

Files: `backend/src/main/**` (V1 migration `authorizations`; domain, application and adapter classes; `application.yml` central settings), `backend/src/test/**` (Testcontainers config, JDK HttpServer Central stub, integration base class, adapter and API tests, HmacSigner test), `compose.yaml` (backend `CENTRAL_BASE_URL`, `CENTRAL_HMAC_SECRET`), `README.md`, `docs/ai-harness.md`. Central mock and frontend untouched.

Commands executed and results (JAVA_HOME = Temurin 25.0.4):
- `backend: ./mvnw -B -q compile`: success.
- `backend: ./mvnw -B verify`: BUILD SUCCESS, Tests run: 26, Failures: 0, Errors: 0 (PortabilityApplicationTest 1, ScheduleApiTest 5, AuthorizationApiTest 6, HttpCentralGatewayTest 10, HmacSignerTest 4). Passed on the first run; `./mvnw -B test` repeated twice: 26/26 each time.
- `docker compose --env-file .env.example config --quiet`: valid.
- `docker compose -p f03check --env-file .env.example up -d --build --wait` (all services). Through nginx on :3000 with curl: schedule before opt-in 403 BENEFICIARY_NOT_AUTHORIZED; opt-in 201 with the Central's ID; repeat 200 with the same record; wrong agreement 404 AGREEMENT_NOT_FOUND; schedule 200 with 4 CONV-001 installments (PAR-0101 `eligible:false`, others true); DB row holds the external ID; with central-mock stopped, schedule 503 CENTRAL_UNAVAILABLE.
- Secret mismatch: the first attempt was invalid. `up backend` also recreated central-mock with the overridden secret, so both matched and the call returned 200. Repeated with `up --no-deps backend` and a different secret: opt-in returned 502 CENTRAL_INVALID_SIGNATURE, and the backend log shows "INVALID_SIGNATURE ... (status 401)". The Central rejected the request, and its signed 401 failed verification with the backend's secret. Stack removed with `down -v --rmi local`.

Limitations and gaps: no automatic retry for opt-in/schedule calls (retries with backoff are planned for operation submission and polling in F04/F05). "Today" uses the JVM default time zone. The Problem `code` values are not yet consumed by the frontend (F07). No audit events for opt-in; the specs define audit for operations (F06).
Human review: pending.

### 2026-12-20 — F04 Portability registration and idempotency (Claude Code, Opus 5.5)
Prompt (user): "Read AGENTS.md and all relevant specifications, architecture, Central contract and AI harness documentation. Implement F04 only in the backend: Implement POST /api/v1/operations. Validate authorization, ownership and installment eligibility. Persist the operation as REQUESTED before calling the Central. Enforce idempotency using a unique database constraint and normalized request hash. Return the existing operation for identical retries and HTTP 409 for conflicting payloads. Prevent concurrent active operations involving the same installment. Submit the operation to the Central using the existing signed HTTP client and a stable idempotency key. Persist the protocol and transition to PENDING upon acceptance. Preserve recoverable state after uncertain integration failures. Use explicit transaction boundaries. Do not hold database transactions open during external HTTP calls. Standardize date handling with an explicit UTC timezone. Test idempotency, concurrency, eligibility and integration failures. Keep the implementation simple. Leave automatic retry, polling and terminal confirmation to F05. Run validations, update documentation and AI harness, and stop for human review. Do not commit or push."

Decisions (routine assumptions open to owner review):
- Schema V2: `portability_operations` (unique idempotency key, SHA-256 request hash, status check, unique protocol, `submission_attempts`, `next_attempt_at`, `last_failure`, `version`, and a check that only REQUESTED lacks a protocol); `operation_installments` (snapshot plus `active`, with a partial unique index `uk_operation_installments_active` on `installment_id WHERE active`); `operation_events` (REQUESTED, SUBMITTED, INTEGRATION_FAILURE; previous/current status; safe details). DB-level append-only enforcement and the events endpoint are left to F06.
- Transactions: explicit `TransactionTemplate`. The schedule lookup and the Central call run outside transactions. Transaction 1 inserts REQUESTED + installments + event; transaction 2 records the PENDING transition or the failure, each with its event. A test reads the row from another connection while the Central stub is handling the request and sees REQUESTED.
- Idempotency: unique key + normalized hash (trimmed text, sorted installment IDs, length-prefixed fields). A same-key race resolves through the unique violation (constraint name checked) and becomes a replay. An identical retry returns the stored operation and never calls the Central again, even while REQUESTED: resubmission is F05's job, which avoids concurrent duplicate submissions.
- The stable Central Idempotency-Key is the local operation ID, so every attempt of one operation sends the same key and the same sorted payload.
- Uncertain failures (timeout, unavailable, invalid signature, unexpected response) return 202 with `status: REQUESTED` and `lastIntegrationFailure` (e.g. `CENTRAL_TIMEOUT`). The installments stay reserved and nothing is rejected locally.
- Errors: 409 IDEMPOTENCY_KEY_CONFLICT; 409 INSTALLMENT_IN_ACTIVE_OPERATION (local check first, repeated in transaction 1 and backed by the index); 422 INSTALLMENT_NOT_ELIGIBLE with per-installment `reasons` (not in the authorized schedule, not open/future, including the Central's EM_PORTABILIDADE); 403; 400 for validation (Idempotency-Key of 1–100 visible ASCII characters, 1–50 unique installments, creditor 1–100 characters, bank 3 digits, branch 1–10 digits, account digits plus an optional check digit).
- UTC: a `Clock` bean (`Clock.tick(Clock.systemUTC(), 1 µs)`) used for all instants and "today", including the F03 authorization timestamp and schedule eligibility; `hibernate.jdbc.time_zone: UTC`. The schedule's `eligible` also excludes locally active installments (F03 code adjusted).

Files: `backend/src/main/**` (V2 migration; domain: PortabilityOperation, OperationInstallment, OperationEvent, enums, repositories, embeddable ReceivingAccount; application: OperationService, OperationCommand, CentralSubmission, OperationView, exceptions, CentralGateway.submitOperation, AuthorizationService.requireAuthorized/scheduleWithEligibility; adapter: HttpCentralGateway.submitOperation, OperationController, handler mappings, ScheduleController; TimeConfig; application.yml), `backend/src/test/**` (OperationApiTest, gateway submission tests, stub records Idempotency-Key and supports an in-flight hook, base class truncates tables), `README.md`, `docs/ai-harness.md`.

Commands executed and results (JAVA_HOME = Temurin 25.0.4):
- `backend: ./mvnw -B verify`: BUILD SUCCESS, Tests run: 41, Failures: 0 (OperationApiTest 13, HttpCentralGatewayTest 12, AuthorizationApiTest 6, ScheduleApiTest 5, HmacSignerTest 4, PortabilityApplicationTest 1). Passed on the first run; `./mvnw -B test` repeated twice: 41/41. Logs show both race paths exercised in each run: 7x `uk_operations_idempotency_key` and 7x `uk_operation_installments_active`.
- Full Compose stack (`-p f04check --env-file .env.example`) against the real Central mock, through nginx: submit 202 PENDING with protocol and snapshot; identical retry (reordered installments) returns the same ID in 6 ms; different payload 409; ineligible PAR-0101/PAR-0201 422 with reasons; schedule shows reserved installments `eligible:false`; BEN-003 TIMEOUT scenario 202 REQUESTED `lastIntegrationFailure: CENTRAL_TIMEOUT` after 5 s, while the Central shows PAR-0401 as EM_PORTABILIDADE (a real unknown outcome, kept recoverable); events REQUESTED -> SUBMITTED and REQUESTED -> INTEGRATION_FAILURE in UTC.
- That run surfaced two issues, both fixed: (1) a locally active installment got 422 (Central EM_PORTABILIDADE) instead of 409, so the local active check now runs before the schedule lookup; (2) `updatedAt` in responses had nanoseconds while PostgreSQL stores microseconds, so the clock now ticks in microseconds. Re-run: 41/41 tests, race paths still exercised. Rebuilt the stack: the active installment gets 409 INSTALLMENT_IN_ACTIVE_OPERATION, timestamps have microsecond precision, and the backend logged no errors. Stack removed with `down -v --rmi local`.

Limitations and gaps: no automatic resubmission of REQUESTED operations and no polling of PENDING ones (F05). Until then a confirmed Central operation stays PENDING locally and its installments stay reserved (observed in the e2e run). No GET endpoints for operations or events yet (F06/F07). Append-only events are not yet enforced in the DB (F06). The Central mock still uses the JVM default zone for its "today" (UTC in the container image).
Human review: pending.
