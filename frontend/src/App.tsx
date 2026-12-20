import { useCallback, useRef, useState } from 'react'
import { api, isTerminal, type Installment, type Operation } from './api'
import { AuthorizationForm } from './components/AuthorizationForm'
import { ErrorAlert } from './components/ErrorAlert'
import { OperationDetail } from './components/OperationDetail'
import { OperationsPanel } from './components/OperationsPanel'
import { PortabilityForm } from './components/PortabilityForm'
import { ScheduleTable } from './components/ScheduleTable'
import { describeError, integrationFailureLabel, type Feedback } from './errors'

/**
 * Banner text for the submitted operation. A failure on a REQUESTED operation concerns the submission itself (it will
 * be resubmitted); on a PENDING one the Central already accepted it, and only the status check failed (it will be
 * consulted again).
 */
function submissionMessage(operation: Operation) {
  const failure = operation.lastIntegrationFailure
  if (operation.status === 'REQUESTED' && failure) {
    return `O envio à Central ainda não foi confirmado (${integrationFailureLabel(failure)}). A operação está pendente e será reenviada automaticamente; não é necessário solicitar de novo.`
  }
  if (failure) {
    return `A Central recebeu a solicitação, mas a última consulta da situação falhou (${integrationFailureLabel(failure)}). A operação segue pendente e a consulta da situação será repetida automaticamente; não é necessário solicitar de novo.`
  }
  return 'A Central recebeu a solicitação e a operação aguarda a decisão.'
}

export default function App() {
  const [beneficiaryId, setBeneficiaryId] = useState<string | null>(null)
  const [schedule, setSchedule] = useState<Installment[] | null>(null)
  const [scheduleLoading, setScheduleLoading] = useState(false)
  const [scheduleError, setScheduleError] = useState<Feedback | null>(null)
  const [selectedIds, setSelectedIds] = useState<ReadonlySet<string>>(new Set())
  const [submitted, setSubmitted] = useState<Operation | null>(null)
  const [operationsReload, setOperationsReload] = useState(0)
  const [operationId, setOperationId] = useState<string | null>(null)
  const latestSchedule = useRef(0)
  // The beneficiary currently shown. Asynchronous results for any other beneficiary (a late schedule or a late
  // submission response after the user switched) are obsolete and ignored.
  const currentBeneficiary = useRef<string | null>(null)

  const loadSchedule = useCallback(async (id: string) => {
    const request = ++latestSchedule.current
    setScheduleLoading(true)
    setScheduleError(null)
    try {
      const installments = await api.schedule(id)
      if (request !== latestSchedule.current || id !== currentBeneficiary.current) return
      setSchedule(installments)
      // Keeps only selections that are still eligible after a refresh.
      const eligible = new Set(installments.filter((item) => item.eligible).map((item) => item.installmentId))
      setSelectedIds((current) => new Set([...current].filter((selected) => eligible.has(selected))))
    } catch (caught) {
      // The last loaded schedule (and the form state built on it) is kept when a refresh fails.
      if (request === latestSchedule.current && id === currentBeneficiary.current) setScheduleError(describeError(caught))
    } finally {
      if (request === latestSchedule.current) setScheduleLoading(false)
    }
  }, [])

  const consult = useCallback(
    (id: string) => {
      if (id !== beneficiaryId) {
        setSchedule(null)
        setSelectedIds(new Set())
        setSubmitted(null)
        setOperationId(null)
      }
      currentBeneficiary.current = id
      setBeneficiaryId(id)
      setOperationsReload((value) => value + 1)
      void loadSchedule(id)
    },
    [beneficiaryId, loadSchedule],
  )

  const toggle = (installmentId: string) =>
    setSelectedIds((current) => {
      const next = new Set(current)
      if (next.has(installmentId)) next.delete(installmentId)
      else next.add(installmentId)
      return next
    })

  const onSubmitted = (operation: Operation) => {
    if (operation.beneficiaryId !== currentBeneficiary.current) return
    setSubmitted(operation)
    setSelectedIds(new Set())
    setOperationId(operation.id)
    setOperationsReload((value) => value + 1)
    void loadSchedule(operation.beneficiaryId)
  }

  const onOperationLoaded = useCallback(
    (operation: Operation, statusChanged: boolean) => {
      if (operation.beneficiaryId !== currentBeneficiary.current) return
      // The submission banner follows its operation and disappears once the outcome is final (the detail shows it).
      setSubmitted((current) => {
        if (current?.id !== operation.id) return current
        return isTerminal(operation.status) ? null : operation
      })
      if (statusChanged) {
        setOperationsReload((value) => value + 1)
        void loadSchedule(operation.beneficiaryId)
      }
    },
    [loadSchedule],
  )

  // The banner describes the operation open in the detail; it is dropped when that operation is no longer followed.
  const selectOperation = (id: string | null) => {
    setOperationId(id)
    setSubmitted((current) => (current?.id === id ? current : null))
  }

  const selected = schedule?.filter((installment) => selectedIds.has(installment.installmentId)) ?? []

  return (
    <>
      <header className="topbar">
        <div className="container">
          <p className="topbar__eyebrow">Consignado</p>
          <h1>Portabilidade de descontos em folha</h1>
        </div>
      </header>
      <main className="container layout">
        <AuthorizationForm onConsult={consult} />

        <section className="card" aria-labelledby="schedule-title" aria-busy={scheduleLoading}>
          <div className="card__header">
            <h2 id="schedule-title">2. Agenda de descontos {beneficiaryId ? `de ${beneficiaryId}` : ''}</h2>
            {beneficiaryId && (
              <button
                type="button"
                className="button button--secondary"
                onClick={() => void loadSchedule(beneficiaryId)}
                disabled={scheduleLoading}
              >
                Atualizar
              </button>
            )}
          </div>
          {!beneficiaryId && <p className="empty">Informe um beneficiário e consulte a agenda.</p>}
          {scheduleLoading && schedule === null && <p className="muted">Consultando a agenda na Central…</p>}
          {scheduleError && (
            <ErrorAlert
              feedback={scheduleError}
              onRetry={beneficiaryId ? () => void loadSchedule(beneficiaryId) : undefined}
              retryDisabled={scheduleLoading}
            />
          )}
          {schedule !== null && schedule.length === 0 && (
            <p className="empty">Nenhuma parcela encontrada para os convênios autorizados.</p>
          )}
          {schedule !== null && schedule.length > 0 && (
            <ScheduleTable installments={schedule} selected={selectedIds} onToggle={toggle} />
          )}
        </section>

        {beneficiaryId && schedule !== null && (
          <PortabilityForm key={beneficiaryId} beneficiaryId={beneficiaryId} selected={selected} onSubmitted={onSubmitted} />
        )}

        <div aria-live="polite">
          {submitted && (
            <div
              className={`notice ${submitted.lastIntegrationFailure ? 'notice--warning' : 'notice--success'}`}
              role="status"
            >
              <p>
                <strong>Solicitação registrada.</strong> {submissionMessage(submitted)}
              </p>
            </div>
          )}
        </div>

        <div className="split">
          <OperationsPanel
            key={beneficiaryId ?? 'all'}
            beneficiaryId={beneficiaryId}
            reloadToken={operationsReload}
            selectedId={operationId}
            onSelect={selectOperation}
          />
          {operationId && (
            <OperationDetail
              key={operationId}
              operationId={operationId}
              onClose={() => selectOperation(null)}
              onLoaded={onOperationLoaded}
            />
          )}
        </div>
      </main>
    </>
  )
}
