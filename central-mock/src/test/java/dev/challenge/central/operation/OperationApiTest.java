package dev.challenge.central.operation;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.challenge.central.IntegrationTest;
import java.io.UncheckedIOException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class OperationApiTest extends IntegrationTest {

    private static final String OPERATIONS = "/operacoes-portabilidade";

    @Autowired
    OperationService operationService;

    @Test
    void acceptsEligibleOperationThenConfirmsAndTransfersOnlySelectedInstallments() {
        authorize("BEN-001", "CONV-001");

        CentralResponse accepted = post(OPERATIONS, "key-confirm", portability("BEN-001", List.of("PAR-0102", "PAR-0103")));

        assertThat(accepted.status()).isEqualTo(202);
        String protocol = accepted.json().get("protocolo").asString();
        CentralResponse pending = status(protocol);
        assertThat(pending.json().get("status").asString()).isEqualTo("PENDENTE");
        assertThat(pending.headers().firstValue("Retry-After")).isPresent();
        assertThat(installment("BEN-001", "PAR-0102").get("status").asString()).isEqualTo("EM_PORTABILIDADE");

        assertThat(operationService.decideDueOperations()).isEqualTo(1);

        CentralResponse confirmed = status(protocol);
        assertThat(confirmed.json().get("status").asString()).isEqualTo("CONFIRMADA");
        assertThat(confirmed.json().get("motivoRejeicao").isNull()).isTrue();
        assertThat(confirmed.headers().firstValue("Retry-After")).isEmpty();
        for (String id : List.of("PAR-0102", "PAR-0103")) {
            JsonNode transferred = installment("BEN-001", id);
            assertThat(transferred.get("status").asString()).isEqualTo("ABERTA");
            assertThat(transferred.get("credor").asString()).isEqualTo("Banco Gama (ficticio)");
            assertThat(transferred.get("contaRecebimento").get("conta").asString()).isEqualTo("30003-9");
        }
        assertThat(installment("BEN-001", "PAR-0104").get("contaRecebimento").get("conta").asString())
                .isEqualTo("10001-1");
    }

    @Test
    void rejectionScenarioKeepsOriginalAccountAndReleasesInstallments() {
        authorize("BEN-002", "CONV-003");
        String protocol = post(OPERATIONS, "key-reject", portability("BEN-002", List.of("PAR-0301")))
                .json().get("protocolo").asString();

        operationService.decideDueOperations();

        JsonNode rejected = status(protocol).json();
        assertThat(rejected.get("status").asString()).isEqualTo("REJEITADA");
        assertThat(rejected.get("motivoRejeicao").asString()).isEqualTo(OperationService.SIMULATED_REJECTION);
        JsonNode installment = installment("BEN-002", "PAR-0301");
        assertThat(installment.get("status").asString()).isEqualTo("ABERTA");
        assertThat(installment.get("credor").asString()).isEqualTo("Banco Alfa (ficticio)");
        assertThat(installment.get("contaRecebimento").get("conta").asString()).isEqualTo("30003-3");
    }

    @Test
    void decisionIsAppliedOnlyOnce() {
        authorize("BEN-001", "CONV-001");
        String protocol = post(OPERATIONS, "key-once", portability("BEN-001", List.of("PAR-0102")))
                .json().get("protocolo").asString();

        assertThat(operationService.decideDueOperations()).isEqualTo(1);
        assertThat(operationService.decideDueOperations()).isZero();
        assertThat(status(protocol).json().get("status").asString()).isEqualTo("CONFIRMADA");
    }

    @Test
    void doesNotDecideBeforeTheConfiguredDelay() {
        authorize("BEN-001", "CONV-001");
        post(OPERATIONS, "key-delay", portability("BEN-001", List.of("PAR-0102")));
        jdbc.update("update portability_operations set decide_at = now() + interval '1 hour'");

        assertThat(operationService.decideDueOperations()).isZero();
    }

    @Test
    void replayWithSameKeyAndPayloadReturnsTheOriginalProtocol() {
        authorize("BEN-001", "CONV-001");
        CentralResponse first = post(OPERATIONS, "key-replay", portability("BEN-001", List.of("PAR-0102", "PAR-0103")));
        CentralResponse replay = post(OPERATIONS, "key-replay", portability("BEN-001", List.of("PAR-0103", "PAR-0102")));

        assertThat(replay.status()).isEqualTo(202);
        assertThat(replay.json().get("protocolo").asString()).isEqualTo(first.json().get("protocolo").asString());
        assertThat(countOperations()).isEqualTo(1);
    }

    @Test
    void sameKeyWithDifferentPayloadIsConflict() {
        authorize("BEN-001", "CONV-001");
        post(OPERATIONS, "key-conflict", portability("BEN-001", List.of("PAR-0102")));

        CentralResponse conflict = post(OPERATIONS, "key-conflict", portability("BEN-001", List.of("PAR-0103")));

        assertThat(conflict.status()).isEqualTo(409);
        assertThat(countOperations()).isEqualTo(1);
    }

    @Test
    void concurrentSubmissionsWithSameKeyCreateOneOperation() throws Exception {
        authorize("BEN-001", "CONV-001");
        Map<String, Object> request = portability("BEN-001", List.of("PAR-0102"));

        List<CentralResponse> responses = concurrently(10, attempt -> post(OPERATIONS, "key-concurrent", request));

        assertThat(responses).allSatisfy(response -> assertThat(response.status()).isEqualTo(202));
        assertThat(responses).extracting(response -> response.json().get("protocolo").asString())
                .containsOnly(responses.getFirst().json().get("protocolo").asString());
        assertThat(countOperations()).isEqualTo(1);
    }

    @Test
    void concurrentOperationsForTheSameInstallmentReserveItOnlyOnce() throws Exception {
        authorize("BEN-001", "CONV-001");

        List<CentralResponse> responses = concurrently(10, attempt ->
                post(OPERATIONS, "key-race-" + attempt, portability("BEN-001", List.of("PAR-0102"))));

        assertThat(responses).allSatisfy(response -> assertThat(response.status()).isEqualTo(202));
        assertThat(jdbc.queryForObject(
                "select count(*) from portability_operations where status = 'PENDENTE'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from portability_operations where status = 'REJEITADA'", Integer.class)).isEqualTo(9);
        assertThat(jdbc.queryForObject("""
                select count(*) from installments i
                join portability_operations o on o.protocol = i.reserved_by and o.status = 'PENDENTE'
                where i.id = 'PAR-0102'""", Integer.class)).isEqualTo(1);
    }

    @Test
    void installmentInAnActiveOperationIsRejectedImmediately() {
        authorize("BEN-001", "CONV-001");
        post(OPERATIONS, "key-first", portability("BEN-001", List.of("PAR-0102")));

        JsonNode second = status(post(OPERATIONS, "key-second", portability("BEN-001", List.of("PAR-0102", "PAR-0103")))
                .json().get("protocolo").asString()).json();

        assertThat(second.get("status").asString()).isEqualTo("REJEITADA");
        assertThat(second.get("motivoRejeicao").asString()).contains("PAR-0102 ja participa de outra operacao ativa");
        assertThat(installment("BEN-001", "PAR-0103").get("status").asString()).isEqualTo("ABERTA");
    }

    @Test
    void ineligibleRequestsAreRejectedWithReasonAndChangeNothing() {
        authorize("BEN-001", "CONV-001");
        authorize("BEN-002", "CONV-003");

        assertThat(rejectionReason("key-past", portability("BEN-001", List.of("PAR-0101"))))
                .contains("PAR-0101 nao esta aberta com desconto futuro");
        assertThat(rejectionReason("key-unauthorized", portability("BEN-001", List.of("PAR-0201"))))
                .contains("PAR-0201 pertence a convenio sem autorizacao");
        assertThat(rejectionReason("key-other", portability("BEN-001", List.of("PAR-0301"))))
                .contains("PAR-0301 nao pertence ao beneficiario");
        assertThat(rejectionReason("key-missing", portability("BEN-001", List.of("PAR-9999"))))
                .contains("PAR-9999 inexistente");
        assertThat(rejectionReason("key-unknown", portability("BEN-999", List.of("PAR-0102"))))
                .isEqualTo("Beneficiario nao encontrado.");
        assertThat(jdbc.queryForObject("select count(*) from installments where reserved_by is not null",
                Integer.class)).isZero();
    }

    @Test
    void timeoutScenarioPersistsOperationBeforeTheLateResponseAndReplayRecoversIt() {
        authorize("BEN-003", "CONV-004");
        Map<String, Object> request = portability("BEN-003", List.of("PAR-0401"));
        byte[] body = JSON.writeValueAsBytes(request);

        assertThatThrownBy(() -> send("POST", OPERATIONS, "key-timeout", body, null, Duration.ofMillis(500)))
                .isInstanceOf(UncheckedIOException.class)
                .hasCauseInstanceOf(HttpTimeoutException.class);

        long start = System.nanoTime();
        CentralResponse replay = post(OPERATIONS, "key-timeout", request);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(properties.simulation().timeoutResponseDelay());
        assertThat(replay.status()).isEqualTo(202);
        assertThat(countOperations()).isEqualTo(1);

        operationService.decideDueOperations();
        assertThat(status(replay.json().get("protocolo").asString()).json().get("status").asString())
                .isEqualTo("CONFIRMADA");
    }

    @Test
    void rejectsInvalidRequestsWithoutCreatingOperations() {
        authorize("BEN-001", "CONV-001");

        assertThat(post(OPERATIONS, null, portability("BEN-001", List.of("PAR-0102"))).status()).isEqualTo(400);
        assertThat(post(OPERATIONS, "key-empty", portability("BEN-001", List.of())).status()).isEqualTo(400);
        assertThat(post(OPERATIONS, "key-dup", portability("BEN-001", List.of("PAR-0102", "PAR-0102"))).status())
                .isEqualTo(400);
        assertThat(post(OPERATIONS, "key-account", Map.of("beneficiarioId", "BEN-001", "parcelas", List.of("PAR-0102"),
                "credorCessionario", "Banco Gama (ficticio)")).status()).isEqualTo(400);
        assertThat(send("POST", OPERATIONS, "key-json", "[".getBytes(UTF_8), null, null).status()).isEqualTo(400);
        assertThat(countOperations()).isZero();
    }

    @Test
    void unknownOrMalformedProtocolIsNotFoundOrBadRequest() {
        assertThat(status("00000000-0000-0000-0000-000000000000").status()).isEqualTo(404);
        assertThat(status("not-a-uuid").status()).isEqualTo(400);
    }

    /** F09/M3: the same installment-count limit as the portability API. */
    @Test
    void rejectsMoreThanFiftyInstallments() {
        authorize("BEN-001", "CONV-001");
        List<String> installments = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            installments.add("PAR-X" + i);
        }

        assertThat(post(OPERATIONS, "key-many", portability("BEN-001", installments)).status()).isEqualTo(400);
        assertThat(countOperations()).isZero();
    }

    /** F09/M3: 50 maximal invalid IDs used to produce a reason longer than the varchar(1000) column (HTTP 500). */
    @Test
    void rejectionReasonForManyInvalidInstallmentsFitsItsColumn() {
        authorize("BEN-001", "CONV-001");
        List<String> installments = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            installments.add("PAR-MISSING-%08d".formatted(i));
        }

        String reason = rejectionReason("key-50", portability("BEN-001", installments));

        assertThat(reason).hasSizeLessThanOrEqualTo(1000).startsWith("Parcela PAR-MISSING-00000000 inexistente.")
                .endsWith("...");
    }

    /** F09/M4: ["A,B"] and ["A","B"] used to share one canonical form, so a different request replayed silently. */
    @Test
    void sameKeyWithInstallmentsThatOnlyLookAlikeWhenJoinedIsAConflict() {
        authorize("BEN-001", "CONV-001");
        assertThat(post(OPERATIONS, "key-join", portability("BEN-001", List.of("PAR-0102,PAR-0103"))).status())
                .isEqualTo(202);

        assertThat(post(OPERATIONS, "key-join", portability("BEN-001", List.of("PAR-0102", "PAR-0103"))).status())
                .isEqualTo(409);
        assertThat(countOperations()).isEqualTo(1);
    }

    private CentralResponse status(String protocol) {
        return get(OPERATIONS + "/" + protocol);
    }

    private String rejectionReason(String key, Map<String, Object> request) {
        CentralResponse accepted = post(OPERATIONS, key, request);
        assertThat(accepted.status()).isEqualTo(202);
        JsonNode status = status(accepted.json().get("protocolo").asString()).json();
        assertThat(status.get("status").asString()).isEqualTo("REJEITADA");
        return status.get("motivoRejeicao").asString();
    }

    private JsonNode installment(String beneficiaryId, String installmentId) {
        for (JsonNode item : get("/beneficiarios/" + beneficiaryId + "/agenda").json()) {
            if (item.get("parcelaId").asString().equals(installmentId)) {
                return item;
            }
        }
        throw new AssertionError("Installment not in schedule: " + installmentId);
    }

    private int countOperations() {
        return jdbc.queryForObject("select count(*) from portability_operations", Integer.class);
    }

    private interface Attempt {
        CentralResponse run(int attempt);
    }

    private static List<CentralResponse> concurrently(int attempts, Attempt attempt) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(attempts)) {
            List<Future<CentralResponse>> futures = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                int number = i;
                futures.add(executor.submit((Callable<CentralResponse>) () -> {
                    start.await();
                    return attempt.run(number);
                }));
            }
            start.countDown();
            List<CentralResponse> responses = new ArrayList<>();
            for (Future<CentralResponse> future : futures) {
                responses.add(future.get());
            }
            return responses;
        }
    }
}
