package dev.challenge.portability.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.challenge.portability.CentralStub;
import dev.challenge.portability.CentralStub.Reply;
import dev.challenge.portability.IntegrationTest;
import dev.challenge.portability.adapter.central.HmacSigner;
import dev.challenge.portability.application.InstallmentInActiveOperationException;
import dev.challenge.portability.application.OperationCommand;
import dev.challenge.portability.application.OperationService;
import dev.challenge.portability.application.OperationView;
import dev.challenge.portability.domain.Authorization;
import dev.challenge.portability.domain.ReceivingAccount;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

class OperationApiTest extends IntegrationTest {

    private static final String AGENDA = "/beneficiarios/BEN-001/agenda";
    private static final String OPERATIONS = "/operacoes-portabilidade";
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    @Autowired
    OperationService service;

    @BeforeEach
    protected void authorizedBeneficiaryWithSchedule() {
        authorizations.save(new Authorization("BEN-001", "CONV-001", "ext-1", Instant.now()));
        CENTRAL.reply("GET", AGENDA, Reply.json(200, "[" + String.join(",",
                item("PAR-1", "CONV-001", TODAY.plusMonths(1), "ABERTA"),
                item("PAR-2", "CONV-001", TODAY.plusMonths(2), "ABERTA"),
                item("PAR-3", "CONV-001", TODAY.minusMonths(1), "DESCONTADA"),
                item("PAR-4", "CONV-001", TODAY.plusMonths(3), "EM_PORTABILIDADE"),
                item("PAR-5", "CONV-002", TODAY.plusMonths(1), "ABERTA")) + "]"));
        CENTRAL.reply("POST", OPERATIONS, Reply.json(202, "{\"protocolo\":\"11111111-1111-4111-8111-111111111111\"}"));
    }

    @Test
    void persistsRequestedBeforeSubmittingThenMovesToPendingWithProtocol() {
        AtomicReference<String> statusDuringCentralCall = new AtomicReference<>();
        CENTRAL.onRequest(request -> {
            if (request.path().equals(OPERATIONS)) {
                statusDuringCentralCall.set(jdbc.queryForObject(
                        "select status from portability_operations where id = ?::uuid", String.class,
                        request.idempotencyKey()));
            }
        });

        MvcTestResult result = submit("key-1", request(List.of("PAR-2", "PAR-1")));

        assertThat(result).hasStatus(HttpStatus.ACCEPTED).bodyJson()
                .extractingPath("$.status").isEqualTo("PENDING");
        assertThat(result).bodyJson().extractingPath("$.protocol").isEqualTo("11111111-1111-4111-8111-111111111111");
        assertThat(result).bodyJson().extractingPath("$.lastIntegrationFailure").isNull();
        assertThat(result).bodyJson().extractingPath("$.installments[*].installmentId").asArray()
                .containsExactly("PAR-1", "PAR-2");
        assertThat(result).bodyJson().extractingPath("$.installments[0].originalAccount.account")
                .isEqualTo("10001-1");
        assertThat(result).bodyJson().extractingPath("$.createdAt").asString().endsWith("Z");
        // Committed and visible to another connection while the Central call was in flight.
        assertThat(statusDuringCentralCall).hasValue("REQUESTED");
        assertThat(events()).containsExactly("REQUESTED:null->REQUESTED", "SUBMITTED:REQUESTED->PENDING");
    }

    @Test
    void submitsSignedRequestWithStableOperationKeyAndSortedInstallments() {
        String operationId = id(submit("key-1", request(List.of("PAR-2", "PAR-1"))));

        CentralStub.Received sent = CENTRAL.received("POST", OPERATIONS).getFirst();
        assertThat(sent.idempotencyKey()).isEqualTo(operationId);
        assertThat(sent.bodyText()).isEqualTo("""
                {"beneficiarioId":"BEN-001","parcelas":["PAR-1","PAR-2"],"credorCessionario":"Banco Gama (ficticio)",\
                "contaRecebimento":{"banco":"903","agencia":"0003","conta":"30003-9"}}""");
        assertThat(new HmacSigner(SECRET).verify(
                HmacSigner.requestMessage("POST", OPERATIONS, operationId, sent.body()), sent.signature())).isTrue();
    }

    @Test
    void identicalRetryReturnsTheSameOperationWithoutCallingTheCentralAgain() {
        String first = id(submit("key-1", request(List.of("PAR-1", "PAR-2"))));

        Map<String, Object> reordered = Map.of("beneficiaryId", "BEN-001", "installmentIds", List.of("PAR-2", "PAR-1"),
                "assigneeCreditor", "  Banco Gama (ficticio) ",
                "destinationAccount", Map.of("bank", "903", "branch", " 0003", "account", "30003-9"));
        MvcTestResult retry = submit("key-1", reordered);

        assertThat(retry).hasStatus(HttpStatus.ACCEPTED);
        assertThat(id(retry)).isEqualTo(first);
        assertThat(CENTRAL.received("POST", OPERATIONS)).hasSize(1);
        assertThat(count("portability_operations")).isEqualTo(1);
    }

    @Test
    void sameKeyWithDifferentPayloadIsAConflict() {
        submit("key-1", request(List.of("PAR-1")));

        assertThat(submit("key-1", request(List.of("PAR-2")))).hasStatus(HttpStatus.CONFLICT)
                .bodyJson().extractingPath("$.code").isEqualTo("IDEMPOTENCY_KEY_CONFLICT");
        assertThat(count("portability_operations")).isEqualTo(1);
    }

    @Test
    void concurrentSubmissionsWithTheSameKeyCreateOneOperationAndOneCentralSubmission() throws Exception {
        CENTRAL.reply("POST", OPERATIONS,
                Reply.json(202, "{\"protocolo\":\"11111111-1111-4111-8111-111111111111\"}").delayedBy(Duration.ofMillis(100)));

        List<Future<OperationView>> results = concurrently(8, attempt -> service.submit("key-same", command("PAR-1")));

        List<String> ids = new ArrayList<>();
        for (Future<OperationView> result : results) {
            ids.add(result.get().operation().getId().toString());
        }
        assertThat(ids).containsOnly(ids.getFirst());
        assertThat(count("portability_operations")).isEqualTo(1);
        assertThat(CENTRAL.received("POST", OPERATIONS)).hasSize(1);
    }

    @Test
    void concurrentOperationsForTheSameInstallmentLetOnlyOneProceed() throws Exception {
        List<Future<OperationView>> results = concurrently(8,
                attempt -> service.submit("key-" + attempt, command("PAR-1")));

        int succeeded = 0;
        int conflicts = 0;
        for (Future<OperationView> result : results) {
            try {
                result.get();
                succeeded++;
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(InstallmentInActiveOperationException.class);
                conflicts++;
            }
        }
        assertThat(succeeded).isEqualTo(1);
        assertThat(conflicts).isEqualTo(7);
        assertThat(count("portability_operations")).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from operation_installments where installment_id = 'PAR-1' and active",
                Integer.class)).isEqualTo(1);
        assertThat(CENTRAL.received("POST", OPERATIONS)).hasSize(1);
    }

    @Test
    void installmentInAnActiveOperationIsRejectedAndShownAsNotEligible() {
        submit("key-1", request(List.of("PAR-1")));
        int scheduleCalls = CENTRAL.received("GET", AGENDA).size();

        MvcTestResult second = submit("key-2", request(List.of("PAR-1", "PAR-2")));

        assertThat(second).hasStatus(HttpStatus.CONFLICT).bodyJson()
                .extractingPath("$.code").isEqualTo("INSTALLMENT_IN_ACTIVE_OPERATION");
        assertThat(second).bodyJson().extractingPath("$.installmentIds").asArray().containsExactly("PAR-1");
        assertThat(CENTRAL.received("GET", AGENDA)).hasSize(scheduleCalls);
        assertThat(mockMvc.get().uri("/api/v1/beneficiaries/BEN-001/schedule").exchange()).bodyJson()
                .extractingPath("$[?(@.installmentId == 'PAR-1')].eligible").asArray().containsExactly(false);
    }

    @Test
    void rejectsIneligibleOrForeignInstallmentsWithoutPersistingOrCallingTheCentral() {
        MvcTestResult result = submit("key-1", request(List.of("PAR-1", "PAR-3", "PAR-4", "PAR-5", "PAR-9")));

        assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT).bodyJson()
                .extractingPath("$.code").isEqualTo("INSTALLMENT_NOT_ELIGIBLE");
        assertThat(result).bodyJson().extractingPath("$.reasons").asArray().hasSize(4).satisfiesExactly(
                reason -> assertThat(reason.toString()).startsWith("PAR-3 is not open"),
                reason -> assertThat(reason.toString()).startsWith("PAR-4 is not open"),
                reason -> assertThat(reason.toString()).startsWith("PAR-5 is not in the beneficiary's authorized"),
                reason -> assertThat(reason.toString()).startsWith("PAR-9 is not in the beneficiary's authorized"));
        assertThat(count("portability_operations")).isZero();
        assertThat(CENTRAL.received("POST", OPERATIONS)).isEmpty();
    }

    @Test
    void requiresAuthorizationOfTheBeneficiary() {
        Map<String, Object> other = Map.of("beneficiaryId", "BEN-002", "installmentIds", List.of("PAR-1"),
                "assigneeCreditor", "Banco Gama (ficticio)",
                "destinationAccount", Map.of("bank", "903", "branch", "0003", "account", "30003-9"));

        assertThat(submit("key-1", other)).hasStatus(HttpStatus.FORBIDDEN)
                .bodyJson().extractingPath("$.code").isEqualTo("BENEFICIARY_NOT_AUTHORIZED");
        assertThat(CENTRAL.received()).isEmpty();
    }

    @Test
    void validatesTheRequestAndTheIdempotencyKey() {
        Map<String, Object> valid = request(List.of("PAR-1"));

        assertThat(mockMvc.post().uri("/api/v1/operations").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(valid)).exchange()).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(submit("key with spaces", valid)).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(submit("key-1", request(List.of()))).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(submit("key-1", request(List.of("PAR-1", "PAR-1")))).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(submit("key-1", Map.of("beneficiaryId", "BEN-001", "installmentIds", List.of("PAR-1"),
                "assigneeCreditor", " ", "destinationAccount", Map.of("bank", "903", "branch", "0003",
                        "account", "30003-9")))).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(submit("key-1", Map.of("beneficiaryId", "BEN-001", "installmentIds", List.of("PAR-1"),
                "assigneeCreditor", "Banco Gama", "destinationAccount", Map.of("bank", "9A3", "branch", "0003",
                        "account", "30003-9")))).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(count("portability_operations")).isZero();
        assertThat(CENTRAL.received()).isEmpty();
    }

    @Test
    void uncertainSubmissionFailuresKeepTheOperationRequestedAndReserved() {
        assertFailureKeepsRequested(Reply.json(202, "{\"protocolo\":\"11111111-1111-4111-8111-111111111111\"}").delayedBy(Duration.ofSeconds(2)),
                "CENTRAL_TIMEOUT");
        assertFailureKeepsRequested(Reply.json(202, "{\"protocolo\":\"11111111-1111-4111-8111-111111111111\"}").signedAs("00".repeat(32)),
                "CENTRAL_INVALID_SIGNATURE");
        assertFailureKeepsRequested(Reply.json(503, "{}"), "CENTRAL_UNAVAILABLE");
        assertFailureKeepsRequested(Reply.json(500, "{}"), "CENTRAL_UNEXPECTED_RESPONSE");
    }

    @Test
    void retryAfterAnUncertainFailureReturnsTheStoredOperationWithoutResubmitting() {
        CENTRAL.reply("POST", OPERATIONS, Reply.json(503, "{}"));
        String first = id(submit("key-1", request(List.of("PAR-1"))));
        CENTRAL.reply("POST", OPERATIONS, Reply.json(202, "{\"protocolo\":\"11111111-1111-4111-8111-111111111111\"}"));

        MvcTestResult retry = submit("key-1", request(List.of("PAR-1")));

        assertThat(id(retry)).isEqualTo(first);
        assertThat(retry).bodyJson().extractingPath("$.status").isEqualTo("REQUESTED");
        assertThat(CENTRAL.received("POST", OPERATIONS)).hasSize(1);
    }

    @Test
    void scheduleLookupFailureHappensBeforeAnythingIsPersisted() {
        CENTRAL.reply("GET", AGENDA, Reply.json(503, "{}"));

        assertThat(submit("key-1", request(List.of("PAR-1")))).hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
                .bodyJson().extractingPath("$.code").isEqualTo("CENTRAL_UNAVAILABLE");
        assertThat(count("portability_operations")).isZero();
    }

    private void assertFailureKeepsRequested(Reply reply, String code) {
        resetState();
        authorizedBeneficiaryWithSchedule();
        CENTRAL.reply("POST", OPERATIONS, reply);

        MvcTestResult result = submit("key-1", request(List.of("PAR-1")));

        assertThat(result).hasStatus(HttpStatus.ACCEPTED).bodyJson().extractingPath("$.status").isEqualTo("REQUESTED");
        assertThat(result).bodyJson().extractingPath("$.lastIntegrationFailure").isEqualTo(code);
        assertThat(result).bodyJson().extractingPath("$.protocol").isNull();
        assertThat(events()).containsExactly("REQUESTED:null->REQUESTED", "INTEGRATION_FAILURE:REQUESTED->REQUESTED");
        assertThat(jdbc.queryForObject("select submission_attempts from portability_operations", Integer.class))
                .isEqualTo(1);
        // The outcome is unknown, so the installment stays reserved and nothing is rejected locally.
        assertThat(submit("key-2", request(List.of("PAR-1")))).hasStatus(HttpStatus.CONFLICT);
    }

    private MvcTestResult submit(String idempotencyKey, Map<String, Object> body) {
        return mockMvc.post().uri("/api/v1/operations").header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)).exchange();
    }

    private static Map<String, Object> request(List<String> installmentIds) {
        return Map.of("beneficiaryId", "BEN-001", "installmentIds", installmentIds,
                "assigneeCreditor", "Banco Gama (ficticio)",
                "destinationAccount", Map.of("bank", "903", "branch", "0003", "account", "30003-9"));
    }

    private static OperationCommand command(String installmentId) {
        return new OperationCommand("BEN-001", List.of(installmentId), "Banco Gama (ficticio)",
                new ReceivingAccount("903", "0003", "30003-9"));
    }

    private static String id(MvcTestResult result) {
        return JSON.readTree(result.getResponse().getContentAsByteArray()).get("id").asString();
    }

    private List<String> events() {
        return jdbc.queryForList("""
                select type || ':' || coalesce(previous_status, 'null') || '->' || current_status
                from operation_events order by sequence_number""", String.class);
    }

    private int count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Integer.class);
    }

    private static <T> List<Future<T>> concurrently(int attempts, IntFunction<T> attempt) {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(attempts)) {
            for (int i = 0; i < attempts; i++) {
                int number = i;
                futures.add(executor.submit((Callable<T>) () -> {
                    start.await();
                    return attempt.apply(number);
                }));
            }
            start.countDown();
        }
        return futures;
    }

    private static String item(String id, String agreement, LocalDate date, String status) {
        return """
                {"parcelaId":"%s","convenioId":"%s","valor":350.00,"dataDesconto":"%s","status":"%s",
                 "credor":"Banco Alfa (ficticio)","contaRecebimento":{"banco":"901","agencia":"0001","conta":"10001-1"}}"""
                .formatted(id, agreement, date, status);
    }
}
