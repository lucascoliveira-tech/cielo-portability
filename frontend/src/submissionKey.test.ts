import { describe, expect, it } from 'vitest'
import type { PortabilityRequest } from './api'
import { keyFor } from './submissionKey'

const request: PortabilityRequest = {
  beneficiaryId: 'BEN-001',
  installmentIds: ['PAR-0102', 'PAR-0103'],
  assigneeCreditor: 'Banco Gama (ficticio)',
  destinationAccount: { bank: '903', branch: '0003', account: '12345-6' },
}

let counter = 0
const generate = () => `key-${++counter}`

describe('keyFor', () => {
  it('reuses the key for the same logical submission, ignoring installment order and surrounding spaces', () => {
    const first = keyFor(null, request, generate)
    const again = keyFor(
      first,
      { ...request, installmentIds: ['PAR-0103', 'PAR-0102'], assigneeCreditor: ' Banco Gama (ficticio) ' },
      generate,
    )
    expect(again.key).toBe(first.key)
  })

  it('creates a new key when the payload changes', () => {
    const first = keyFor(null, request, generate)
    const changed = keyFor(first, { ...request, destinationAccount: { ...request.destinationAccount, account: '999' } }, generate)
    expect(changed.key).not.toBe(first.key)
  })
})
