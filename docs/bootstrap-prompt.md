# F01 — Claude Code prompt

Read AGENTS.md, docs/specifications.md, docs/architecture.md and docs/ai-harness.md.

Implement only F01 (Project Bootstrap) using the approved Java 25 + Spring Boot 4 + Maven, React + TypeScript and PostgreSQL stack. Create backend/, central-mock/ and frontend/ projects and a minimal Docker Compose environment with separate database boundaries. Include Flyway/JPA configuration where appropriate, a minimal health check, safe local development settings and an .env.example if needed. No business logic, extra infrastructure, unapproved dependencies or unrelated changes.

Select compatible stable dependency versions and document them. Verify that both Java projects build, the frontend builds, and Compose configuration is valid. If tools or network access prevent a check, report the exact blocker instead of claiming success. Update README with the verified bootstrap commands and docs/ai-harness.md with this prompt, actual outcomes, and the next task. Stop after F01 for human review; do not push or publish.
