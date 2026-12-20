package dev.challenge.portability.domain;

/** REQUESTED and PENDING are both shown as pending; CONFIRMED and REJECTED are terminal. */
public enum OperationStatus {
    REQUESTED,
    PENDING,
    CONFIRMED,
    REJECTED
}
