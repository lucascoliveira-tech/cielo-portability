package dev.challenge.central.beneficiary;

/** Deterministic outcome of portability operations for a seeded beneficiary. */
public enum SimulationScenario {
    /** Operations are confirmed after the decision delay. */
    CONFIRM,
    /** Operations are rejected after the decision delay. */
    REJECT,
    /** The first 202 response is delayed beyond the client's timeout; the operation is still persisted and confirmed. */
    TIMEOUT
}
