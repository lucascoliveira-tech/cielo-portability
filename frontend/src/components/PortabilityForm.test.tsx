import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { installment, operation } from '../test/fixtures'
import { json, mockFetch, problem } from '../test/http'
import { PortabilityForm } from './PortabilityForm'

const selected = [installment('PAR-0102'), installment('PAR-0103')]

function renderForm(onSubmitted = vi.fn()) {
  render(<PortabilityForm beneficiaryId="BEN-001" selected={selected} onSubmitted={onSubmitted} />)
  fillAccount('12345-6')
  fireEvent.change(screen.getByLabelText('Novo credor (cessionário)'), { target: { value: 'Banco Gama (ficticio)' } })
  fireEvent.change(screen.getByLabelText('Banco'), { target: { value: '903' } })
  fireEvent.change(screen.getByLabelText('Agência'), { target: { value: '0003' } })
  return onSubmitted
}

const fillAccount = (value: string) => fireEvent.change(screen.getByLabelText('Conta'), { target: { value } })
const submitButton = () => screen.getByRole('button', { name: /Solicitar portabilidade|Enviando/ })

describe('PortabilityForm', () => {
  it('sends the selected installments and destination account with an Idempotency-Key', async () => {
    const calls = mockFetch(() => json(202, operation()))
    const onSubmitted = renderForm()

    fireEvent.click(submitButton())

    await vi.waitFor(() => expect(onSubmitted).toHaveBeenCalledOnce())
    expect(calls).toHaveLength(1)
    expect(calls[0].method).toBe('POST')
    expect(calls[0].url).toBe('/api/v1/operations')
    expect(calls[0].headers['Idempotency-Key']).toMatch(/^[0-9a-f-]{36}$/)
    expect(calls[0].body).toEqual({
      beneficiaryId: 'BEN-001',
      installmentIds: ['PAR-0102', 'PAR-0103'],
      assigneeCreditor: 'Banco Gama (ficticio)',
      destinationAccount: { bank: '903', branch: '0003', account: '12345-6' },
    })
  })

  it('sends a single request when the user submits twice quickly', async () => {
    let respond: (response: Response) => void = () => {}
    const calls = mockFetch(() => new Promise<Response>((resolve) => (respond = resolve)))
    const onSubmitted = renderForm()
    const form = submitButton().closest('form')!

    fireEvent.submit(form)
    fireEvent.submit(form)
    fireEvent.click(submitButton())

    await vi.waitFor(() => expect(calls).toHaveLength(1))
    expect((submitButton() as HTMLButtonElement).disabled).toBe(true)
    respond(json(202, operation()))
    await vi.waitFor(() => expect(onSubmitted).toHaveBeenCalledOnce())
    expect(calls).toHaveLength(1)
  })

  it('keeps the Idempotency-Key when retrying after a lost response or a technical failure', async () => {
    const responses = [
      () => {
        throw new TypeError('network down')
      },
      () => problem(503, 'CENTRAL_UNAVAILABLE'),
      () => json(202, operation()),
    ]
    const calls = mockFetch(() => responses[calls.length - 1]())
    const onSubmitted = renderForm()

    fireEvent.click(submitButton())
    expect(await screen.findByText('Sem resposta do servidor')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Tentar novamente' }))
    expect(await screen.findByText('Central indisponível')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Tentar novamente' }))

    await vi.waitFor(() => expect(onSubmitted).toHaveBeenCalledOnce())
    const keys = calls.map((call) => call.headers['Idempotency-Key'])
    expect(keys).toHaveLength(3)
    expect(new Set(keys).size).toBe(1)
  })

  it('keeps the Idempotency-Key across a page reload for the same submission', async () => {
    const responses = [() => problem(504, 'CENTRAL_TIMEOUT'), () => json(202, operation())]
    const calls = mockFetch(() => responses[calls.length - 1]())
    renderForm()
    fireEvent.click(submitButton())
    await screen.findByText('A Central não respondeu a tempo')

    // A reload discards the component state; only sessionStorage remains.
    cleanup()
    const onSubmitted = renderForm()
    fireEvent.click(submitButton())

    await vi.waitFor(() => expect(onSubmitted).toHaveBeenCalledOnce())
    expect(calls[1].headers['Idempotency-Key']).toBe(calls[0].headers['Idempotency-Key'])
  })

  it('uses a new Idempotency-Key when the payload changes and after a successful submission', async () => {
    const responses = [() => problem(504, 'CENTRAL_TIMEOUT'), () => json(202, operation()), () => json(202, operation())]
    const calls = mockFetch(() => responses[calls.length - 1]())
    const onSubmitted = renderForm()

    fireEvent.click(submitButton())
    await screen.findByText('A Central não respondeu a tempo')
    fillAccount('999')
    fireEvent.click(submitButton())
    await vi.waitFor(() => expect(onSubmitted).toHaveBeenCalledTimes(1))
    fireEvent.click(submitButton())
    await vi.waitFor(() => expect(onSubmitted).toHaveBeenCalledTimes(2))

    const keys = calls.map((call) => call.headers['Idempotency-Key'])
    expect(new Set(keys).size).toBe(3)
  })

  it('shows a business refusal with its reasons and without a retry action', async () => {
    mockFetch(() => problem(422, 'INSTALLMENT_NOT_ELIGIBLE', { reasons: ['PAR-0102: installment is not open'] }))
    renderForm()

    fireEvent.click(submitButton())

    const alert = await screen.findByRole('alert')
    expect(alert.textContent).toContain('Solicitação recusada')
    expect(alert.textContent).toContain('Parcelas não elegíveis')
    expect(alert.textContent).toContain('PAR-0102: installment is not open')
    expect(screen.queryByRole('button', { name: 'Tentar novamente' })).toBeNull()
  })

  it('M3: does not submit more installments than the API accepts (50)', () => {
    const calls = mockFetch(() => json(202, operation()))
    const many = Array.from({ length: 51 }, (_, index) => installment(`PAR-${String(index).padStart(4, '0')}`))
    render(<PortabilityForm beneficiaryId="BEN-001" selected={many} onSubmitted={vi.fn()} />)

    expect(screen.getByText(/no máximo 50 parcelas/)).toBeTruthy()
    expect((screen.getByRole('button', { name: 'Solicitar portabilidade' }) as HTMLButtonElement).disabled).toBe(true)
    fireEvent.submit(screen.getByRole('button', { name: 'Solicitar portabilidade' }).closest('form')!)
    expect(calls).toHaveLength(0)
  })
})
