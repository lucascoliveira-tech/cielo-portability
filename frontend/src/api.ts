// Typed client for the portability API (see README "API"). Uses fetch; every error becomes an ApiError.

export type Account = { bank: string; branch: string; account: string }

export type Authorization = {
  id: string
  beneficiaryId: string
  agreementId: string
  externalAuthorizationId: string
  createdAt: string
}

export type Installment = {
  installmentId: string
  agreementId: string
  amount: number
  deductionDate: string
  status: string
  eligible: boolean
  creditor: string
  receivingAccount: Account
}

export type OperationStatus = 'REQUESTED' | 'PENDING' | 'CONFIRMED' | 'REJECTED'

export type OperationInstallment = {
  installmentId: string
  agreementId: string
  amount: number
  deductionDate: string
  originalCreditor: string
  originalAccount: Account
}

export type Operation = {
  id: string
  beneficiaryId: string
  status: OperationStatus
  protocol: string | null
  assigneeCreditor: string
  destinationAccount: Account
  installments: OperationInstallment[]
  rejectionReason: string | null
  lastIntegrationFailure: string | null
  consecutiveFailures: number
  submissionAttempts: number
  nextAttemptAt: string | null
  createdAt: string
  updatedAt: string
  completedAt: string | null
}

export type OperationSummary = {
  id: string
  beneficiaryId: string
  status: OperationStatus
  protocol: string | null
  assigneeCreditor: string
  installmentIds: string[]
  totalAmount: number
  rejectionReason: string | null
  lastIntegrationFailure: string | null
  createdAt: string
  updatedAt: string
  completedAt: string | null
}

export type OperationEvent = {
  sequence: number
  type: 'REQUESTED' | 'SUBMITTED' | 'INTEGRATION_FAILURE' | 'CONFIRMED' | 'REJECTED'
  previousStatus: OperationStatus | null
  currentStatus: OperationStatus
  details: string | null
  occurredAt: string
}

export type PortabilityRequest = {
  beneficiaryId: string
  installmentIds: string[]
  assigneeCreditor: string
  destinationAccount: Account
}

/** Problem Details returned by the API; `code` identifies the case. */
export type Problem = {
  status?: number
  title?: string
  detail?: string
  code?: string
  reasons?: string[]
  installmentIds?: string[]
}

/** HTTP error with the parsed Problem, or a network failure (status 0) when no response arrived. */
export class ApiError extends Error {
  readonly status: number
  readonly problem: Problem

  constructor(status: number, problem: Problem) {
    super(problem.detail ?? problem.title ?? `HTTP ${status}`)
    this.name = 'ApiError'
    this.status = status
    this.problem = problem
  }
}

export const isTerminal = (status: OperationStatus) => status === 'CONFIRMED' || status === 'REJECTED'

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  let response: Response
  try {
    response = await fetch(path, {
      ...init,
      headers: { Accept: 'application/json', ...(init?.body ? { 'Content-Type': 'application/json' } : {}), ...init?.headers },
    })
  } catch {
    throw new ApiError(0, { code: 'NETWORK_ERROR' })
  }
  const text = await response.text()
  let body: unknown = null
  try {
    body = text ? JSON.parse(text) : null
  } catch {
    // A proxy error page or similar: treated as an unexpected response below.
  }
  if (!response.ok) {
    throw new ApiError(response.status, (body as Problem | null) ?? { status: response.status })
  }
  return body as T
}

export const api = {
  authorize: (beneficiaryId: string, agreementId: string) =>
    request<Authorization>('/api/v1/authorizations', {
      method: 'POST',
      body: JSON.stringify({ beneficiaryId, agreementId }),
    }),

  schedule: (beneficiaryId: string) =>
    request<Installment[]>(`/api/v1/beneficiaries/${encodeURIComponent(beneficiaryId)}/schedule`),

  submitOperation: (idempotencyKey: string, body: PortabilityRequest) =>
    request<Operation>('/api/v1/operations', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: JSON.stringify(body),
    }),

  operations: (beneficiaryId?: string) =>
    request<OperationSummary[]>(
      beneficiaryId ? `/api/v1/operations?beneficiaryId=${encodeURIComponent(beneficiaryId)}` : '/api/v1/operations',
    ),

  operation: (id: string) => request<Operation>(`/api/v1/operations/${encodeURIComponent(id)}`),

  events: (id: string) => request<OperationEvent[]>(`/api/v1/operations/${encodeURIComponent(id)}/events`),
}
