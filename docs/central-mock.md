# Central mock contract

The Central mock (`central-mock/`) simulates the external Central. It is an independent Spring Boot application with its own PostgreSQL database (`central`) and Flyway migrations. JSON field names follow the challenge's Portuguese contract. Error responses use Problem Details (`application/problem+json`).

## Message integrity (HMAC-SHA256)
Every request to the Central endpoints below must carry `X-Signature`, and every response from them (errors included) carries `X-Signature`. `/actuator/**` is not signed.

- Algorithm: HMAC-SHA256 with the shared secret `CENTRAL_HMAC_SECRET` (environment only; at least 32 bytes, or the application does not start).
- Value: lowercase hexadecimal of the MAC (uppercase is accepted on verification). No prefix.
- Request message: `METHOD + "\n" + PATH + "\n" + IDEMPOTENCY_KEY + "\n" + BODY`
  - `PATH` is the request path without scheme, host or query string (for example `/operacoes-portabilidade/3c76…`). The endpoints do not use query strings.
  - `IDEMPOTENCY_KEY` is the `Idempotency-Key` header value, or empty when the header is absent.
  - `BODY` is the exact raw body bytes as sent (UTF-8 JSON), or empty for GET.
- Response message: `STATUS_CODE + "\n" + BODY` with the exact raw response bytes.
- Verification uses constant-time comparison (`MessageDigest.isEqual`). A missing or invalid signature returns `401` with a signed Problem Details body, and the request is not processed.

The signature binds method, path, idempotency key and body. A signature cannot be reused for another endpoint, protocol or key. Clients should check that the `protocolo` in a status response matches the one they asked for.

Not covered (accepted for this simulation): other headers such as `Retry-After` and `Content-Type`; replay prevention (no timestamp or nonce); key rotation.

Example with the shell:
```sh
printf 'GET\n/beneficiarios/BEN-001/agenda\n\n' | openssl dgst -sha256 -hmac "$CENTRAL_HMAC_SECRET"
```

## Endpoints
| Method and path | Success | Errors |
|---|---|---|
| `POST /autorizacoes` `{beneficiarioId, convenioId}` | `201 {autorizacaoId}`; `200` with the same ID if the pair is already authorized | `400` missing fields; `404` agreement does not belong to the beneficiary |
| `GET /beneficiarios/{beneficiarioId}/agenda` | `200 [{parcelaId, convenioId, valor, dataDesconto, status, credor, contaRecebimento{banco, agencia, conta}}]`, only for authorized agreements, ordered by date | `403` no authorization; `404` unknown beneficiary |
| `POST /operacoes-portabilidade` + `Idempotency-Key` `{beneficiarioId, parcelas[1–50], credorCessionario, contaRecebimento{banco, agencia, conta}}` | `202 {protocolo}` (a canonical lowercase UUID) | `400` invalid body or key (1–100 characters) or more than 50 installments; `409` key reused with a different payload |
| `GET /operacoes-portabilidade/{protocolo}` | `200 {protocolo, status, motivoRejeicao}`; while `PENDENTE`, a `Retry-After` header gives the seconds until the planned decision | `400` malformed protocol; `404` unknown protocol |

Installment `status` in the schedule: `ABERTA`, `DESCONTADA` (already deducted), or `EM_PORTABILIDADE` while an active operation holds it. `credor` and `contaRecebimento` show the current receiver, so the effect of a confirmation is visible.

## Operation rules
- **Idempotency:** the key is unique (database constraint). A replay with the same logical payload returns the original protocol. Installment order does not matter. The payload is compared with a SHA-256 hash of a length-prefixed encoding (`length:value` per field) of beneficiary, installment count, sorted installments, creditor and account, so no field content can make two different requests look identical. Concurrent first submissions with the same key create exactly one operation: the loser hits the unique constraint and returns the winner's protocol.
- **Eligibility:** checked when the operation is submitted. Each installment must exist, belong to the beneficiary, be in an agreement the beneficiary authorized, be `ABERTA`, have a future deduction date, and not be held by another active operation. Selected installments are locked (`SELECT … FOR UPDATE`, in ID order) and then reserved (`installments.reserved_by`), so concurrent operations cannot reserve the same installment.
- **Ineligible but well-formed requests** still receive `202 {protocolo}`. The operation is recorded as `REJEITADA` immediately, with `motivoRejeicao` listing every reason (cut to 1000 characters, ending in `...`), and nothing is reserved. Eligibility uses the UTC date: a deduction date must be after today in UTC. The client therefore always follows the same asynchronous flow.
- **Asynchronous decision:** eligible operations are `PENDENTE` with `decide_at = now + CENTRAL_DECISION_DELAY`. A scheduler (every second) claims due operations with `FOR UPDATE SKIP LOCKED` and decides each one exactly once. A final status is never changed again.
  - Confirmation transfers the reserved installments to `credorCessionario` / `contaRecebimento` and releases them, in the same transaction.
  - Rejection only releases them. The original creditor and account are preserved.

## Deterministic scenarios (fictional seed data)
The outcome depends on the beneficiary, never on randomness.

| Beneficiary | Scenario | Agreements → installments |
|---|---|---|
| `BEN-001` | `CONFIRM`: confirmed after the decision delay | `CONV-001` → `PAR-0101` (DESCONTADA), `PAR-0102..0104`; `CONV-002` → `PAR-0201..0202` |
| `BEN-002` | `REJECT`: rejected after the decision delay with a simulated reason | `CONV-003` → `PAR-0301..0302` |
| `BEN-003` | `TIMEOUT`: the first `202` is delayed by `CENTRAL_TIMEOUT_RESPONSE_DELAY` *after* the operation is committed, then confirmed normally | `CONV-004` → `PAR-0401..0402` |

`TIMEOUT` simulates a lost `202`: a client with a shorter read timeout fails, and a retry with the same key and payload immediately returns the original protocol. Replays are never delayed.

Other ways to reach the error paths:
- Unavailable Central: stop the container.
- Business rejection without waiting: use an ineligible installment, such as `PAR-0101`.

| Setting | Default | Purpose |
|---|---|---|
| `CENTRAL_DECISION_DELAY` | `PT10S` | Time from acceptance to confirmation/rejection |
| `CENTRAL_TIMEOUT_RESPONSE_DELAY` | `PT15S` | Delay of the first response in the `TIMEOUT` scenario; must exceed the API's read timeout |

Seed deduction dates run from June to August 2027 (plus one past, already-deducted installment). An installment stops being eligible after its date passes.
