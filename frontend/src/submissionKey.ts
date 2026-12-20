import type { PortabilityRequest } from './api'

/**
 * The Idempotency-Key of one logical submission, kept in sessionStorage so that it survives a page reload in the
 * same tab. Only a SHA-256 fingerprint of the normalized payload is stored next to the key, never the account
 * data itself. One entry is kept: the latest submission that has not been accepted yet.
 */
type StoredKey = { fingerprint: string; key: string }

const STORAGE_ITEM = 'portability.submissionKey'

// The in-memory copy is authoritative whenever the last storage write failed (storage blocked or full): a read
// could then return an older entry, or nothing, although the current submission already has a key.
let memoryCopy: StoredKey | null = null
let memoryIsAuthoritative = false

function read(): StoredKey | null {
  if (memoryIsAuthoritative) {
    return memoryCopy
  }
  try {
    const raw = sessionStorage.getItem(STORAGE_ITEM)
    const parsed: unknown = raw ? JSON.parse(raw) : null
    if (parsed && typeof parsed === 'object' && 'fingerprint' in parsed && 'key' in parsed) {
      return parsed as StoredKey
    }
    return null
  } catch {
    return memoryCopy
  }
}

function write(entry: StoredKey | null) {
  memoryCopy = entry
  try {
    if (entry) sessionStorage.setItem(STORAGE_ITEM, JSON.stringify(entry))
    else sessionStorage.removeItem(STORAGE_ITEM)
    memoryIsAuthoritative = false
  } catch {
    // Storage unavailable: the key then lasts until the page is reloaded.
    memoryIsAuthoritative = true
  }
}

/** SHA-256 (hex) of the normalized logical payload: installment order and surrounding spaces do not matter. */
export async function fingerprint(request: PortabilityRequest): Promise<string> {
  const normalized = JSON.stringify([
    request.beneficiaryId,
    [...request.installmentIds].sort(),
    request.assigneeCreditor.trim(),
    request.destinationAccount.bank.trim(),
    request.destinationAccount.branch.trim(),
    request.destinationAccount.account.trim(),
  ])
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(normalized))
  return Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, '0')).join('')
}

/**
 * Returns the stored key while the payload is unchanged (retry after an uncertain failure, also after a reload),
 * or stores and returns a new key when the payload differs.
 */
export async function keyFor(
  request: PortabilityRequest,
  generate: () => string = () => crypto.randomUUID(),
): Promise<string> {
  const print = await fingerprint(request)
  const stored = read()
  if (stored?.fingerprint === print) {
    return stored.key
  }
  const key = generate()
  write({ fingerprint: print, key })
  return key
}

/**
 * Forgets the key of a settled submission (accepted, or reported as a conflicting key), but only while it is still
 * the stored one: a late response for an earlier submission must not remove the key of a newer, unsettled one. The
 * check uses the same read as keyFor, so it also applies to the in-memory fallback.
 */
export function clearSubmissionKey(settledKey: string) {
  if (read()?.key === settledKey) {
    write(null)
  }
}
