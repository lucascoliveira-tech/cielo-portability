import type { Feedback } from '../errors'

type Props = {
  feedback: Feedback
  onRetry?: () => void
  retryDisabled?: boolean
}

/** Business refusals and technical failures look and read differently; only technical ones offer a retry. */
export function ErrorAlert({ feedback, onRetry, retryDisabled }: Props) {
  const technical = feedback.kind === 'technical'
  return (
    <div className={`alert ${technical ? 'alert--technical' : 'alert--business'}`} role="alert">
      <p className="alert__kind">{technical ? 'Falha técnica — é seguro tentar novamente' : 'Solicitação recusada'}</p>
      <p className="alert__title">{feedback.title}</p>
      <p>{feedback.message}</p>
      {feedback.items.length > 0 && (
        <ul className="alert__items">
          {feedback.items.map((item) => (
            <li key={item}>{item}</li>
          ))}
        </ul>
      )}
      {technical && onRetry && (
        <button type="button" className="button button--secondary" onClick={onRetry} disabled={retryDisabled}>
          Tentar novamente
        </button>
      )}
    </div>
  )
}
