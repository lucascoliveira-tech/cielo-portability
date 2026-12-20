import { ApiError } from './api'

/**
 * business: the request was understood and refused (fix the input, do not just retry).
 * technical: infrastructure or Central failure; the outcome may be unknown and retrying is safe.
 */
export type ErrorKind = 'business' | 'technical'

export type Feedback = {
  kind: ErrorKind
  /** Problem `code` from the API, NETWORK_ERROR when no response arrived, or null. */
  code: string | null
  title: string
  message: string
  items: string[]
}

const TECHNICAL: Record<string, [string, string]> = {
  NETWORK_ERROR: ['Sem resposta do servidor', 'Não foi possível contatar a API. Verifique a conexão e tente novamente.'],
  CENTRAL_TIMEOUT: ['A Central não respondeu a tempo', 'Tente novamente; repetir a solicitação é seguro.'],
  CENTRAL_UNAVAILABLE: ['Central indisponível', 'A Central está fora do ar no momento. Tente novamente em instantes.'],
  CENTRAL_INVALID_SIGNATURE: [
    'Falha na verificação de integridade',
    'A resposta da Central não passou na verificação de assinatura e foi descartada. Tente novamente.',
  ],
  CENTRAL_UNEXPECTED_RESPONSE: ['Resposta inesperada da Central', 'Tente novamente em instantes.'],
  INTERNAL_ERROR: ['Erro interno', 'Ocorreu um erro inesperado. Tente novamente.'],
}

const BUSINESS: Record<string, [string, string]> = {
  BENEFICIARY_NOT_AUTHORIZED: [
    'Beneficiário sem autorização',
    'Registre a autorização (opt-in) do beneficiário antes de consultar a agenda ou solicitar portabilidade.',
  ],
  AGREEMENT_NOT_FOUND: ['Convênio não encontrado', 'O convênio informado não pertence a este beneficiário.'],
  INSTALLMENT_NOT_ELIGIBLE: ['Parcelas não elegíveis', 'Revise a seleção: apenas parcelas abertas e futuras podem ser portadas.'],
  INSTALLMENT_IN_ACTIVE_OPERATION: ['Parcelas em outra operação', 'Algumas parcelas já participam de uma operação ativa.'],
  IDEMPOTENCY_KEY_CONFLICT: ['Solicitação conflitante', 'Esta chave de envio já foi usada com outros dados. Reinicie o envio.'],
  OPERATION_NOT_FOUND: ['Operação não encontrada', 'A operação solicitada não existe.'],
  INVALID_REQUEST: ['Dados inválidos', 'Verifique os campos informados.'],
}

/** Translates any thrown value into user feedback, keeping business refusals apart from technical failures. */
export function describeError(error: unknown): Feedback {
  if (!(error instanceof ApiError)) {
    return { kind: 'technical', code: null, title: 'Erro inesperado', message: 'Tente novamente.', items: [] }
  }
  const code = error.problem.code ?? null
  // Server details (ineligibility reasons, invalid field) are listed as returned by the API, under a Portuguese summary.
  const detail = error.problem.detail ? [error.problem.detail] : []
  const items = error.problem.reasons ?? error.problem.installmentIds ?? (code === 'INVALID_REQUEST' ? detail : [])
  const technical = (code ? TECHNICAL[code] : undefined) ?? (error.status === 0 || error.status >= 500 ? TECHNICAL.INTERNAL_ERROR : undefined)
  if (technical) {
    return { kind: 'technical', code, title: technical[0], message: technical[1], items: [] }
  }
  const business = code ? BUSINESS[code] : undefined
  if (business) {
    return { kind: 'business', code, title: business[0], message: business[1], items }
  }
  return {
    kind: 'business',
    code,
    title: 'Solicitação recusada',
    message: `A API recusou a solicitação (HTTP ${error.status}).`,
    items: items.length > 0 ? items : detail,
  }
}

/** Integration failure codes stored on an operation (lastIntegrationFailure), in Portuguese. */
export const integrationFailureLabel = (code: string) =>
  ({
    CENTRAL_TIMEOUT: 'a Central não respondeu a tempo',
    CENTRAL_UNAVAILABLE: 'a Central estava indisponível',
    CENTRAL_INVALID_SIGNATURE: 'a resposta da Central falhou na verificação de assinatura',
    CENTRAL_UNEXPECTED_RESPONSE: 'a Central enviou uma resposta inesperada',
  })[code] ?? code
