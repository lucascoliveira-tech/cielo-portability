import type { OperationStatus } from '../api'
import { statusLabel, statusTone } from '../format'

/** Status is conveyed by text, not only by color. */
export function StatusBadge({ status }: { status: OperationStatus }) {
  return <span className={`badge badge--${statusTone(status)}`}>{statusLabel(status)}</span>
}
