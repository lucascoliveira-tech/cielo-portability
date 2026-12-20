import type { PortabilityRequest } from './api'

/** The idempotency key belongs to one logical submission, identified by its normalized payload. */
export type SubmissionKey = { fingerprint: string; key: string }

export const fingerprint = (request: PortabilityRequest) =>
  JSON.stringify([
    request.beneficiaryId,
    [...request.installmentIds].sort(),
    request.assigneeCreditor.trim(),
    request.destinationAccount.bank.trim(),
    request.destinationAccount.branch.trim(),
    request.destinationAccount.account.trim(),
  ])

/**
 * Reuses the current key while the payload is unchanged (retries after an uncertain failure reach the same
 * operation) and creates a new key when the user changes the request.
 */
export function keyFor(
  current: SubmissionKey | null,
  request: PortabilityRequest,
  generate: () => string = () => crypto.randomUUID(),
): SubmissionKey {
  const print = fingerprint(request)
  return current?.fingerprint === print ? current : { fingerprint: print, key: generate() }
}
