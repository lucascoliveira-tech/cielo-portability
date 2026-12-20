package dev.challenge.portability.adapter.central;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param baseUrl        scheme, host and port of the Central, without a path
 * @param hmacSecret     shared HMAC-SHA256 secret, provided by the environment
 * @param connectTimeout time allowed to open a connection
 * @param readTimeout    time allowed for a complete response
 */
@ConfigurationProperties("central")
public record CentralProperties(String baseUrl, String hmacSecret, Duration connectTimeout, Duration readTimeout) {
}
