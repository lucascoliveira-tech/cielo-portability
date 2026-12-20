import { describe, expect, it } from 'vitest'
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
    clearSubmissionKey()
    expect(await keyFor(request)).not.toBe(first)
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
})
