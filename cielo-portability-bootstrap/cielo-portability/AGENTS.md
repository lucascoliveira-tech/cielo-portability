# Engineering instructions

Read `docs/specifications.md` and `docs/architecture.md` before making changes. The technical owner has approved the stack and architecture. The original challenge takes precedence if a discrepancy is discovered.

- Keep it simple: KISS, YAGNI, pragmatic SOLID. No extra services, dependencies, features or refactors outside the current task.
- Implement one backlog item at a time. Review the current Git state and existing tests first. Preserve unrelated changes.
- Use Java 25, Spring Boot 4, React/TypeScript, PostgreSQL and Docker Compose. Keep business rules separate from infrastructure; avoid interfaces and layers without a concrete purpose.
- Use meaningful names, records for suitable immutable DTOs, BigDecimal for money, explicit transactions and database constraints. Never commit secrets or real personal data.
- Validate every applicable acceptance criterion; run targeted tests and then relevant builds. Do not claim tests ran if they did not.
- Keep the UI clear and usable, including loading, empty, error and business rejection states. Do not add a state management library without a real need.
- Record actual prompts, significant outcomes, test commands/results, limitations and human reviews in `docs/ai-harness.md`. Never invent evidence.
- Flag ambiguity or significant architecture changes before proceeding. Use documented assumptions for routine implementation.
- At the end of each task, report changed files, verification and outstanding issues; update the handoff log. Do not push or publish without the owner's authorization.
- Claude Code is the primary implementation tool; Codex may continue from the same repository. Resume from the latest handoff, not from scratch.
