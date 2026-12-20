import { useRef, useState, type FormEvent } from 'react'
import { api, type Installment, type Operation, type PortabilityRequest } from '../api'
import { describeError, type Feedback } from '../errors'
import { formatMoney, sumMoney } from '../format'
import { clearSubmissionKey, keyFor } from '../submissionKey'
import { ErrorAlert } from './ErrorAlert'

/** Same limit as the API and the Central (installmentIds: 1 to 50). */
export const MAX_INSTALLMENTS = 50

type Props = {
  beneficiaryId: string
  selected: Installment[]
  onSubmitted: (operation: Operation) => void
}

/**
 * Sends one logical submission with one Idempotency-Key: the key is kept (in sessionStorage, also across a reload)
 * while the payload is unchanged, so a retry after a lost response or a technical failure reaches the same operation
 * instead of creating another one.
 */
export function PortabilityForm({ beneficiaryId, selected, onSubmitted }: Props) {
  const [creditor, setCreditor] = useState('')
  const [bank, setBank] = useState('')
  const [branch, setBranch] = useState('')
  const [account, setAccount] = useState('')
  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState<Feedback | null>(null)
  const inFlight = useRef(false)

  const total = sumMoney(selected.map((installment) => installment.amount))
  const tooMany = selected.length > MAX_INSTALLMENTS

  const submit = async () => {
    // The ref blocks a second click before React re-renders the disabled button.
    if (inFlight.current || selected.length === 0 || tooMany) return
    inFlight.current = true
    setSubmitting(true)
    setError(null)
    const request: PortabilityRequest = {
      beneficiaryId,
      installmentIds: selected.map((installment) => installment.installmentId),
      assigneeCreditor: creditor.trim(),
      destinationAccount: { bank: bank.trim(), branch: branch.trim(), account: account.trim() },
    }
    let key: string | null = null
    try {
      key = await keyFor(request)
      const operation = await api.submitOperation(key, request)
      clearSubmissionKey(key)
      onSubmitted(operation)
    } catch (caught) {
      const feedback = describeError(caught)
      // Technical failures keep the key so "Tentar novamente" repeats the same submission. A changed payload gets a
      // new key anyway; a key the API reports as conflicting is dropped (only if it is still this submission's key).
      if (feedback.code === 'IDEMPOTENCY_KEY_CONFLICT' && key !== null) {
        clearSubmissionKey(key)
      }
      setError(feedback)
    } finally {
      inFlight.current = false
      setSubmitting(false)
    }
  }

  const onSubmit = (event: FormEvent) => {
    event.preventDefault()
    void submit()
  }

  return (
    <section className="card" aria-labelledby="portability-title">
      <h2 id="portability-title">3. Solicitar portabilidade</h2>
      <p className="summary" aria-live="polite">
        {selected.length === 0
          ? 'Selecione ao menos uma parcela elegível na agenda.'
          : `${selected.length} parcela(s) selecionada(s) — total ${formatMoney(total)}`}
        {tooMany && ` Selecione no máximo ${MAX_INSTALLMENTS} parcelas por solicitação.`}
      </p>
      <form className="form-grid" onSubmit={onSubmit}>
        <label className="field field--wide">
          <span>Novo credor (cessionário)</span>
          <input
            name="assigneeCreditor"
            value={creditor}
            onChange={(event) => setCreditor(event.target.value)}
            required
            maxLength={100}
            placeholder="Banco Gama (fictício)"
            autoComplete="off"
          />
        </label>
        <fieldset className="fieldset">
          <legend>Conta de recebimento do novo credor</legend>
          <div className="field">
            <label htmlFor="bank">Banco</label>
            <input
              id="bank"
              name="bank"
              value={bank}
              onChange={(event) => setBank(event.target.value)}
              required
              pattern="[0-9]{3}"
              inputMode="numeric"
              maxLength={3}
              placeholder="903"
              aria-describedby="bank-hint"
              autoComplete="off"
            />
            <small id="bank-hint" className="muted">
              3 dígitos
            </small>
          </div>
          <div className="field">
            <label htmlFor="branch">Agência</label>
            <input
              id="branch"
              name="branch"
              value={branch}
              onChange={(event) => setBranch(event.target.value)}
              required
              pattern="[0-9]{1,10}"
              inputMode="numeric"
              maxLength={10}
              placeholder="0003"
              aria-describedby="branch-hint"
              autoComplete="off"
            />
            <small id="branch-hint" className="muted">
              Até 10 dígitos
            </small>
          </div>
          <div className="field">
            <label htmlFor="account">Conta</label>
            <input
              id="account"
              name="account"
              value={account}
              onChange={(event) => setAccount(event.target.value)}
              required
              pattern="[0-9]+(-[0-9Xx])?"
              maxLength={20}
              placeholder="12345-6"
              aria-describedby="account-hint"
              autoComplete="off"
            />
            <small id="account-hint" className="muted">
              Dígitos, com dígito verificador opcional (ex.: 12345-6)
            </small>
          </div>
        </fieldset>
        <div className="actions">
          <button type="submit" className="button" disabled={submitting || selected.length === 0 || tooMany}>
            {submitting ? 'Enviando…' : 'Solicitar portabilidade'}
          </button>
        </div>
      </form>
      {error && <ErrorAlert feedback={error} onRetry={() => void submit()} retryDisabled={submitting} />}
    </section>
  )
}
