package dev.challenge.portability.application;

/** Technical failure talking to the Central. It does not mean a business rejection. */
public class CentralIntegrationException extends RuntimeException {

    public enum Failure {
        TIMEOUT,
        UNAVAILABLE,
        INVALID_SIGNATURE,
        UNEXPECTED_RESPONSE
    }

    private final Failure failure;

    public CentralIntegrationException(Failure failure, String message) {
        super(message);
        this.failure = failure;
    }

    public CentralIntegrationException(Failure failure, String message, Throwable cause) {
        super(message, cause);
        this.failure = failure;
    }

    public Failure getFailure() {
        return failure;
    }
}
