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
Current task: F02 — Central mock and reproducible simulation. Status: implemented and verified locally, awaiting human review (not committed). F01 was committed by the owner as `eb3a4db`.
Next action: after human review and commit, run F03 — Opt-in and schedule query in the portability API. Its Central adapter must follow the HMAC contract in `docs/central-mock.md`, and the backend will need `CENTRAL_HMAC_SECRET` and the Central base URL.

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
