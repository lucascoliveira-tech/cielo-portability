import type { Installment, Operation, OperationEvent } from '../api'

export const installment = (installmentId: string, overrides: Partial<Installment> = {}): Installment => ({
  installmentId,
  agreementId: 'CONV-001',
  amount: 350,
  deductionDate: '2027-06-05',
  status: 'ABERTA',
  eligible: true,
  creditor: 'Banco Alfa (ficticio)',
  receivingAccount: { bank: '901', branch: '0001', account: '10001-1' },
  ...overrides,
})

export const operation = (overrides: Partial<Operation> = {}): Operation => ({
  id: '0b8f2c1e-0000-4000-8000-000000000001',
  beneficiaryId: 'BEN-001',
  status: 'PENDING',
  protocol: 'PROTO-1',
  assigneeCreditor: 'Banco Gama (ficticio)',
  destinationAccount: { bank: '903', branch: '0003', account: '12345-6' },
  installments: [
    {
      installmentId: 'PAR-0102',
      agreementId: 'CONV-001',
      amount: 350,
      deductionDate: '2027-06-05',
      originalCreditor: 'Banco Alfa (ficticio)',
      originalAccount: { bank: '901', branch: '0001', account: '10001-1' },
    },
  ],
  rejectionReason: null,
  lastIntegrationFailure: null,
  consecutiveFailures: 0,
  submissionAttempts: 1,
  nextAttemptAt: null,
  createdAt: '2026-12-20T12:00:00Z',
  updatedAt: '2026-12-20T12:00:01Z',
  completedAt: null,
  ...overrides,
})

export const event = (sequence: number, type: OperationEvent['type'], overrides: Partial<OperationEvent> = {}): OperationEvent => ({
  sequence,
  type,
  previousStatus: null,
  currentStatus: 'REQUESTED',
  details: null,
  occurredAt: '2026-12-20T12:00:00Z',
  ...overrides,
})
