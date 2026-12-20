package dev.challenge.portability.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ProcessingPropertiesTest {

    private final ProcessingProperties properties = new ProcessingProperties(20, Duration.ofSeconds(30),
            new ProcessingProperties.Retry(Duration.ofSeconds(2), 2.0, Duration.ofMinutes(1)),
            new ProcessingProperties.Polling(Duration.ofSeconds(2), Duration.ofSeconds(1), Duration.ofMinutes(1)));

    @Test
    void retryDelayGrowsExponentiallyUpToTheMaximum() {
        assertThat(IntStream.rangeClosed(1, 8).mapToObj(properties::retryDelay).map(Duration::toSeconds))
                .containsExactly(2L, 4L, 8L, 16L, 32L, 60L, 60L, 60L);
        assertThat(properties.retryDelay(10_000)).isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void pollDelayUsesBoundedRetryAfterOrTheDefault() {
        assertThat(properties.pollDelay(null)).isEqualTo(Duration.ofSeconds(2));
        assertThat(properties.pollDelay(Duration.ofSeconds(7))).isEqualTo(Duration.ofSeconds(7));
        assertThat(properties.pollDelay(Duration.ZERO)).isEqualTo(Duration.ofSeconds(1));
        assertThat(properties.pollDelay(Duration.ofHours(1))).isEqualTo(Duration.ofMinutes(1));
    }
}
