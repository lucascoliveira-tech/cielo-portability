package dev.challenge.portability.application;

import java.time.Duration;

/**
 * Status reported by the Central for a protocol.
 *
 * @param retryAfter the Central's Retry-After hint while pending, or null
 */
public record CentralOperationStatus(State state, String rejectionReason, Duration retryAfter) {

    public enum State {
        PENDING,
        CONFIRMED,
        REJECTED
    }
}
