package dev.challenge.portability.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.challenge.portability.CentralStub.Reply;
import dev.challenge.portability.IntegrationTest;
import dev.challenge.portability.domain.Authorization;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

class ScheduleApiTest extends IntegrationTest {

    private static final String AGENDA = "/beneficiarios/BEN-001/agenda";

    @Test
    void deniesScheduleWithoutLocalAuthorizationAndDoesNotCallTheCentral() {
        assertThat(schedule("BEN-001")).hasStatus(HttpStatus.FORBIDDEN)
                .bodyJson().extractingPath("$.code").isEqualTo("BENEFICIARY_NOT_AUTHORIZED");
        assertThat(CENTRAL.received()).isEmpty();
    }

    @Test
    void returnsOnlyAuthorizedAgreementsWithEligibility() {
        authorizations.save(new Authorization("BEN-001", "CONV-001", "ext-1", Instant.now()));
        LocalDate today = LocalDate.now();
        CENTRAL.reply("GET", AGENDA, Reply.json(200, "[" + String.join(",",
                item("PAR-1", "CONV-001", today.minusMonths(1), "DESCONTADA"),
                item("PAR-2", "CONV-001", today, "ABERTA"),
                item("PAR-3", "CONV-001", today.plusMonths(1), "ABERTA"),
                item("PAR-4", "CONV-001", today.plusMonths(2), "EM_PORTABILIDADE"),
                item("PAR-5", "CONV-002", today.plusMonths(1), "ABERTA")) + "]"));

        MvcTestResult result = schedule("BEN-001");

        assertThat(result).hasStatusOk().bodyJson()
                .extractingPath("$[*].installmentId").asArray().containsExactly("PAR-1", "PAR-2", "PAR-3", "PAR-4");
        assertThat(result).bodyJson()
                .extractingPath("$[*].eligible").asArray().containsExactly(false, false, true, false);
        assertThat(result).bodyJson().extractingPath("$[2]").isEqualTo(Map.of(
                "installmentId", "PAR-3", "agreementId", "CONV-001", "amount", 350.00,
                "deductionDate", today.plusMonths(1).toString(), "status", "ABERTA", "eligible", true,
                "creditor", "Banco Alfa (ficticio)",
                "receivingAccount", Map.of("bank", "901", "branch", "0001", "account", "10001-1")));
    }

    @Test
    void centralDenialIsReportedAsNotAuthorized() {
        authorizations.save(new Authorization("BEN-001", "CONV-001", "ext-1", Instant.now()));
        CENTRAL.reply("GET", AGENDA, Reply.json(403, "{\"status\":403}"));

        assertThat(schedule("BEN-001")).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void discardsScheduleWithInvalidSignature() {
        authorizations.save(new Authorization("BEN-001", "CONV-001", "ext-1", Instant.now()));
        CENTRAL.reply("GET", AGENDA, Reply.json(200, "[]").signedAs(""));

        assertThat(schedule("BEN-001")).hasStatus(HttpStatus.BAD_GATEWAY)
                .bodyJson().extractingPath("$.code").isEqualTo("CENTRAL_INVALID_SIGNATURE");
    }

    @Test
    void rejectsInvalidBeneficiaryId() {
        assertThat(schedule("BEN_001")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(CENTRAL.received()).isEmpty();
    }

    private MvcTestResult schedule(String beneficiaryId) {
        return mockMvc.get().uri("/api/v1/beneficiaries/{id}/schedule", beneficiaryId).exchange();
    }

    private static String item(String id, String agreement, LocalDate date, String status) {
        return """
                {"parcelaId":"%s","convenioId":"%s","valor":350.00,"dataDesconto":"%s","status":"%s",
                 "credor":"Banco Alfa (ficticio)","contaRecebimento":{"banco":"901","agencia":"0001","conta":"10001-1"}}"""
                .formatted(id, agreement, date, status);
    }
}
