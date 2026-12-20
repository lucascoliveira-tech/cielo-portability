package dev.challenge.portability;

import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * All application time is UTC: timestamps come from this clock and "today" is the UTC date. Microsecond ticks match
 * PostgreSQL's timestamp precision, so returned values equal stored ones.
 */
@Configuration(proxyBeanMethods = false)
class TimeConfig {

    @Bean
    Clock clock() {
        return Clock.tick(Clock.systemUTC(), Duration.ofNanos(1_000));
    }
}
