package dev.challenge.portability;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PortabilityApplicationTest extends IntegrationTest {

    @Test
    void healthEndpointReportsUpWithDatabase() {
        assertThat(mockMvc.get().uri("/actuator/health"))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo("UP");
    }
}
