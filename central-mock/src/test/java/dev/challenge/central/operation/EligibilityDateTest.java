package dev.challenge.central.operation;

import static org.assertj.core.api.Assertions.assertThat;

import dev.challenge.central.IntegrationTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * F09/L2: eligibility uses the UTC date of the application clock, like the portability API. The clock is fixed at
 * 01:30 UTC on 5 June 2027, when it is still 4 June in America/Sao_Paulo: an installment deducted on 5 June is no
 * longer in the future, one deducted on 5 July still is.
 */
class EligibilityDateTest extends IntegrationTest {

    private static final String OPERATIONS = "/operacoes-portabilidade";

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {

        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(Instant.parse("2027-06-05T01:30:00Z"), ZoneOffset.UTC);
        }
    }

    @Test
    void installmentDeductedOnTheCurrentUtcDateIsNotEligible() {
        authorize("BEN-001", "CONV-001");

        String protocol = post(OPERATIONS, "key-today", portability("BEN-001", List.of("PAR-0102"))).json()
                .get("protocolo").asString();

        var status = get(OPERATIONS + "/" + protocol).json();
        assertThat(status.get("status").asString()).isEqualTo("REJEITADA");
        assertThat(status.get("motivoRejeicao").asString()).contains("PAR-0102 nao esta aberta com desconto futuro");
    }

    @Test
    void installmentDeductedAfterTheCurrentUtcDateIsEligible() {
        authorize("BEN-001", "CONV-001");

        String protocol = post(OPERATIONS, "key-next", portability("BEN-001", List.of("PAR-0103"))).json()
                .get("protocolo").asString();

        assertThat(get(OPERATIONS + "/" + protocol).json().get("status").asString()).isIn("PENDENTE", "CONFIRMADA");
    }
}
