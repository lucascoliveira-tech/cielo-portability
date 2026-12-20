import { useCallback, useEffect, useRef, useState } from 'react'
import { api, isTerminal, type Operation, type OperationEvent, type OperationStatus } from '../api'
import { describeError, integrationFailureLabel, type Feedback } from '../errors'
import { eventLabel, formatDate, formatDateTime, formatMoney, statusLabel, sumMoney } from '../format'
import { usePolling } from '../usePolling'
import { ErrorAlert } from './ErrorAlert'
import { StatusBadge } from './StatusBadge'

export const DETAIL_POLL_MS = 3000

type Props = {
  operationId: string
  onClose: () => void
  /**
   * Called after every successful load; `statusChanged` is true when the status differs from the previous load
   * (for example, to refresh the schedule after a terminal state).
   */
  onLoaded: (operation: Operation, statusChanged: boolean) => void
}

// REQUESTED and PENDING share the "Pendente" label, so a transition between them is shown as a single status.
const transition = (previous: OperationStatus | null, current: OperationStatus) =>
  previous && statusLabel(previous) !== statusLabel(current)
    ? `${statusLabel(previous)} → ${statusLabel(current)}`
    : statusLabel(current)

export function OperationDetail({ operationId, onClose, onLoaded }: Props) {
  const [operation, setOperation] = useState<Operation | null>(null)
  const [events, setEvents] = useState<OperationEvent[]>([])
  const [error, setError] = useState<Feedback | null>(null)
  const [refreshing, setRefreshing] = useState(false)
  const lastStatus = useRef<OperationStatus | null>(null)
  const latestRequest = useRef(0)
  const loadedListener = useRef(onLoaded)

  useEffect(() => {
    loadedListener.current = onLoaded
  }, [onLoaded])

  const load = useCallback(async () => {
    const request = ++latestRequest.current
    try {
      // History is read after the detail: a transition and its event commit together, so a history read that starts
      // after a terminal status was observed always contains the final event. Reading both in parallel could show a
      // terminal status with an incomplete history, and polling would then stop.
      const detail = await api.operation(operationId)
      const history = await api.events(operationId)
      if (request !== latestRequest.current) return
      setOperation(detail)
      setEvents([...history].sort((a, b) => a.sequence - b.sequence))
      setError(null)
      const statusChanged = lastStatus.current !== null && lastStatus.current !== detail.status
      lastStatus.current = detail.status
      loadedListener.current(detail, statusChanged)
    } catch (caught) {
      if (request === latestRequest.current) setError(describeError(caught))
    }
  }, [operationId])

  const refresh = async () => {
    setRefreshing(true)
    await load()
    setRefreshing(false)
  }

  // The parent remounts this component (key) for another operation, so the first load starts from empty state.
  useEffect(() => {
    // oxlint-disable-next-line react/set-state-in-effect -- load() sets state only after the awaited request resolves.
    void load()
  }, [load])

  // Polls only while the operation is pending; a confirmed or rejected operation is final.
  const pending = operation !== null && !isTerminal(operation.status)
  usePolling(load, pending, DETAIL_POLL_MS)
  const loading = refreshing || (operation === null && error === null)

  return (
    <section className="card" aria-labelledby="detail-title" aria-busy={loading}>
      <div className="card__header">
        <h2 id="detail-title">Detalhes da operação</h2>
        <button type="button" className="button button--secondary" onClick={onClose}>
          Fechar
        </button>
      </div>
      {error && <ErrorAlert feedback={error} onRetry={() => void refresh()} retryDisabled={loading} />}
      {operation === null && !error && <p className="muted">Carregando detalhes…</p>}
      {operation !== null && (
        <>
          <div aria-live="polite">
            <p className="detail-status">
              <StatusBadge status={operation.status} />
              {pending && <span className="muted"> Aguardando a Central — atualização automática.</span>}
            </p>
            {operation.status === 'CONFIRMED' && (
              <p className="notice notice--success">
                Portabilidade confirmada pela Central. As parcelas passam a ser pagas a {operation.assigneeCreditor}.
              </p>
            )}
            {operation.status === 'REJECTED' && (
              <div className="alert alert--business" role="alert">
                <p className="alert__kind">Rejeição de negócio</p>
                <p className="alert__title">A Central rejeitou a portabilidade</p>
                <p>Motivo: {operation.rejectionReason ?? 'não informado'}</p>
                <p>As parcelas foram liberadas e podem ser incluídas em uma nova solicitação.</p>
              </div>
            )}
            {pending && operation.lastIntegrationFailure && (
              <div className="alert alert--technical" role="status">
                <p className="alert__kind">Falha de integração recuperável — não é uma rejeição</p>
                <p>
                  Na última tentativa, {integrationFailureLabel(operation.lastIntegrationFailure)}. A operação segue
                  pendente e o sistema tentará novamente automaticamente
                  {operation.nextAttemptAt ? ` a partir de ${formatDateTime(operation.nextAttemptAt)}` : ''}.
                </p>
                <p className="muted">
                  Falhas consecutivas: {operation.consecutiveFailures} · Envios à Central: {operation.submissionAttempts}
                </p>
              </div>
            )}
          </div>

          <dl className="details">
            <div>
              <dt>Operação</dt>
              <dd className="mono">{operation.id}</dd>
            </div>
            <div>
              <dt>Protocolo na Central</dt>
              <dd className="mono">{operation.protocol ?? 'Ainda não atribuído'}</dd>
            </div>
            <div>
              <dt>Beneficiário</dt>
              <dd>{operation.beneficiaryId}</dd>
            </div>
            <div>
              <dt>Novo credor</dt>
              <dd>{operation.assigneeCreditor}</dd>
            </div>
            <div>
              <dt>Conta de destino</dt>
              <dd>
                Banco {operation.destinationAccount.bank} · Ag. {operation.destinationAccount.branch} · Conta{' '}
                {operation.destinationAccount.account}
              </dd>
            </div>
            <div>
              <dt>Total</dt>
              <dd>{formatMoney(sumMoney(operation.installments.map((installment) => installment.amount)))}</dd>
            </div>
            <div>
              <dt>Criada em</dt>
              <dd>{formatDateTime(operation.createdAt)}</dd>
            </div>
            <div>
              <dt>Concluída em</dt>
              <dd>{formatDateTime(operation.completedAt)}</dd>
            </div>
          </dl>

          <h3>Parcelas</h3>
          <div className="table-wrap">
            <table>
              <caption className="visually-hidden">Parcelas da operação</caption>
              <thead>
                <tr>
                  <th scope="col">Parcela</th>
                  <th scope="col">Convênio</th>
                  <th scope="col" className="numeric">
                    Valor
                  </th>
                  <th scope="col">Data do desconto</th>
                  <th scope="col">Credor original</th>
                </tr>
              </thead>
              <tbody>
                {operation.installments.map((installment) => (
                  <tr key={installment.installmentId}>
                    <th scope="row">{installment.installmentId}</th>
                    <td>{installment.agreementId}</td>
                    <td className="numeric">{formatMoney(installment.amount)}</td>
                    <td>{formatDate(installment.deductionDate)}</td>
                    <td>{installment.originalCreditor}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <h3>Histórico de eventos</h3>
          {events.length === 0 ? (
            <p className="empty">Nenhum evento registrado.</p>
          ) : (
            <ol className="timeline" aria-label="Histórico de eventos em ordem cronológica">
              {events.map((event) => (
                <li key={event.sequence} className={`timeline__item timeline__item--${event.type.toLowerCase()}`}>
                  <p className="timeline__title">
                    {eventLabel(event.type)}
                    <span className="muted"> · {transition(event.previousStatus, event.currentStatus)}</span>
                  </p>
                  <p className="muted">
                    <time dateTime={event.occurredAt}>{formatDateTime(event.occurredAt)}</time>
                  </p>
                  {event.details && <p className="timeline__details">{event.details}</p>}
                </li>
              ))}
            </ol>
          )}
        </>
      )}
    </section>
  )
}
