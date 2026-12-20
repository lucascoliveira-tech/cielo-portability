import { useCallback, useEffect, useRef, useState } from 'react'
import { api, isTerminal, type OperationSummary } from '../api'
import { describeError, type Feedback } from '../errors'
import { formatDateTime, formatMoney } from '../format'
import { usePolling } from '../usePolling'
import { ErrorAlert } from './ErrorAlert'
import { StatusBadge } from './StatusBadge'

export const LIST_POLL_MS = 5000

type Props = {
  beneficiaryId: string | null
  /** Changing this value reloads the list (after a submission or a terminal transition). The parent remounts the
   *  panel (key) when the beneficiary changes, so a list never shows another beneficiary's operations. */
  reloadToken: number
  selectedId: string | null
  onSelect: (operationId: string) => void
}

export function OperationsPanel({ beneficiaryId, reloadToken, selectedId, onSelect }: Props) {
  const [operations, setOperations] = useState<OperationSummary[] | null>(null)
  const [refreshing, setRefreshing] = useState(false)
  const [error, setError] = useState<Feedback | null>(null)
  const latestRequest = useRef(0)

  const load = useCallback(async () => {
    const request = ++latestRequest.current
    try {
      const result = await api.operations(beneficiaryId ?? undefined)
      if (request === latestRequest.current) {
        setOperations(result)
        setError(null)
      }
    } catch (caught) {
      if (request === latestRequest.current) setError(describeError(caught))
    }
  }, [beneficiaryId])

  const refresh = async () => {
    setRefreshing(true)
    await load()
    setRefreshing(false)
  }

  useEffect(() => {
    // oxlint-disable-next-line react/set-state-in-effect -- load() sets state only after the awaited request resolves.
    void load()
  }, [load, reloadToken])

  const hasPending = operations?.some((operation) => !isTerminal(operation.status)) ?? false
  usePolling(load, hasPending, LIST_POLL_MS)
  const loading = refreshing || (operations === null && error === null)

  return (
    <section className="card" aria-labelledby="operations-title" aria-busy={loading}>
      <div className="card__header">
        <h2 id="operations-title">4. Operações {beneficiaryId ? `de ${beneficiaryId}` : ''}</h2>
        <button type="button" className="button button--secondary" onClick={() => void refresh()} disabled={loading}>
          Atualizar
        </button>
      </div>
      {hasPending && <p className="muted">Há operações pendentes; a lista é atualizada automaticamente.</p>}
      {error && <ErrorAlert feedback={error} onRetry={() => void refresh()} retryDisabled={loading} />}
      {operations === null && error === null && <p className="muted">Carregando operações…</p>}
      {operations !== null && operations.length === 0 && (
        <p className="empty">Nenhuma operação registrada{beneficiaryId ? ' para este beneficiário' : ''}.</p>
      )}
      {operations !== null && operations.length > 0 && (
        <div className="table-wrap">
          <table>
            <caption className="visually-hidden">Operações de portabilidade, mais recentes primeiro</caption>
            <thead>
              <tr>
                <th scope="col">Criada em</th>
                <th scope="col">Beneficiário</th>
                <th scope="col">Parcelas</th>
                <th scope="col" className="numeric">
                  Total
                </th>
                <th scope="col">Novo credor</th>
                <th scope="col">Situação</th>
                <th scope="col">
                  <span className="visually-hidden">Ações</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {operations.map((operation) => (
                <tr key={operation.id} className={operation.id === selectedId ? 'is-selected' : ''}>
                  <td>{formatDateTime(operation.createdAt)}</td>
                  <td>{operation.beneficiaryId}</td>
                  <td>{operation.installmentIds.join(', ')}</td>
                  <td className="numeric">{formatMoney(operation.totalAmount)}</td>
                  <td>{operation.assigneeCreditor}</td>
                  <td>
                    <StatusBadge status={operation.status} />
                    {operation.lastIntegrationFailure && !isTerminal(operation.status) && (
                      <span className="muted block">Falha de integração — nova tentativa automática</span>
                    )}
                  </td>
                  <td>
                    <button
                      type="button"
                      className="button button--link"
                      onClick={() => onSelect(operation.id)}
                      aria-current={operation.id === selectedId ? 'true' : undefined}
                    >
                      Detalhes<span className="visually-hidden"> da operação de {formatDateTime(operation.createdAt)}</span>
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  )
}
