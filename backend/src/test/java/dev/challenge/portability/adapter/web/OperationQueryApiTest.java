package dev.challenge.portability.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.challenge.portability.CentralStub.Reply;
import dev.challenge.portability.IntegrationTest;
import dev.challenge.portability.application.OperationCommand;
import dev.challenge.portability.application.OperationProcessor;
import dev.challenge.portability.application.OperationService;
import dev.challenge.portability.domain.Authorization;
import dev.challenge.portability.domain.ReceivingAccount;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Read endpoints, audit history and immutability, redaction, duplicate protocols and Problem consistency. */
class OperationQueryApiTest extends IntegrationTest {

    private static final String OPERATIONS = "/operacoes-portabilidade";
    private static final Reply ACCEPTED = Reply.json(202, "{\"protocolo\":\"11111111-1111-4111-8111-111111111111\"}");

    @Autowired
    OperationService service;

    @Autowired
    OperationProcessor processor;

    @BeforeEach
    void authorizedBeneficiaries() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        for (String beneficiary : List.of("BEN-001", "BEN-002")) {
            authorizations.save(new Authorization(beneficiary, "CONV-" + beneficiary.substring(4), "ext-" + beneficiary,
                    Instant.now()));
            CENTRAL.reply("GET", "/beneficiarios/" + beneficiary + "/agenda", Reply.json(200, "["
                    + item("PAR-" + beneficiary.substring(4) + "1", "CONV-" + beneficiary.substring(4),
                            today.plusMonths(1))
                    + "," + item("PAR-" + beneficiary.substring(4) + "2", "CONV-" + beneficiary.substring(4),
                            today.plusMonths(2))
                    + "]"));
        }
        CENTRAL.reply("POST", OPERATIONS, ACCEPTED);
    }

    @Test
    void returnsOperationDetailsWithSnapshotsAndTerminalRejection() {
        UUID id = submit("key-1", "BEN-001", "PAR-0011");
        CENTRAL.reply("GET", OPERATIONS + "/11111111-1111-4111-8111-111111111111", Reply.json(200,
                "{\"protocolo\":\"11111111-1111-4111-8111-111111111111\",\"status\":\"REJEITADA\",\"motivoRejeicao\":\"Margem insuficiente\"}"));
        makeDue(id);
        processor.processDueOperations();

        MvcTestResult result = mockMvc.get().uri("/api/v1/operations/{id}", id).exchange();

        assertThat(result).hasStatusOk().bodyJson().extractingPath("$.status").isEqualTo("REJECTED");
        assertThat(result).bodyJson().extractingPath("$.rejectionReason").isEqualTo("Margem insuficiente");
        assertThat(result).bodyJson().extractingPath("$.protocol").isEqualTo("11111111-1111-4111-8111-111111111111");
        assertThat(result).bodyJson().extractingPath("$.completedAt").isNotNull();
        assertThat(result).bodyJson().extractingPath("$.nextAttemptAt").isNull();
        assertThat(result).bodyJson().extractingPath("$.lastIntegrationFailure").isNull();
        assertThat(result).bodyJson().extractingPath("$.installments[0].installmentId").isEqualTo("PAR-0011");
        assertThat(result).bodyJson().extractingPath("$.installments[0].originalCreditor")
                .isEqualTo("Banco Alfa (ficticio)");
        assertThat(result).bodyJson().extractingPath("$.destinationAccount.account").isEqualTo("30003-9");
    }

    @Test
    void exposesIntegrationFailureAndScheduledRetryWithoutRejecting() {
        CENTRAL.reply("POST", OPERATIONS, Reply.json(200, "{}").delayedBy(Duration.ofSeconds(2)));
        UUID id = submit("key-1", "BEN-001", "PAR-0011");

        MvcTestResult result = mockMvc.get().uri("/api/v1/operations/{id}", id).exchange();

        assertThat(result).hasStatusOk().bodyJson().extractingPath("$.status").isEqualTo("REQUESTED");
        assertThat(result).bodyJson().extractingPath("$.lastIntegrationFailure").isEqualTo("CENTRAL_TIMEOUT");
        assertThat(result).bodyJson().extractingPath("$.consecutiveFailures").isEqualTo(1);
        assertThat(result).bodyJson().extractingPath("$.submissionAttempts").isEqualTo(1);
        assertThat(result).bodyJson().extractingPath("$.nextAttemptAt").isNotNull();
        assertThat(result).bodyJson().extractingPath("$.rejectionReason").isNull();
    }

    @Test
    void listsRecentOperationsNewestFirstWithoutAccountsAndFiltersByBeneficiary() throws Exception {
        UUID first = submit("key-1", "BEN-001", "PAR-0011");
        CENTRAL.reply("POST", OPERATIONS, Reply.json(202, "{\"protocolo\":\"22222222-2222-4222-8222-222222222222\"}"));
        UUID second = submit("key-2", "BEN-002", "PAR-0021", "PAR-0022");

        MvcTestResult all = mockMvc.get().uri("/api/v1/operations").exchange();

        assertThat(all).hasStatusOk().bodyJson().extractingPath("$[*].id").asArray()
                .containsExactly(second.toString(), first.toString());
        assertThat(all).bodyJson().extractingPath("$[0].installmentIds").asArray().containsExactly("PAR-0021", "PAR-0022");
        assertThat(all).bodyJson().extractingPath("$[0].totalAmount").isEqualTo(700.00);
        assertThat(all.getResponse().getContentAsString()).doesNotContain("30003-9", "10001-1", "destinationAccount");
        assertThat(mockMvc.get().uri("/api/v1/operations?beneficiaryId=BEN-001").exchange()).bodyJson()
                .extractingPath("$[*].id").asArray().containsExactly(first.toString());
        assertThat(mockMvc.get().uri("/api/v1/operations?beneficiaryId=BEN/1").exchange())
                .hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void returnsAuditEventsInChronologicalOrderWithoutSensitiveData() throws Exception {
        CENTRAL.reply("POST", OPERATIONS, ACCEPTED.signedAs("ab12".repeat(16)));
        UUID id = submit("key-1", "BEN-001", "PAR-0011");
        CENTRAL.reply("POST", OPERATIONS, ACCEPTED);
        makeDue(id);
        processor.processDueOperations();
        CENTRAL.reply("GET", OPERATIONS + "/11111111-1111-4111-8111-111111111111",
                Reply.json(200, "{\"protocolo\":\"11111111-1111-4111-8111-111111111111\",\"status\":\"CONFIRMADA\",\"motivoRejeicao\":null}"));
        makeDue(id);
        processor.processDueOperations();

        MvcTestResult result = mockMvc.get().uri("/api/v1/operations/{id}/events", id).exchange();

        assertThat(result).hasStatusOk().bodyJson().extractingPath("$[*].type").asArray()
                .containsExactly("REQUESTED", "INTEGRATION_FAILURE", "SUBMITTED", "CONFIRMED");
        assertThat(result).bodyJson().extractingPath("$[*].currentStatus").asArray()
                .containsExactly("REQUESTED", "REQUESTED", "PENDING", "CONFIRMED");
        assertThat(result).bodyJson().extractingPath("$[0].previousStatus").isNull();
        assertThat(result).bodyJson().extractingPath("$[1].details").asString()
                .startsWith("SUBMISSION INVALID_SIGNATURE");
        List<Long> sequences = jdbc.queryForList(
                "select sequence_number from operation_events where operation_id = ? order by sequence_number",
                Long.class, id);
        assertThat(result).bodyJson().extractingPath("$[*].sequence").asArray()
                .containsExactlyElementsOf(sequences.stream().map(Long::intValue).map(Object.class::cast).toList());
        String body = result.getResponse().getContentAsString();
        assertThat(body).doesNotContain(SECRET, "ab12ab12", "30003-9", "10001-1", "X-Signature:");
    }

    @Test
    void auditEventsCannotBeUpdatedDeletedOrTruncated() {
        UUID id = submit("key-1", "BEN-001", "PAR-0011");
        int before = jdbc.queryForObject("select count(*) from operation_events", Integer.class);

        assertThatThrownBy(() -> jdbc.update("update operation_events set details = 'tampered' where operation_id = ?",
                id)).isInstanceOf(DataAccessException.class).hasMessageContaining("append-only: UPDATE");
        assertThatThrownBy(() -> jdbc.update("delete from operation_events where operation_id = ?", id))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only: DELETE");
        assertThatThrownBy(() -> jdbc.execute("truncate operation_events cascade"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only: TRUNCATE");

        assertThat(jdbc.queryForObject("select count(*) from operation_events", Integer.class)).isEqualTo(before);
        assertThat(jdbc.queryForList("select details from operation_events", String.class))
                .doesNotContain("tampered");
    }

    @Test
    void duplicateCentralProtocolIsARecoverableIntegrationFailure() {
        UUID first = submit("key-1", "BEN-001", "PAR-0011");

        MvcTestResult second = mockMvc.post().uri("/api/v1/operations").header("Idempotency-Key", "key-2")
                .contentType(MediaType.APPLICATION_JSON).content(request("BEN-002", "PAR-0021")).exchange();

        assertThat(second).hasStatus(HttpStatus.ACCEPTED).bodyJson().extractingPath("$.status").isEqualTo("REQUESTED");
        assertThat(second).bodyJson().extractingPath("$.lastIntegrationFailure")
                .isEqualTo("CENTRAL_UNEXPECTED_RESPONSE");
        UUID secondId = UUID.fromString(JSON.readTree(second.getResponse().getContentAsByteArray()).get("id").asString());
        assertThat(mockMvc.get().uri("/api/v1/operations/{id}/events", secondId).exchange()).bodyJson()
                .extractingPath("$[1].details").asString().contains("already assigned to another operation");
        assertThat(jdbc.queryForObject("select status from portability_operations where id = ?", String.class, first))
                .isEqualTo("PENDING");

        // The scheduler handles it the same way, and recovers once the Central issues a distinct protocol.
        makeDue(secondId);
        assertThat(processor.processDueOperations()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select status from portability_operations where id = ?", String.class,
                secondId)).isEqualTo("REQUESTED");
        CENTRAL.reply("POST", OPERATIONS, Reply.json(202, "{\"protocolo\":\"22222222-2222-4222-8222-222222222222\"}"));
        makeDue(secondId);
        processor.processDueOperations();
        assertThat(jdbc.queryForObject("select status from portability_operations where id = ?", String.class,
                secondId)).isEqualTo("PENDING");
    }

    @Test
    void errorsAreConsistentProblemDetailsWithACode() {
        UUID unknown = UUID.randomUUID();
        assertProblem(mockMvc.get().uri("/api/v1/operations/{id}", unknown).exchange(), HttpStatus.NOT_FOUND,
                "OPERATION_NOT_FOUND");
        assertProblem(mockMvc.get().uri("/api/v1/operations/{id}/events", unknown).exchange(), HttpStatus.NOT_FOUND,
                "OPERATION_NOT_FOUND");
        assertProblem(mockMvc.get().uri("/api/v1/operations/not-a-uuid").exchange(), HttpStatus.BAD_REQUEST,
                "INVALID_REQUEST");
        assertProblem(mockMvc.post().uri("/api/v1/operations").contentType(MediaType.APPLICATION_JSON)
                .content(request("BEN-001", "PAR-0011")).exchange(), HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        assertProblem(mockMvc.post().uri("/api/v1/operations").header("Idempotency-Key", "k")
                .contentType(MediaType.APPLICATION_JSON).content("{broken").exchange(), HttpStatus.BAD_REQUEST,
                "INVALID_REQUEST");
        assertProblem(mockMvc.delete().uri("/api/v1/operations/{id}", unknown).exchange(),
                HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED");
        assertProblem(mockMvc.get().uri("/api/v1/unknown").exchange(), HttpStatus.NOT_FOUND, "NOT_FOUND");
    }

    private static void assertProblem(MvcTestResult result, HttpStatus status, String code) {
        assertThat(result).hasStatus(status).hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson().extractingPath("$.code").isEqualTo(code);
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(status.value());
    }

    private UUID submit(String key, String beneficiaryId, String... installmentIds) {
        return service.submit(key, new OperationCommand(beneficiaryId, List.of(installmentIds),
                "Banco Gama (ficticio)", new ReceivingAccount("903", "0003", "30003-9"))).operation().getId();
    }

    private void makeDue(UUID id) {
        jdbc.update("update portability_operations set next_attempt_at = now() - interval '1 second' where id = ?",
                id);
    }

    private static String request(String beneficiaryId, String installmentId) {
        return """
                {"beneficiaryId":"%s","installmentIds":["%s"],"assigneeCreditor":"Banco Gama (ficticio)",
                 "destinationAccount":{"bank":"903","branch":"0003","account":"30003-9"}}""".formatted(beneficiaryId,
                installmentId);
    }

    private static String item(String id, String agreement, LocalDate date) {
        return """
                {"parcelaId":"%s","convenioId":"%s","valor":350.00,"dataDesconto":"%s","status":"ABERTA",
                 "credor":"Banco Alfa (ficticio)","contaRecebimento":{"banco":"901","agencia":"0001","conta":"10001-1"}}"""
                .formatted(id, agreement, date);
    }
}
