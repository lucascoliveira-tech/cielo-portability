# Specifications

## Objective
Simulate payroll-deduction agreement portability, allowing a new creditor to receive selected future installments after the beneficiary grants consent and the mock external Central confirms the operation.

## Functional acceptance criteria
| ID | Requirement and acceptance |
|---|---|
| RF01 | Register beneficiary opt-in with a beneficiary ID and agreement ID; obtain and persist the unique authorization returned by the Central. |
| RF02 | Query an authorized beneficiary's future schedule; display installment ID, amount, deduction date, origin agreement and status. Without authorization, deny access. |
| RF03 | Select one or more eligible installments and submit a portability request with beneficiary ID, installment IDs, assignee creditor and destination account (bank, branch, account). |
| RF04 | Persist a local operation, submit to the Central and track the asynchronous result using its protocol. Show pending, confirmed and rejected states to the user. |
| RF05 | The Central changes the selected installments' receiving account only when it confirms the operation; rejection preserves the original account. |
| RF06 | Display an operation's history and append-only audit events: request time, status changes, Central response and integration failures, with sensitive details redacted. |
| RF07 | Show actionable technical failure feedback separately from business rejection, including unavailable Central, timeout and unexpected/invalid response. |

## Business rules and approved assumptions
- Only open, future installments belonging to the authorized beneficiary and agreement are eligible. At least one eligible installment is required.
- An installment cannot participate simultaneously in two active operations. Enforce this at the persistence boundary, not only in the UI.
- An identical retry with the same idempotency key returns the original operation; the same key with a different logical payload is a conflict. Frontend retains the key during retries of the same submission.
- The local operation starts as REQUESTED before the remote call; successful remote registration returns a protocol and moves it to PENDING. Both are displayed as pending. Terminal states: CONFIRMED and REJECTED.
- Technical failure does not imply business rejection. Retry transient failures with capped exponential delay; preserve unknown outcomes and avoid duplicate submissions.
- Repeated or concurrent status checks must not repeat a final transition, change the account twice or duplicate transition events.
- Each relevant transition appends an event transactionally. Audit records are never overwritten.
- Use fictional seed data. Confirmation latency and failure scenarios in the Central should be reproducible, preferably configurable rather than random in tests.

## Non-functional acceptance criteria
| ID | Acceptance |
|---|---|
| RNF01 | The integration signs and verifies message integrity using HMAC; invalid signatures are rejected. |
| RNF02 | Repeated or concurrent submission with the same key results in one local operation and one Central operation, including recovery after a lost 202 response. |
| RNF03 | Central returns 202 + protocol promptly, then confirms/rejects asynchronously. Poll with retry/backoff; respect Retry-After for pending responses where provided. |
| RNF04 | Handle timeout, unavailable Central, malformed response and invalid signature distinctly; retain a recoverable state and expose safe feedback. Pending work survives backend restart. |
| RNF05 | Every relevant transition is auditable; history is append-only. |
| RNF06 | Automated tests cover idempotency, integration failure, state transitions, and confirm/reject account effects. Include integrity and concurrency tests. |
| RNF07 | README provides reproducible run instructions, architectural decisions, external libraries and rationale, Central simulation, trade-offs and future improvements. |
| RNF08 | Maintain specs, architecture, agent restrictions, actual prompts and outcomes. |

## Implementation order
- F01 Bootstrap (no business logic).
- F02 Central mock and reproducible simulation.
- F03 Opt-in and schedule query.
- F04 Portability registration and idempotency.
- F05 Asynchronous confirmation and recovery.
- F06 Audit history and error feedback.
- F07 React workflows.
- F08 End-to-end validation, final documentation and delivery.

## Source
Cielo technical challenge, pages 1–4. Requirements are summarized here, not a copy of the original PDF. The deadline from the recruiting email is December 21, 2026. Delivery is a public GitHub repository link; code review follows delivery. Do not publish the recruitment email, original PDF or personal data.
