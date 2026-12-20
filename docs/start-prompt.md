# Start the application — AI prompt

Use this prompt with Claude Code or Codex from the repository root. It is intended for local manual acceptance after implementation, not for additional development.

## Prompt

Read AGENTS.md, README.md, compose.yaml and .env.example.

Start the existing application locally using Docker Compose, without changing the source code.

1. Confirm the current repository root, check Git status, and verify Docker and Docker Compose are available and the daemon is running.
2. If .env exists, preserve it. Check required variable names and minimum HMAC secret length without displaying secret values. If .env is missing and the project's database volume already exists, stop and ask for the existing credentials rather than creating incompatible new credentials. Otherwise create a local .env from .env.example, using distinct random local database passwords and a random shared HMAC secret of at least 32 bytes. Ensure .env is ignored by Git. Do not print or commit credentials.
3. Run `docker compose config --quiet`. Start the stack with `docker compose up -d --build --wait`.
4. Run `docker compose ps` and verify the dashboard at http://localhost:3000, the backend at http://localhost:8080/actuator/health and the Central mock at http://localhost:8081/actuator/health. Verify frontend HTTP accessibility directly; the frontend does not define a Compose healthcheck.
5. If a check fails, report the concrete error and relevant sanitized logs. Ask before deleting volumes, changing secrets, modifying files or stopping unrelated containers.

Do not run the mutating smoke-test script automatically; it creates operations and temporarily stops the Central. Do not run `down -v`, reset the database, expose ports publicly, change source files, commit or push. Leave the stack running so the owner can manually validate the application.

Report actual startup commands, service status, validation results and the dashboard URL. Never claim a service is healthy without evidence.

## Manual alternative (existing valid .env)

```bash
docker compose config --quiet
docker compose up -d --build --wait
docker compose ps
curl -fsS http://localhost:8080/actuator/health
curl -fsS http://localhost:8081/actuator/health
curl -fsS -o /dev/null -w '%{http_code}\n' http://localhost:3000/
```

Open http://localhost:3000 and follow the [sample workflow](../README.md#sample-workflow). To stop without removing the database volume, use `docker compose down`.
