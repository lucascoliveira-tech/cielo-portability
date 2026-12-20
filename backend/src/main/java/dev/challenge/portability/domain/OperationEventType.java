package dev.challenge.portability.domain;

public enum OperationEventType {
    /** Local operation persisted before any Central call. */
    REQUESTED,
    /** Central accepted the submission and returned a protocol. */
    SUBMITTED,
    /** Technical failure talking to the Central; the outcome may be unknown. Never a business rejection. */
    INTEGRATION_FAILURE,
    /** Central confirmed the operation; installment reservations were released. */
    CONFIRMED,
    /** Central rejected the operation; installment reservations were released. */
    REJECTED
}
