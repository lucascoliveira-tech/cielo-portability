package dev.challenge.portability.adapter.central;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.challenge.portability.CentralStub;
import dev.challenge.portability.CentralStub.Reply;
import dev.challenge.portability.application.AgreementNotFoundException;
import dev.challenge.portability.application.BeneficiaryNotAuthorizedException;
import dev.challenge.portability.application.CentralIntegrationException;
import dev.challenge.portability.application.CentralIntegrationException.Failure;
import dev.challenge.portability.application.CentralOperationStatus;
import dev.challenge.portability.application.CentralOperationStatus.State;
import dev.challenge.portability.application.CentralSubmission;
import dev.challenge.portability.domain.ReceivingAccount;
import dev.challenge.portability.domain.ScheduledInstallment;
import java.math.BigDecimal;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class HttpCentralGatewayTest {

    private static final String SECRET = "adapter-test-secret-with-at-least-32-bytes";
    private static final String AGENDA = "/beneficiarios/BEN-001/agenda";
    private static final String ITEM = """
            {"parcelaId":"PAR-0102","convenioId":"CONV-001","valor":350.00,"dataDesconto":"2027-06-05",
             "status":"ABERTA","credor":"Banco Alfa (ficticio)",
             "contaRecebimento":{"banco":"901","agencia":"0001","conta":"10001-1"}}""";
    private static final CentralStub CENTRAL = new CentralStub(SECRET);

    private final HmacSigner signer = new HmacSigner(SECRET);
    private final HttpCentralGateway gateway = gatewayFor(CENTRAL.baseUrl());

    @BeforeEach
    void reset() {
        CENTRAL.reset();
    }

    @AfterAll
    static void stop() {
        CENTRAL.close();
    }

    @Test
    void sendsSignedAuthorizationRequestAndReadsTheExternalId() {
        CENTRAL.reply("POST", "/autorizacoes", Reply.json(201, "{\"autorizacaoId\":\"ext-1\"}"));

        assertThat(gateway.authorize("BEN-001", "CONV-001")).isEqualTo("ext-1");

        CentralStub.Received request = CENTRAL.received().getFirst();
        assertThat(request.bodyText()).isEqualTo("{\"beneficiarioId\":\"BEN-001\",\"convenioId\":\"CONV-001\"}");
        assertThat(signer.verify(HmacSigner.requestMessage("POST", "/autorizacoes", null, request.body()),
                request.signature())).isTrue();
    }

    @Test
    void acceptsRepeatedAuthorizationAnsweredWith200() {
        CENTRAL.reply("POST", "/autorizacoes", Reply.json(200, "{\"autorizacaoId\":\"ext-1\"}"));

        assertThat(gateway.authorize("BEN-001", "CONV-001")).isEqualTo("ext-1");
    }

    @Test
    void mapsAgreementNotFound() {
        CENTRAL.reply("POST", "/autorizacoes", Reply.json(404, "{\"status\":404}"));

        assertThatThrownBy(() -> gateway.authorize("BEN-001", "CONV-003"))
                .isInstanceOf(AgreementNotFoundException.class);
    }

    @Test
    void sendsSignedScheduleRequestWithEmptyBodyAndMapsItems() {
        CENTRAL.reply("GET", AGENDA, Reply.json(200, "[" + ITEM + "]"));

        assertThat(gateway.schedule("BEN-001")).containsExactly(new ScheduledInstallment("PAR-0102", "CONV-001",
                new BigDecimal("350.00"), LocalDate.of(2027, 6, 5), "ABERTA", "Banco Alfa (ficticio)",
                new ReceivingAccount("901", "0001", "10001-1")));
        CentralStub.Received request = CENTRAL.received().getFirst();
        assertThat(request.body()).isEmpty();
        assertThat(signer.verify(HmacSigner.requestMessage("GET", AGENDA, null, new byte[0]), request.signature()))
                .isTrue();
    }

    @Test
    void mapsScheduleWithoutCentralAuthorization() {
        CENTRAL.reply("GET", AGENDA, Reply.json(403, "{\"status\":403}"));

        assertThatThrownBy(() -> gateway.schedule("BEN-001")).isInstanceOf(BeneficiaryNotAuthorizedException.class);
    }

    @Test
    void rejectsResponsesWithInvalidOrMissingSignatureBeforeReadingThem() {
        CENTRAL.reply("GET", AGENDA, Reply.json(200, "[" + ITEM + "]").signedAs("00".repeat(32)));
        assertFailure(() -> gateway.schedule("BEN-001"), Failure.INVALID_SIGNATURE);

        CENTRAL.reply("GET", AGENDA, Reply.json(200, "[" + ITEM + "]").signedAs(""));
        assertFailure(() -> gateway.schedule("BEN-001"), Failure.INVALID_SIGNATURE);

        String foreign = new HmacSigner("another-secret-with-at-least-32-bytes!!")
                .sign(HmacSigner.responseMessage(201, "{\"autorizacaoId\":\"ext-1\"}".getBytes()));
        CENTRAL.reply("POST", "/autorizacoes", Reply.json(201, "{\"autorizacaoId\":\"ext-1\"}").signedAs(foreign));
        assertFailure(() -> gateway.authorize("BEN-001", "CONV-001"), Failure.INVALID_SIGNATURE);

        // A signed business error with a bad signature is also discarded, not trusted as a business outcome.
        CENTRAL.reply("POST", "/autorizacoes", Reply.json(404, "{}").signedAs("ab".repeat(32)));
        assertFailure(() -> gateway.authorize("BEN-001", "CONV-001"), Failure.INVALID_SIGNATURE);
    }

    @Test
    void timesOutWhenTheCentralIsSlowerThanTheReadTimeout() {
        CENTRAL.reply("GET", AGENDA, Reply.json(200, "[]").delayedBy(Duration.ofSeconds(2)));

        assertFailure(() -> gateway.schedule("BEN-001"), Failure.TIMEOUT);
    }

    @Test
    void reportsUnavailableWhenNothingListens() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }

        assertFailure(() -> gatewayFor("http://localhost:" + closedPort).schedule("BEN-001"), Failure.UNAVAILABLE);
    }

    @Test
    void reportsUnavailableForGatewayErrors() {
        CENTRAL.reply("GET", AGENDA, Reply.json(503, "{\"status\":503}"));

        assertFailure(() -> gateway.schedule("BEN-001"), Failure.UNAVAILABLE);
    }

    @Test
    void reportsUnexpectedResponses() {
        CENTRAL.reply("GET", AGENDA, Reply.json(500, "{\"status\":500}"));
        assertFailure(() -> gateway.schedule("BEN-001"), Failure.UNEXPECTED_RESPONSE);

        CENTRAL.reply("GET", AGENDA, Reply.json(200, "{not json"));
        assertFailure(() -> gateway.schedule("BEN-001"), Failure.UNEXPECTED_RESPONSE);

        CENTRAL.reply("GET", AGENDA, Reply.json(200, "[{\"parcelaId\":\"PAR-0102\"}]"));
        assertFailure(() -> gateway.schedule("BEN-001"), Failure.UNEXPECTED_RESPONSE);

        CENTRAL.reply("GET", AGENDA, Reply.json(200, "[null]"));
        assertFailure(() -> gateway.schedule("BEN-001"), Failure.UNEXPECTED_RESPONSE);

        CENTRAL.reply("GET", AGENDA, Reply.json(200, ""));
        assertFailure(() -> gateway.schedule("BEN-001"), Failure.UNEXPECTED_RESPONSE);

        CENTRAL.reply("POST", "/autorizacoes", Reply.json(201, "{\"autorizacaoId\":\"\"}"));
        assertFailure(() -> gateway.authorize("BEN-001", "CONV-001"), Failure.UNEXPECTED_RESPONSE);

        CENTRAL.reply("POST", "/autorizacoes", Reply.json(401, "{\"status\":401}"));
        assertFailure(() -> gateway.authorize("BEN-001", "CONV-001"), Failure.UNEXPECTED_RESPONSE);
    }

    @Test
    void submitsOperationWithSignedIdempotencyKeyAndReadsTheProtocol() {
        CENTRAL.reply("POST", "/operacoes-portabilidade", Reply.json(202, "{\"protocolo\":\"11111111-1111-4111-8111-111111111111\"}"));

        assertThat(gateway.submitOperation("op-key-1", SUBMISSION)).isEqualTo("11111111-1111-4111-8111-111111111111");

        CentralStub.Received request = CENTRAL.received().getFirst();
        assertThat(request.idempotencyKey()).isEqualTo("op-key-1");
        assertThat(request.bodyText()).isEqualTo("{\"beneficiarioId\":\"BEN-001\",\"parcelas\":[\"PAR-0102\"],"
                + "\"credorCessionario\":\"Banco Gama\",\"contaRecebimento\":{\"banco\":\"903\",\"agencia\":\"0003\","
                + "\"conta\":\"30003-9\"}}");
        assertThat(signer.verify(HmacSigner.requestMessage("POST", "/operacoes-portabilidade", "op-key-1",
                request.body()), request.signature())).isTrue();
        assertThat(signer.verify(HmacSigner.requestMessage("POST", "/operacoes-portabilidade", null,
                request.body()), request.signature())).isFalse();
    }

    @Test
    void submissionWithoutProtocolOrWithCentralConflictIsUnexpected() {
        CENTRAL.reply("POST", "/operacoes-portabilidade", Reply.json(202, "{}"));
        assertFailure(() -> gateway.submitOperation("op-key-1", SUBMISSION), Failure.UNEXPECTED_RESPONSE);

        CENTRAL.reply("POST", "/operacoes-portabilidade", Reply.json(409, "{\"status\":409}"));
        assertFailure(() -> gateway.submitOperation("op-key-1", SUBMISSION), Failure.UNEXPECTED_RESPONSE);

        CENTRAL.reply("POST", "/operacoes-portabilidade", Reply.json(200, "{\"protocolo\":\"11111111-1111-4111-8111-111111111111\"}"));
        assertFailure(() -> gateway.submitOperation("op-key-1", SUBMISSION), Failure.UNEXPECTED_RESPONSE);
    }

    /** F09/H2: the Central's status endpoint only accepts its canonical UUID protocols. */
    @Test
    void submissionWithAProtocolThatIsNotACanonicalUuidIsUnexpected() {
        for (String protocol : List.of("proto-1", "11111111111141118111111111111111", "1-1-1-1-1",
                "AAAAAAAA-1111-4111-8111-111111111111", "11111111-1111-4111-8111-1111111111111")) {
            CENTRAL.reply("POST", "/operacoes-portabilidade", Reply.json(202, "{\"protocolo\":\"" + protocol + "\"}"));
            assertFailure(() -> gateway.submitOperation("op-key-1", SUBMISSION), Failure.UNEXPECTED_RESPONSE);
        }
    }

    @Test
    void readsOperationStatusWithRetryAfterOnlyWhilePending() {
        String path = "/operacoes-portabilidade/11111111-1111-4111-8111-111111111111";
        CENTRAL.reply("GET", path, Reply.json(200, status("11111111-1111-4111-8111-111111111111", "PENDENTE", null)).withHeader("Retry-After", "7"));
        assertThat(gateway.operationStatus("11111111-1111-4111-8111-111111111111"))
                .isEqualTo(new CentralOperationStatus(State.PENDING, null, Duration.ofSeconds(7)));

        CENTRAL.reply("GET", path, Reply.json(200, status("11111111-1111-4111-8111-111111111111", "PENDENTE", null)).withHeader("Retry-After",
                "Wed, 21 Oct 2026 07:28:00 GMT"));
        assertThat(gateway.operationStatus("11111111-1111-4111-8111-111111111111").retryAfter()).isNull();

        CENTRAL.reply("GET", path, Reply.json(204, "").withHeader("Retry-After", "3"));
        assertThat(gateway.operationStatus("11111111-1111-4111-8111-111111111111"))
                .isEqualTo(new CentralOperationStatus(State.PENDING, null, Duration.ofSeconds(3)));

        CENTRAL.reply("GET", path, Reply.json(200, status("11111111-1111-4111-8111-111111111111", "CONFIRMADA", null)));
        assertThat(gateway.operationStatus("11111111-1111-4111-8111-111111111111")).isEqualTo(new CentralOperationStatus(State.CONFIRMED, null, null));

        CENTRAL.reply("GET", path, Reply.json(200, status("11111111-1111-4111-8111-111111111111", "REJEITADA", "Sem margem")));
        assertThat(gateway.operationStatus("11111111-1111-4111-8111-111111111111"))
                .isEqualTo(new CentralOperationStatus(State.REJECTED, "Sem margem", null));
        assertThat(signer.verify(HmacSigner.requestMessage("GET", path, null, new byte[0]),
                CENTRAL.received().getLast().signature())).isTrue();
    }

    @Test
    void statusResponsesThatCannotBeTrustedAreTechnicalFailures() {
        String path = "/operacoes-portabilidade/11111111-1111-4111-8111-111111111111";
        CENTRAL.reply("GET", path, Reply.json(200, status("11111111-1111-4111-8111-111111111111", "REJEITADA", "x")).signedAs("00".repeat(32)));
        assertFailure(() -> gateway.operationStatus("11111111-1111-4111-8111-111111111111"), Failure.INVALID_SIGNATURE);

        CENTRAL.reply("GET", path, Reply.json(200, status("22222222-2222-4222-8222-222222222222", "CONFIRMADA", null)));
        assertFailure(() -> gateway.operationStatus("11111111-1111-4111-8111-111111111111"), Failure.UNEXPECTED_RESPONSE);

        CENTRAL.reply("GET", path, Reply.json(200, status("11111111-1111-4111-8111-111111111111", "CANCELADA", null)));
        assertFailure(() -> gateway.operationStatus("11111111-1111-4111-8111-111111111111"), Failure.UNEXPECTED_RESPONSE);

        CENTRAL.reply("GET", path, Reply.json(404, "{\"status\":404}"));
        assertFailure(() -> gateway.operationStatus("11111111-1111-4111-8111-111111111111"), Failure.UNEXPECTED_RESPONSE);

        CENTRAL.reply("POST", "/operacoes-portabilidade", Reply.json(202, "{\"protocolo\":\"../x\"}"));
        assertFailure(() -> gateway.submitOperation("op-key-1", SUBMISSION), Failure.UNEXPECTED_RESPONSE);
    }

    private static String status(String protocol, String status, String reason) {
        return "{\"protocolo\":\"" + protocol + "\",\"status\":\"" + status + "\",\"motivoRejeicao\":"
                + (reason == null ? "null" : "\"" + reason + "\"") + "}";
    }

    private static final CentralSubmission SUBMISSION = new CentralSubmission("BEN-001", List.of("PAR-0102"),
            "Banco Gama", new ReceivingAccount("903", "0003", "30003-9"));

    private static void assertFailure(Runnable call, Failure failure) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(CentralIntegrationException.class,
                        exception -> assertThat(exception.getFailure()).isEqualTo(failure));
    }

    private static HttpCentralGateway gatewayFor(String baseUrl) {
        return new HttpCentralGateway(new CentralProperties(baseUrl, SECRET, Duration.ofSeconds(1),
                Duration.ofMillis(500)), JsonMapper.builder().build());
    }
}
