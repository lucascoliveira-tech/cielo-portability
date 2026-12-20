import { describe, expect, it } from 'vitest'
import { ApiError } from './api'
import { describeError } from './errors'

describe('describeError', () => {
  it.each([
    [504, 'CENTRAL_TIMEOUT'],
    [503, 'CENTRAL_UNAVAILABLE'],
    [502, 'CENTRAL_INVALID_SIGNATURE'],
    [502, 'CENTRAL_UNEXPECTED_RESPONSE'],
    [500, 'INTERNAL_ERROR'],
    [0, 'NETWORK_ERROR'],
  ])('treats %i %s as a technical, retryable failure', (status, code) => {
    expect(describeError(new ApiError(status, { code })).kind).toBe('technical')
  })

  it('treats any 5xx without a known code as technical', () => {
    expect(describeError(new ApiError(502, {})).kind).toBe('technical')
  })

  it('treats business codes as refusals and keeps the reasons', () => {
    const feedback = describeError(
      new ApiError(422, { code: 'INSTALLMENT_NOT_ELIGIBLE', reasons: ['PAR-0101: installment is not open'] }),
    )
    expect(feedback).toMatchObject({ kind: 'business', title: 'Parcelas não elegíveis' })
    expect(feedback.items).toEqual(['PAR-0101: installment is not open'])
  })

  it('lists the installments held by another active operation', () => {
    const feedback = describeError(
      new ApiError(409, { code: 'INSTALLMENT_IN_ACTIVE_OPERATION', installmentIds: ['PAR-0102'] }),
    )
    expect(feedback.kind).toBe('business')
    expect(feedback.items).toEqual(['PAR-0102'])
  })
})
