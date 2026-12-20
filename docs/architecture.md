# Architecture

See the [C4-style container diagram in the README](../README.md#architecture) for the implemented deployment topology, and the [startup prompt](start-prompt.md) for a safe local launch.

## Approved baseline
Java 25, Spring Boot 4, Maven; React + TypeScript; PostgreSQL, Spring Data JPA and Flyway; Docker Compose. JUnit, Mockito and Testcontainers for relevant automated tests.

Three application components: React frontend, modular portability API and independent Central HTTP mock. PostgreSQL hosts logically isolated persistence for the API and Central. Use a pragmatic hexagonal structure separating domain/application from REST, database and Central HTTP adapters. Avoid Kafka, Redis, Kubernetes, extra orchestration and unnecessary abstractions.

## Data model
API: authorizations (beneficiary, agreement, external authorization ID, created date); portability_operations (beneficiary, creditor, idempotency key, request hash, protocol, state, destination account, retry count and next attempt); operation_installments (operation FK, installment ID, relevant snapshot); operation_events (operation FK, type, previous/current state, safe details, timestamp). Use uniqueness, transactional reservation of active installments and concurrency protection. The Central owns the authoritative schedule, receiving accounts, external authorization and remote operation state. Its persistence and migrations are independent.

## Flow
Frontend -> API -> PostgreSQL and Central Mock over HTTP. Persist the REQUESTED operation and audit event before calling the Central, with a stable idempotency key. Central responds 202 + protocol. Persist PENDING. A scheduler handles due registrations and status checks using durable next-attempt timestamps. Keep external HTTP calls outside long database transactions and use transactional state transitions/claiming to handle concurrency. Central confirmation atomically updates destination accounts; API records CONFIRMED with audit. Rejection does not change accounts. Transient integration failure is separately recorded and retried with capped exponential backoff. Do not fabricate a rejection after an uncertain outcome.

## REST contracts
API endpoints:
- POST /api/v1/authorizations -> 201
- GET /api/v1/beneficiaries/{id}/schedule -> 200
- POST /api/v1/operations (Idempotency-Key) -> 202, local operation ID
- GET /api/v1/operations -> 200
- GET /api/v1/operations/{id} -> 200
- GET /api/v1/operations/{id}/events -> 200

Central mock (preserve suggested Portuguese field names):
- POST /autorizacoes: beneficiarioId, convenioId -> 201 with authorization ID.
- GET /beneficiarios/{beneficiarioId}/agenda -> list of parcelaId, convenioId, valor, dataDesconto (ISO date), status (e.g. ABERTA).
- POST /operacoes-portabilidade: beneficiarioId, parcelas (IDs), credorCessionario, contaRecebimento (banco, agencia, conta), plus integrity signature; Idempotency-Key -> 202 {protocolo}.
- GET /operacoes-portabilidade/{protocolo} -> 200 {status: PENDENTE|CONFIRMADA|REJEITADA, motivoRejeicao}; alternatively 204 + Retry-After while pending.

The challenge permits contract adaptations. Proposed simplification: use an HMAC-SHA256 signature header instead of the suggested assinatura body field; document the exact canonical encoding, sign and verify requests and responses (including empty bodies), and compare MACs in constant time. Use environment-provided shared secrets and no secrets in committed files. Preserve the same idempotency key and normalized logical payload on retries. Finalize the concrete signature contract before implementing the Central adapter. Finalized in F02: see [central-mock.md](central-mock.md).

Use Problem Details for API errors; 409 for idempotency conflicts. Use BigDecimal for monetary values, Instant for audit timestamps, LocalDate for deduction dates.

## Trade-offs
A durable database-backed scheduler avoids message broker overhead but needs safe claims and recovery rules. A separate Central mock provides actual HTTP boundaries and controllable fault scenarios without pretending to be a production integration. Simple HMAC is suitable for this simulation; production authentication, secret rotation, replay prevention and broader operational controls would require further design.
