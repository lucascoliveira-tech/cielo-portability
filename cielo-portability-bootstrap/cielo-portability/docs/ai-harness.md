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
Current task: F01 — Project Bootstrap. Status: not started.
Next action: run the bootstrap prompt with Claude Code in the repository root.

For each implementation session append a short entry:
- Date, tool and actual prompt (or link to a committed prompt).
- Relevant decisions and files changed.
- Commands actually executed and their results (including failures).
- Remaining gaps, next task and human review status.

When switching tools: read AGENTS.md, specs, architecture and this log; inspect git status/diff and recent commits; resume the next unfinished task and preserve working code. Never report a planned action as completed.
