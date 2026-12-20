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
Current task: F01 — Project Bootstrap. Status: implemented and verified locally, awaiting human review (not committed).
Next action: after human review and commit, run F02 — Central mock and reproducible simulation. Before that, finalize the concrete HMAC signature contract, as the architecture requires.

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
