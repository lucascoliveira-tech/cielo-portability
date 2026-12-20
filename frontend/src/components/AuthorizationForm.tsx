import { useState, type FormEvent } from 'react'
import { api, type Authorization } from '../api'
import { describeError, type Feedback } from '../errors'
import { ErrorAlert } from './ErrorAlert'

const ID_PATTERN = '[A-Za-z0-9\\-]{1,20}'

type Props = {
  /** Called with the beneficiary whose schedule should be shown. */
  onConsult: (beneficiaryId: string) => void
}

export function AuthorizationForm({ onConsult }: Props) {
  const [beneficiaryId, setBeneficiaryId] = useState('')
  const [agreementId, setAgreementId] = useState('')
  const [busy, setBusy] = useState(false)
  const [authorization, setAuthorization] = useState<Authorization | null>(null)
  const [error, setError] = useState<Feedback | null>(null)

  const authorize = async (event: FormEvent) => {
    event.preventDefault()
    if (busy) return
    setBusy(true)
    setError(null)
    setAuthorization(null)
    try {
      const result = await api.authorize(beneficiaryId.trim(), agreementId.trim())
      setAuthorization(result)
      onConsult(result.beneficiaryId)
    } catch (caught) {
      setError(describeError(caught))
    } finally {
      setBusy(false)
    }
  }

  const beneficiary = beneficiaryId.trim()

  return (
    <section className="card" aria-labelledby="authorization-title">
      <h2 id="authorization-title">1. Autorização e agenda</h2>
      <p className="hint">
        Registre a autorização (opt-in) para cada convênio e consulte a agenda de descontos. A agenda mostra apenas os
        convênios autorizados. Dados fictícios de demonstração: BEN-001 (CONV-001, CONV-002 — confirmação), BEN-002
        (CONV-003 — rejeição) e BEN-003 (CONV-004 — timeout).
      </p>
      <form className="form-grid" onSubmit={authorize}>
        <label className="field">
          <span>Beneficiário</span>
          <input
            name="beneficiaryId"
            value={beneficiaryId}
            onChange={(event) => setBeneficiaryId(event.target.value)}
            required
            pattern={ID_PATTERN}
            maxLength={20}
            placeholder="BEN-001"
            autoComplete="off"
          />
        </label>
        <label className="field">
          <span>Convênio</span>
          <input
            name="agreementId"
            value={agreementId}
            onChange={(event) => setAgreementId(event.target.value)}
            required
            pattern={ID_PATTERN}
            maxLength={20}
            placeholder="CONV-001"
            autoComplete="off"
          />
        </label>
        <div className="actions">
          <button type="submit" className="button" disabled={busy}>
            {busy ? 'Registrando…' : 'Registrar autorização'}
          </button>
          <button
            type="button"
            className="button button--secondary"
            disabled={busy || !beneficiary}
            onClick={() => onConsult(beneficiary)}
          >
            Consultar agenda
          </button>
        </div>
      </form>
      <div aria-live="polite">
        {authorization && (
          <p className="notice notice--success">
            Autorização registrada para {authorization.beneficiaryId} no convênio {authorization.agreementId} (ID na
            Central: {authorization.externalAuthorizationId}).
          </p>
        )}
      </div>
      {error && <ErrorAlert feedback={error} />}
    </section>
  )
}
