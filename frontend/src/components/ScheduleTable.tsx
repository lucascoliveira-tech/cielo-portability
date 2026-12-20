import type { Installment } from '../api'
import { formatDate, formatMoney, installmentStatusLabel } from '../format'

type Props = {
  installments: Installment[]
  selected: ReadonlySet<string>
  onToggle: (installmentId: string) => void
  disabled?: boolean
}

export function ScheduleTable({ installments, selected, onToggle, disabled }: Props) {
  return (
    <div className="table-wrap">
      <table>
        <caption className="visually-hidden">Agenda de descontos</caption>
        <thead>
          <tr>
            <th scope="col">Selecionar</th>
            <th scope="col">Parcela</th>
            <th scope="col">Convênio</th>
            <th scope="col" className="numeric">
              Valor
            </th>
            <th scope="col">Data do desconto</th>
            <th scope="col">Situação</th>
            <th scope="col">Credor atual</th>
            <th scope="col">Elegibilidade</th>
          </tr>
        </thead>
        <tbody>
          {installments.map((installment) => (
            <tr key={installment.installmentId} className={selected.has(installment.installmentId) ? 'is-selected' : ''}>
              <td>
                {installment.eligible ? (
                  <input
                    type="checkbox"
                    checked={selected.has(installment.installmentId)}
                    onChange={() => onToggle(installment.installmentId)}
                    disabled={disabled}
                    aria-label={`Selecionar parcela ${installment.installmentId}`}
                  />
                ) : (
                  <span aria-hidden="true">—</span>
                )}
              </td>
              <th scope="row">{installment.installmentId}</th>
              <td>{installment.agreementId}</td>
              <td className="numeric">{formatMoney(installment.amount)}</td>
              <td>{formatDate(installment.deductionDate)}</td>
              <td>{installmentStatusLabel(installment.status)}</td>
              <td>
                {installment.creditor}
                <span className="muted block">
                  Banco {installment.receivingAccount.bank} · Ag. {installment.receivingAccount.branch} · Conta{' '}
                  {installment.receivingAccount.account}
                </span>
              </td>
              <td>
                <span className={`badge ${installment.eligible ? 'badge--success' : 'badge--neutral'}`}>
                  {installment.eligible ? 'Elegível' : 'Não elegível'}
                </span>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}
