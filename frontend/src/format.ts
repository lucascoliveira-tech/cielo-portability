import type { OperationEvent, OperationStatus } from './api'

const currency = new Intl.NumberFormat('pt-BR', { style: 'currency', currency: 'BRL' })

export const formatMoney = (amount: number) => currency.format(amount)

/** Sums monetary values in integer cents to avoid floating-point drift. */
export const sumMoney = (amounts: number[]) => amounts.reduce((cents, amount) => cents + Math.round(amount * 100), 0) / 100

/** ISO date (YYYY-MM-DD) to DD/MM/YYYY without time-zone conversion. */
export const formatDate = (isoDate: string) => {
  const [year, month, day] = isoDate.split('-')
  return `${day}/${month}/${year}`
}

/** API instants are UTC; they are shown in the user's local time. */
export const formatDateTime = (instant: string | null) =>
  instant ? new Date(instant).toLocaleString('pt-BR', { dateStyle: 'short', timeStyle: 'medium' }) : '—'

/** REQUESTED and PENDING are both shown as pending (business rule). */
export const statusLabel = (status: OperationStatus) =>
  ({ REQUESTED: 'Pendente', PENDING: 'Pendente', CONFIRMED: 'Confirmada', REJECTED: 'Rejeitada' })[status]

export const statusTone = (status: OperationStatus) =>
  ({ REQUESTED: 'pending', PENDING: 'pending', CONFIRMED: 'success', REJECTED: 'danger' })[status]

export const installmentStatusLabel = (status: string) =>
  ({ ABERTA: 'Aberta', DESCONTADA: 'Descontada', EM_PORTABILIDADE: 'Em portabilidade' })[status] ?? status

export const eventLabel = (type: OperationEvent['type']) =>
  ({
    REQUESTED: 'Solicitação registrada',
    SUBMITTED: 'Enviada à Central',
    INTEGRATION_FAILURE: 'Falha de integração',
    CONFIRMED: 'Confirmada pela Central',
    REJECTED: 'Rejeitada pela Central',
  })[type]
