package dev.challenge.portability;

import static org.assertj.core.api.Assertions.assertThat;

import dev.challenge.portability.domain.ReceivingAccount;
import dev.challenge.portability.domain.ScheduledInstallment;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** F09/L2: "today" for eligibility is the UTC date, whatever the JVM default time zone is. */
class TimeConfigTest {

    // 01:30 UTC on 5 June is still 4 June (22:30) in America/Sao_Paulo.
    private static final Instant BOUNDARY = Instant.parse("2027-06-05T01:30:00Z");

    @Test
    void applicationClockIsUtc() {
        assertThat(new TimeConfig().clock().getZone()).isEqualTo(ZoneOffset.UTC);
    }

    @Test
    void eligibilityAtTheDayBoundaryFollowsTheUtcDate() {
        Clock utc = Clock.fixed(BOUNDARY, new TimeConfig().clock().getZone());
        LocalDate today = LocalDate.now(utc);

        assertThat(today).isEqualTo(LocalDate.parse("2027-06-05"));
        assertThat(LocalDate.ofInstant(BOUNDARY, ZoneId.of("America/Sao_Paulo"))).isEqualTo("2027-06-04");
        assertThat(installment("2027-06-05").isEligibleOn(today)).as("deducted today (UTC)").isFalse();
        assertThat(installment("2027-06-06").isEligibleOn(today)).as("deducted tomorrow (UTC)").isTrue();
    }

    private static ScheduledInstallment installment(String deductionDate) {
        return new ScheduledInstallment("PAR-1", "CONV-001", new BigDecimal("350.00"), LocalDate.parse(deductionDate),
                ScheduledInstallment.OPEN, "Banco Alfa (ficticio)", new ReceivingAccount("901", "0001", "10001-1"));
    }
}
