import { fireEvent, render, screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import App from './App'
import { installment } from './test/fixtures'
import { json, mockFetch, problem } from './test/http'

const consult = (beneficiaryId: string) => {
  fireEvent.change(screen.getByLabelText('Beneficiário'), { target: { value: beneficiaryId } })
  fireEvent.click(screen.getByRole('button', { name: 'Consultar agenda' }))
}

describe('App', () => {
  it('shows the schedule with eligibility and lets only eligible installments be selected', async () => {
    mockFetch((call) => {
      if (call.url.includes('/schedule')) {
        return json(200, [
          installment('PAR-0101', { status: 'DESCONTADA', eligible: false, deductionDate: '2026-06-05' }),
          installment('PAR-0102'),
          installment('PAR-0201', { agreementId: 'CONV-002', amount: 120.5, creditor: 'Banco Beta (ficticio)' }),
        ])
      }
      return json(200, [])
    })
    render(<App />)

    consult('BEN-001')

    const table = await screen.findByRole('table', { name: 'Agenda de descontos' })
    const rows = within(table).getAllByRole('row')
    expect(rows).toHaveLength(4)
    expect(within(rows[1]).getByText('Não elegível')).toBeTruthy()
    expect(within(rows[1]).queryByRole('checkbox')).toBeNull()
    expect(within(rows[3]).getByText('CONV-002')).toBeTruthy()
    expect(within(rows[3]).getByText('05/06/2027')).toBeTruthy()
    expect(within(rows[3]).getByText('Banco Beta (ficticio)')).toBeTruthy()

    fireEvent.click(screen.getByLabelText('Selecionar parcela PAR-0102'))
    fireEvent.click(screen.getByLabelText('Selecionar parcela PAR-0201'))
    expect(screen.getByText(/2 parcela\(s\) selecionada\(s\) — total R\$\s470,50/)).toBeTruthy()
    expect(await screen.findByText('Nenhuma operação registrada para este beneficiário.')).toBeTruthy()
  })

  it('explains that the beneficiary must authorize before consulting the schedule', async () => {
    mockFetch((call) =>
      call.url.includes('/schedule') ? problem(403, 'BENEFICIARY_NOT_AUTHORIZED') : json(200, []),
    )
    render(<App />)

    consult('BEN-009')

    const alert = await screen.findByRole('alert')
    expect(alert.textContent).toContain('Beneficiário sem autorização')
    expect(within(alert).queryByRole('button', { name: 'Tentar novamente' })).toBeNull()
  })
})
