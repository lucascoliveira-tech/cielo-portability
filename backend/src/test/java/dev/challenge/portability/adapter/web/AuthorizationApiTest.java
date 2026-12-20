package dev.challenge.portability.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.challenge.portability.CentralStub.Reply;
import dev.challenge.portability.IntegrationTest;
import dev.challenge.portability.application.AuthorizationService;
import dev.challenge.portability.domain.Authorization;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

class AuthorizationApiTest extends IntegrationTest {

    private static final String BODY = "{\"beneficiaryId\":\"BEN-001\",\"agreementId\":\"CONV-001\"}";

    @Autowired
    AuthorizationService service;

    @Test
    void registersAuthorizationAtTheCentralAndPersistsTheExternalId() {
        CENTRAL.reply("POST", "/autorizacoes", Reply.json(201, "{\"autorizacaoId\":\"ext-123\"}"));

        MvcTestResult result = authorize(BODY);

        assertThat(result).hasStatus(HttpStatus.CREATED).bodyJson()
                .hasPathSatisfying("$.id", id -> assertThat(id).isNotNull())
                .hasPathSatisfying("$.createdAt", createdAt -> assertThat(createdAt).isNotNull())
                .extractingPath("$.externalAuthorizationId").isEqualTo("ext-123");
        Authorization stored = authorizations.findAll().getFirst();
        assertThat(stored.getBeneficiaryId()).isEqualTo("BEN-001");
        assertThat(stored.getAgreementId()).isEqualTo("CONV-001");
        assertThat(stored.getExternalAuthorizationId()).isEqualTo("ext-123");
    }

    @Test
    void repeatedRequestReturnsTheStoredAuthorizationWithoutCallingTheCentral() {
        CENTRAL.reply("POST", "/autorizacoes", Reply.json(201, "{\"autorizacaoId\":\"ext-123\"}"));
        authorize(BODY);

        MvcTestResult repeated = authorize(BODY);

        assertThat(repeated).hasStatusOk().bodyJson().extractingPath("$.externalAuthorizationId").isEqualTo("ext-123");
        assertThat(CENTRAL.received()).hasSize(1);
        assertThat(authorizations.count()).isEqualTo(1);
    }

    @Test
    void concurrentRequestsForTheSamePairStoreOneAuthorization() throws Exception {
        CENTRAL.reply("POST", "/autorizacoes",
                Reply.json(200, "{\"autorizacaoId\":\"ext-123\"}").delayedBy(Duration.ofMillis(100)));
        CountDownLatch start = new CountDownLatch(1);
        List<Future<AuthorizationService.AuthorizationResult>> results = new ArrayList<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < 8; i++) {
                results.add(executor.submit((Callable<AuthorizationService.AuthorizationResult>) () -> {
                    start.await();
                    return service.authorize("BEN-001", "CONV-001");
                }));
            }
            start.countDown();
            List<AuthorizationService.AuthorizationResult> done = new ArrayList<>();
            for (Future<AuthorizationService.AuthorizationResult> result : results) {
                done.add(result.get());
            }
            assertThat(done).extracting(result -> result.authorization().getId()).containsOnly(
                    done.getFirst().authorization().getId());
            assertThat(done).filteredOn(AuthorizationService.AuthorizationResult::created).hasSize(1);
        }
        assertThat(authorizations.count()).isEqualTo(1);
    }

    @Test
    void agreementNotFoundAtTheCentralIsABusinessError() {
        CENTRAL.reply("POST", "/autorizacoes", Reply.json(404, "{\"status\":404}"));

        assertThat(authorize("{\"beneficiaryId\":\"BEN-001\",\"agreementId\":\"CONV-003\"}"))
                .hasStatus(HttpStatus.NOT_FOUND)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson().extractingPath("$.code").isEqualTo("AGREEMENT_NOT_FOUND");
        assertThat(authorizations.count()).isZero();
    }

    @Test
    void rejectsInvalidIdentifiersWithoutCallingTheCentral() {
        assertThat(authorize("{\"beneficiaryId\":\"BEN-001\"}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(authorize("{\"beneficiaryId\":\"BEN/001\",\"agreementId\":\"CONV-001\"}"))
                .hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(authorize("{not json")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(CENTRAL.received()).isEmpty();
    }

    @Test
    void technicalFailuresAreReportedDistinctlyAndPersistNothing() {
        assertCentralFailure(Reply.json(201, "{\"autorizacaoId\":\"ext-1\"}").delayedBy(Duration.ofSeconds(2)),
                HttpStatus.GATEWAY_TIMEOUT, "CENTRAL_TIMEOUT");
        assertCentralFailure(Reply.json(503, "{}"), HttpStatus.SERVICE_UNAVAILABLE, "CENTRAL_UNAVAILABLE");
        assertCentralFailure(Reply.json(201, "{\"autorizacaoId\":\"ext-1\"}").signedAs("00".repeat(32)),
                HttpStatus.BAD_GATEWAY, "CENTRAL_INVALID_SIGNATURE");
        assertCentralFailure(Reply.json(201, "<html>"), HttpStatus.BAD_GATEWAY, "CENTRAL_UNEXPECTED_RESPONSE");
        assertThat(authorizations.count()).isZero();
    }

    private void assertCentralFailure(Reply reply, HttpStatus status, String code) {
        CENTRAL.reply("POST", "/autorizacoes", reply);
        assertThat(authorize(BODY)).hasStatus(status)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson().extractingPath("$.code").isEqualTo(code);
    }

    private MvcTestResult authorize(String body) {
        return mockMvc.post().uri("/api/v1/authorizations")
                .contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }
}
