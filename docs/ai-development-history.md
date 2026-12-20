# AI-assisted development history

**Project:** Payroll Deduction Portability Platform  
**Technical owner:** Lucas Oliveira  
**Period:** December 18–20, 2026  
**Scope:** Technical challenge, fictional data and independent Central simulation.

This document summarizes how AI was used throughout the project. The detailed session records, actual prompts, commands, failures and implementation outcomes are in [AI harness and handoff](ai-harness.md). This is a retrospective based on the planning conversation, repository history, Claude Code session reports and Codex review reports relayed by the owner; it is not a verbatim export of all conversations.

## Responsibilities

| Participant | Role | Contribution |
|---|---|---|
| Lucas Oliveira | Human technical owner | Chose and approved the stack, architecture and business assumptions; directed the agents, reviewed reports and controlled commits and delivery. |
| ChatGPT | Planning and technical coordination | Compared the challenge with the proposed requirements, drafted specifications and agent instructions, designed the backlog, prepared implementation and review prompts, evaluated reports and prioritized corrections. |
| Claude Code (Opus 5.5) | Primary implementation agent | Implemented each approved feature, wrote and ran tests, exercised the Compose stack, recorded actual results and corrected defects found during reviews. |
| OpenAI Codex | Independent reviewer | Reviewed the repository without changing files, reproduced defects, independently executed relevant test suites and issued delivery verdicts. |

Codex was initially selected as a fallback for Claude usage limits. In practice its documented role was independent code review and verification, not primary implementation. ChatGPT's intermediate approvals were based on Claude's reports, not independent execution of tests.

## Engineering approach

The owner requested **less is more**: solve the problem with the smallest maintainable architecture, avoid overengineering and do not introduce infrastructure without a justified need. The project used Spec-Driven Development (SDD), a lightweight AI harness and human-controlled quality gates, rather than a custom agent orchestrator.

- [Specifications](specifications.md) and [architecture](architecture.md) established the requirements, acceptance criteria and approved decisions before implementation.
- [AGENTS.md](../AGENTS.md) is the shared instruction file; [CLAUDE.md](../CLAUDE.md) imports it.
- Each prompt limited the agent to a single backlog item, required evidence of executed checks and asked it to stop for human review without committing or pushing.
- [AI harness](ai-harness.md) persisted the context and handoff across tools, including unsuccessful attempts and known limitations.
- Git preserved the incremental implementation history. The technical owner retained approval and publication control.

The approved baseline was Java 25, Spring Boot 4, React, TypeScript, PostgreSQL and Docker Compose, with pragmatic hexagonal architecture, a separate HTTP Central mock, HMAC, database-backed scheduling and an append-only audit trail.

## Chronological record

| Phase | AI involvement | Output / evidence |
|---|---|---|
| Planning (Dec 18) | ChatGPT + owner | Requirements and business rules consolidated against the original case; stack, architecture and REST contracts approved; initial docs and bootstrap prompt prepared. |
| F01 — Bootstrap | Claude Code | Java and React projects, isolated database roles, Compose, build and health checks. |
| F02 — Central mock | Claude Code | Four Central endpoints, deterministic confirmation/rejection/lost response, HMAC and idempotency; 28 Central tests. |
| F03 — Authorization and schedule | Claude Code | Opt-in, authorized agenda, HTTP client, signature validation and explicit integration errors; 26 backend tests. |
| F04 — Portability and idempotency | Claude Code | Durable REQUESTED state, transactional reservation, stable Central key and recoverable unknown outcomes; 41 backend tests. |
| F05 — Asynchronous confirmation | Claude Code | Database-backed scheduler, leases, bounded exponential backoff, restart recovery and atomic terminal transitions; 56 backend tests. |
| F06 — Audit and queries | Claude Code | Read APIs, chronological events, immutable audit triggers and recoverable duplicate protocol handling; 66 backend tests. |
| F07 — Frontend | Claude Code | Portuguese dashboard, consent, schedule, submission, polling and audit history; 25 frontend tests and reported browser checks. |
| F08 — Delivery validation | Claude Code | Clean builds and smoke tests, startup health checks, secret scoping, sessionStorage retry key and documentation; 122 tests across all three suites. |
| First independent review | Codex | NOT READY: 3 high, 5 medium and 2 low findings. Frontend verification ran; Java suites and full smoke tests were not independently rerun at that stage. |
| F09 — Corrective maintenance | ChatGPT + Claude Code | Scoped correction prompts and regression-first fixes for all 10 findings; 144 tests passed; fresh Compose smoke tests passed twice. |
| Independent re-review | Codex | All 10 original findings resolved; 144 tests independently passed; two remaining frontend defects identified (R1, R2). NOT READY. |
| Final corrective cycle | ChatGPT + Claude Code | Conditional key removal and accurate status-check feedback; four additional frontend regression tests. No backend or Central changes. |
| Targeted final verification | Codex | Both follow-up findings resolved; 38 frontend tests, lint, build and git diff check passed. READY; architecture compliance PASS; no remaining reported delivery blockers. |

## Review-driven corrections

| Finding | Defect | Resolution |
|---|---|---|
| H1 | Concurrent identical requests returned an incorrect conflict | Recheck key and normalized request hash before reservation/eligibility conflicts; deterministic concurrency test. |
| H2 | Invalid Central protocol could strand a pending operation | Validate UUID protocol before PENDING; preserve recoverable REQUESTED state. |
| H3 | Late response displayed an obsolete beneficiary's schedule | Guard asynchronous responses by active beneficiary. |
| M1 | Submission banner stayed pending after final decision | Synchronize/clear banner with corresponding operation state. |
| M2 | Final audit event could be omitted | Read history after detail before stopping terminal polling. |
| M3 | Rejection description could exceed database column | Enforce 50-installment limit and bound rejection text. |
| M4 | Ambiguous idempotency payload serialization | Length-prefix each field and include installment count. |
| M5 | External rejection text could expose sensitive data in audit | Use controlled audit-event descriptions. |
| L1 | Storage-write failure could cause a new retry key | In-memory fallback becomes authoritative. |
| L2 | Different time zones affected eligibility | Explicit UTC clock in both services. |
| R1 | Late response cleared another submission's key | Clear only the matching settled key, including memory fallback. |
| R2 | Status-check failure was described as resubmission | Distinguish REQUESTED registration retries from PENDING consultation retries. |

A useful harness example occurred when an implementation prompt referred to a review that had not been included. Claude stopped and requested the actual findings instead of inventing them. The owner then supplied the complete review through a corrected ChatGPT prompt. Subsequent corrections used reported failing regression tests followed by passing tests, rather than treating successful builds as proof of correctness.

## Final validation evidence

| Suite | Latest validated result | Verification provenance |
|---|---:|---|
| Backend | 74/74 | Claude F09; independently rerun by Codex during re-review |
| Central mock | 36/36 | Claude F09; independently rerun by Codex during re-review |
| Frontend | 38/38 | Claude final correction; independently rerun by Codex in targeted final verification |
| Frontend lint and production build | PASS | Claude and final Codex verification |
| Docker Compose smoke tests | PASS twice | Claude F09 clean-stack validation |
| Review findings resolved | 12/12 | Codex independent re-review and targeted final verification |

**148 tests passed across the latest validated component suites.** This is an aggregate of component results, not a claim that all suites and Docker smoke tests were rerun together after the last frontend-only changes.

The final Codex verdict was READY. The correction commit is [b9d2434](https://github.com/lucascoliveira-tech/cielo-portability/commit/b9d24344bb0ea73735c77353c41437c4e0e52b98). Remaining simulation trade-offs are documented in the [README](../README.md); the final manual acceptance and public release remain decisions for the human owner. No final manual acceptance or delivery to the company is asserted here.

## Takeaways

The project demonstrates how AI-assisted development can combine requirements and architecture, constrained implementation, transparent validation and independent review. Passing tests alone did not close the review gate: the independent reviewer found execution-order defects missed by existing tests, and the implementation agent added targeted regression coverage. The process kept decisions and delivery responsibility with the human owner while using AI for planning, implementation and verification.
