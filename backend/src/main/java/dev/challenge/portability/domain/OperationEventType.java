package dev.challenge.portability.domain;

public enum OperationEventType {
    /** Local operation persisted before any Central call. */
    REQUESTED,
    /** Central accepted the submission and returned a protocol. */
    SUBMITTED,
    /** Technical failure talking to the Central; the outcome may be unknown. */
    INTEGRATION_FAILURE
}
