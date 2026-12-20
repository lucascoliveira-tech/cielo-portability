package dev.challenge.portability.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Scheduler, retry and polling settings for active operations.
 *
 * @param batchSize     operations claimed per scheduler run
 * @param claimDuration how long a claim protects an operation; must exceed one complete Central call
 * @param retry         backoff after technical failures: initialDelay * multiplier^(failures - 1), capped at maxDelay
 * @param polling       status checks: Retry-After if present (bounded to [minInterval, maxInterval]), else
 *                      defaultInterval
 */
@ConfigurationProperties("operations.processing")
public record ProcessingProperties(int batchSize, Duration claimDuration, Retry retry, Polling polling) {

    public record Retry(Duration initialDelay, double multiplier, Duration maxDelay) {
    }

    public record Polling(Duration defaultInterval, Duration minInterval, Duration maxInterval) {
    }

    /** Delay before the next attempt after {@code consecutiveFailures} failures in a row (1 for the first). */
    public Duration retryDelay(int consecutiveFailures) {
        double millis = retry.initialDelay().toMillis() * Math.pow(retry.multiplier(), consecutiveFailures - 1);
        return millis >= retry.maxDelay().toMillis() ? retry.maxDelay() : Duration.ofMillis((long) millis);
    }

    /** Next status check: the Central's Retry-After within bounds, or the default interval. */
    public Duration pollDelay(Duration retryAfter) {
        if (retryAfter == null) {
            return polling.defaultInterval();
        }
        if (retryAfter.compareTo(polling.minInterval()) < 0) {
            return polling.minInterval();
        }
        return retryAfter.compareTo(polling.maxInterval()) > 0 ? polling.maxInterval() : retryAfter;
    }
}
