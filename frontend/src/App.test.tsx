import { act, fireEvent, render, screen, within } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import App from './App'
import { installment, operation } from './test/fixtures'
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

const fillDestination = () => {
  fireEvent.change(screen.getByLabelText('Novo credor (cessionário)'), { target: { value: 'Banco Gama (ficticio)' } })
  fireEvent.change(screen.getByLabelText('Banco'), { target: { value: '903' } })
  fireEvent.change(screen.getByLabelText('Agência'), { target: { value: '0003' } })
  fireEvent.change(screen.getByLabelText('Conta'), { target: { value: '12345-6' } })
}

// Lets pending promises and zero-delay callbacks run (real timers).
const settle = () => act(() => new Promise((resolve) => setTimeout(resolve, 20)))

describe('App regressions (F09)', () => {
  it('H3: ignores a late submission response after the user switched to another beneficiary', async () => {
    let respond: (response: Response) => void = () => {}
    const calls = mockFetch((call) => {
      if (call.url.endsWith('/beneficiaries/BEN-001/schedule')) return json(200, [installment('PAR-0102')])
      if (call.url.endsWith('/beneficiaries/BEN-002/schedule')) {
        return json(200, [installment('PAR-0301', { agreementId: 'CONV-003' })])
      }
      if (call.method === 'POST') return new Promise<Response>((resolve) => (respond = resolve))
      if (call.url.startsWith('/api/v1/operations/')) {
        return json(200, call.url.endsWith('/events') ? [] : operation({ beneficiaryId: 'BEN-001' }))
      }
      return json(200, [])
    })
    render(<App />)
    consult('BEN-001')
    fireEvent.click(await screen.findByLabelText('Selecionar parcela PAR-0102'))
    fillDestination()
    fireEvent.click(screen.getByRole('button', { name: 'Solicitar portabilidade' }))
    await vi.waitFor(() => expect(calls.some((call) => call.method === 'POST')).toBe(true))

    consult('BEN-002')
    await screen.findByText('PAR-0301')
    respond(json(202, operation({ beneficiaryId: 'BEN-001' })))
    await settle()
    await settle()

    expect(screen.getByRole('heading', { name: /Agenda de descontos de BEN-002/ })).toBeTruthy()
    const table = screen.getByRole('table', { name: 'Agenda de descontos' })
    expect(within(table).queryByText('PAR-0102')).toBeNull()
    expect(within(table).getByText('PAR-0301')).toBeTruthy()
    expect(screen.queryByText(/Solicitação registrada/)).toBeNull()
    expect(calls.filter((call) => call.url.endsWith('/beneficiaries/BEN-001/schedule'))).toHaveLength(1)
  })

  it('M1: clears the submission banner once the submitted operation is terminal', async () => {
    mockFetch((call) => {
      if (call.url.includes('/schedule')) return json(200, [installment('PAR-0102')])
      if (call.method === 'POST') return json(202, operation({ status: 'PENDING' }))
      if (call.url.endsWith('/events')) return json(200, [])
      if (call.url.startsWith('/api/v1/operations/')) {
        return json(200, operation({ status: 'CONFIRMED', completedAt: '2026-12-20T12:01:00Z' }))
      }
      return json(200, [])
    })
    render(<App />)
    consult('BEN-001')
    fireEvent.click(await screen.findByLabelText('Selecionar parcela PAR-0102'))
    fillDestination()
    fireEvent.click(screen.getByRole('button', { name: 'Solicitar portabilidade' }))

    await screen.findByText(/Portabilidade confirmada pela Central/)
    await settle()
    expect(screen.queryByText(/aguarda a decisão/)).toBeNull()
    expect(screen.queryByText(/Solicitação registrada/)).toBeNull()
  })

  it("R1: a late success for another submission does not delete the pending submission's key", async () => {
    const pendingPosts: Array<(response: Response) => void> = []
    const calls = mockFetch((call) => {
      if (call.url.endsWith('/beneficiaries/BEN-001/schedule')) return json(200, [installment('PAR-0102')])
      if (call.url.endsWith('/beneficiaries/BEN-002/schedule')) {
        return json(200, [installment('PAR-0301', { agreementId: 'CONV-003' })])
      }
      if (call.method === 'POST') return new Promise<Response>((resolve) => pendingPosts.push(resolve))
      if (call.url.startsWith('/api/v1/operations/')) {
        return json(200, call.url.endsWith('/events') ? [] : operation({ beneficiaryId: 'BEN-002' }))
      }
      return json(200, [])
    })
    const posts = () => calls.filter((call) => call.method === 'POST')
    render(<App />)

    // 1. Submission A (BEN-001) is sent and its response is held.
    consult('BEN-001')
    fireEvent.click(await screen.findByLabelText('Selecionar parcela PAR-0102'))
    fillDestination()
    fireEvent.click(screen.getByRole('button', { name: 'Solicitar portabilidade' }))
    await vi.waitFor(() => expect(posts()).toHaveLength(1))

    // 2. The user switches to BEN-002 and sends submission B, also held.
    consult('BEN-002')
    fireEvent.click(await screen.findByLabelText('Selecionar parcela PAR-0301'))
    fillDestination()
    fireEvent.click(screen.getByRole('button', { name: 'Solicitar portabilidade' }))
    await vi.waitFor(() => expect(posts()).toHaveLength(2))
    const keyA = posts()[0].headers['Idempotency-Key']
    const keyB = posts()[1].headers['Idempotency-Key']
    expect(keyB).not.toBe(keyA)

    // 3. A succeeds late; then B's outcome is uncertain.
    pendingPosts[0](json(202, operation({ beneficiaryId: 'BEN-001' })))
    await settle()
    pendingPosts[1](problem(504, 'CENTRAL_TIMEOUT'))
    fireEvent.click(await screen.findByRole('button', { name: 'Tentar novamente' }))

    // 4. B's retry must reuse B's key.
    await vi.waitFor(() => expect(posts()).toHaveLength(3))
    expect(posts()[2].headers['Idempotency-Key']).toBe(keyB)
  })

  it('R2: describes a failed status check of an accepted operation as a status retry, not a resubmission', async () => {
    mockFetch((call) => {
      if (call.url.includes('/schedule')) return json(200, [installment('PAR-0102')])
      if (call.method === 'POST') return json(202, operation({ status: 'PENDING' }))
      if (call.url.endsWith('/events')) return json(200, [])
      if (call.url.startsWith('/api/v1/operations/')) {
        return json(200, operation({ status: 'PENDING', lastIntegrationFailure: 'CENTRAL_UNAVAILABLE', consecutiveFailures: 1 }))
      }
      return json(200, [])
    })
    render(<App />)
    consult('BEN-001')
    fireEvent.click(await screen.findByLabelText('Selecionar parcela PAR-0102'))
    fillDestination()
    fireEvent.click(screen.getByRole('button', { name: 'Solicitar portabilidade' }))

    await screen.findByText(/Falha de integração recuperável/)
    await settle()
    const banner = screen.getByText(/Solicitação registrada/).closest('[role=status]')!
    expect(banner.textContent).toContain('A Central recebeu a solicitação')
    expect(banner.textContent).toContain('a consulta da situação será repetida automaticamente')
    expect(banner.textContent).not.toMatch(/reenviada|não foi confirmado/)
  })
})
