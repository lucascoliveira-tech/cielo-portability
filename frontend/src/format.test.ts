import { describe, expect, it } from 'vitest'
import { formatDate, formatMoney, statusLabel, sumMoney } from './format'

describe('format', () => {
  it('formats ISO dates without a time-zone shift', () => {
    expect(formatDate('2027-06-01')).toBe('01/06/2027')
  })

  it('formats amounts in BRL', () => {
    expect(formatMoney(1350.5).replace(/\s/g, ' ')).toBe('R$ 1.350,50')
  })

  it('sums amounts in cents', () => {
    expect(sumMoney([0.1, 0.2])).toBe(0.3)
    expect(sumMoney([350, 350, 120.5])).toBe(820.5)
  })

  it('shows REQUESTED and PENDING as pending', () => {
    expect(statusLabel('REQUESTED')).toBe('Pendente')
    expect(statusLabel('PENDING')).toBe('Pendente')
  })
})
