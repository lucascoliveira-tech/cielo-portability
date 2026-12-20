package dev.challenge.central;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Central mock settings.
 *
 * @param hmacSecret shared HMAC-SHA256 secret, provided by the environment
 * @param simulation reproducible simulation timings
 */
@ConfigurationProperties("central")
public record CentralProperties(String hmacSecret, Simulation simulation) {

    /**
     * @param decisionDelay        time between accepting an operation and confirming or rejecting it
     * @param timeoutResponseDelay delay of the first 202 response for beneficiaries in the TIMEOUT scenario
     */
    public record Simulation(Duration decisionDelay, Duration timeoutResponseDelay) {
    }
}
