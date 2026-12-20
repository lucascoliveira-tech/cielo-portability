import { afterEach, describe, expect, it, vi } from 'vitest'
import type { PortabilityRequest } from './api'
import { clearSubmissionKey, keyFor } from './submissionKey'

const request: PortabilityRequest = {
  beneficiaryId: 'BEN-001',
  installmentIds: ['PAR-0102', 'PAR-0103'],
  assigneeCreditor: 'Banco Gama (ficticio)',
  destinationAccount: { bank: '903', branch: '0003', account: '12345-6' },
}

describe('keyFor', () => {
  it('reuses the key for the same logical submission, ignoring installment order and surrounding spaces', async () => {
    const first = await keyFor(request)
    const again = await keyFor({
      ...request,
      installmentIds: ['PAR-0103', 'PAR-0102'],
      assigneeCreditor: ' Banco Gama (ficticio) ',
    })
    expect(again).toBe(first)
  })

  it('creates a new key when the payload changes', async () => {
    const first = await keyFor(request)
    const changed = await keyFor({ ...request, destinationAccount: { ...request.destinationAccount, account: '999' } })
    expect(changed).not.toBe(first)
  })

  it('creates a new key after the submission is cleared', async () => {
    const first = await keyFor(request)
    clearSubmissionKey(first)
    expect(await keyFor(request)).not.toBe(first)
  })

  it('R1: clearing a settled submission does not remove the key of another submission', async () => {
    const other = await keyFor(request)
    clearSubmissionKey('key-of-a-submission-settled-late')
    expect(await keyFor(request)).toBe(other)
  })

  it('stores only the key and a SHA-256 fingerprint, not the account data', async () => {
    const key = await keyFor(request)
    const stored = JSON.parse(sessionStorage.getItem('portability.submissionKey') ?? 'null')
    expect(stored).toEqual({ key, fingerprint: expect.stringMatching(/^[0-9a-f]{64}$/) })
    const raw = sessionStorage.getItem('portability.submissionKey') ?? ''
    for (const value of ['12345-6', 'Banco Gama', 'BEN-001', 'PAR-0102']) {
      expect(raw).not.toContain(value)
    }
  })

  describe('when sessionStorage rejects writes but still reads (L1)', () => {
    let lastKey = ''
    const track = async (payload: PortabilityRequest) => (lastKey = await keyFor(payload))

    afterEach(() => {
      vi.restoreAllMocks()
      clearSubmissionKey(lastKey)
    })

    it('keeps reusing the in-memory key for the same submission', async () => {
      vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
        throw new DOMException('quota exceeded', 'QuotaExceededError')
      })
      const first = await track(request)
      expect(await track(request)).toBe(first)
      expect(await track({ ...request, assigneeCreditor: 'Outro credor' })).not.toBe(first)
    })

    it('ignores an older stored entry that the failed write could not replace', async () => {
      const stale = await track({ ...request, installmentIds: ['PAR-0104'] })
      vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
        throw new DOMException('quota exceeded', 'QuotaExceededError')
      })
      const current = await track(request)
      expect(current).not.toBe(stale)
      expect(await track(request)).toBe(current)
      expect(await track({ ...request, installmentIds: ['PAR-0104'] })).not.toBe(stale)
    })

    it('R1: clearing another submission keeps the in-memory key', async () => {
      vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
        throw new DOMException('quota exceeded', 'QuotaExceededError')
      })
      const current = await track(request)
      clearSubmissionKey('key-of-a-submission-settled-late')
      expect(await track(request)).toBe(current)
    })
  })
})
