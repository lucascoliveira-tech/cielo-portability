import { act, render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Operation } from '../api'
import { event, operation } from '../test/fixtures'
import { json, mockFetch } from '../test/http'
import { DETAIL_POLL_MS, OperationDetail } from './OperationDetail'

const ID = operation().id
const flush = () => act(() => vi.advanceTimersByTimeAsync(0))
const advance = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms))

function serve(states: Operation[]) {
  let served = 0
  const calls = mockFetch((call) => {
    if (call.url.endsWith('/events')) {
      // Returned out of order on purpose: the timeline must follow the sequence.
      return json(200, [
        event(2, 'INTEGRATION_FAILURE', { previousStatus: 'REQUESTED', details: 'Central timeout' }),
        event(1, 'REQUESTED'),
      ])
    }
    return json(200, states[Math.min(served++, states.length - 1)])
  })
  return () => calls.filter((call) => call.url === `/api/v1/operations/${ID}`).length
}

describe('OperationDetail', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] })
  })

  it('polls a pending operation and stops once it reaches a terminal state', async () => {
    const detailCalls = serve([
      operation({ status: 'REQUESTED', lastIntegrationFailure: 'CENTRAL_TIMEOUT', consecutiveFailures: 2 }),
      operation({ status: 'REJECTED', rejectionReason: 'Parcela bloqueada pelo convenio', completedAt: '2026-12-20T12:01:00Z' }),
    ])
    const onLoaded = vi.fn()
    render(<OperationDetail operationId={ID} onClose={() => {}} onLoaded={onLoaded} />)

    await flush()
    expect(detailCalls()).toBe(1)
    expect(screen.getByText(/Falha de integração recuperável — não é uma rejeição/)).toBeTruthy()
    expect(screen.queryByText('Rejeição de negócio')).toBeNull()

    await advance(DETAIL_POLL_MS)
    expect(detailCalls()).toBe(2)
    expect(screen.getByText('Rejeição de negócio')).toBeTruthy()
    expect(screen.getByText('Motivo: Parcela bloqueada pelo convenio')).toBeTruthy()
    expect(screen.queryByText(/Falha de integração recuperável/)).toBeNull()
    expect(onLoaded.mock.calls.map(([, statusChanged]) => statusChanged)).toEqual([false, true])

    await advance(DETAIL_POLL_MS * 5)
    expect(detailCalls()).toBe(2)
  })

  it('does not poll an operation that is already confirmed', async () => {
    const detailCalls = serve([operation({ status: 'CONFIRMED', completedAt: '2026-12-20T12:01:00Z' })])
    render(<OperationDetail operationId={ID} onClose={() => {}} onLoaded={() => {}} />)

    await flush()
    expect(screen.getByText(/Portabilidade confirmada pela Central/)).toBeTruthy()
    await advance(DETAIL_POLL_MS * 5)
    expect(detailCalls()).toBe(1)
  })

  it('shows the audit events in chronological order', async () => {
    serve([operation({ status: 'CONFIRMED' })])
    render(<OperationDetail operationId={ID} onClose={() => {}} onLoaded={() => {}} />)

    await flush()
    const items = screen.getByRole('list', { name: /Histórico de eventos/ }).querySelectorAll('li')
    expect([...items].map((item) => item.querySelector('.timeline__title')?.firstChild?.textContent)).toEqual([
      'Solicitação registrada',
      'Falha de integração',
    ])
  })

  it('M2: does not stop polling before the final audit event is shown', async () => {
    // Simulated database: the terminal transition and its event commit together, right after the second history read.
    let committed = false
    let historyReads = 0
    const calls = mockFetch(async (call) => {
      if (call.url.endsWith('/events')) {
        const snapshot = committed
        if (++historyReads === 2) committed = true
        return json(200, [
          event(1, 'REQUESTED'),
          event(2, 'SUBMITTED', { previousStatus: 'REQUESTED', currentStatus: 'PENDING' }),
          ...(snapshot ? [event(3, 'CONFIRMED', { previousStatus: 'PENDING', currentStatus: 'CONFIRMED' })] : []),
        ])
      }
      await Promise.resolve()
      await Promise.resolve()
      return json(200, committed ? operation({ status: 'CONFIRMED', completedAt: '2026-12-20T12:01:00Z' }) : operation())
    })
    render(<OperationDetail operationId={ID} onClose={() => {}} onLoaded={() => {}} />)

    await flush()
    await advance(DETAIL_POLL_MS)
    await advance(DETAIL_POLL_MS)
    await advance(DETAIL_POLL_MS * 5)

    expect(screen.getByText(/Portabilidade confirmada pela Central/)).toBeTruthy()
    const titles = [...screen.getByRole('list', { name: /Histórico de eventos/ }).querySelectorAll('.timeline__title')]
    expect(titles.map((title) => title.firstChild?.textContent)).toEqual([
      'Solicitação registrada',
      'Enviada à Central',
      'Confirmada pela Central',
    ])
    const detailReads = calls.filter((call) => call.url === `/api/v1/operations/${ID}`).length
    await advance(DETAIL_POLL_MS * 5)
    expect(calls.filter((call) => call.url === `/api/v1/operations/${ID}`)).toHaveLength(detailReads)
  })
})
