package dev.challenge.portability.adapter.central;

import static dev.challenge.portability.application.CentralIntegrationException.Failure.INVALID_SIGNATURE;
import static dev.challenge.portability.application.CentralIntegrationException.Failure.TIMEOUT;
import static dev.challenge.portability.application.CentralIntegrationException.Failure.UNAVAILABLE;
import static dev.challenge.portability.application.CentralIntegrationException.Failure.UNEXPECTED_RESPONSE;

import dev.challenge.portability.application.AgreementNotFoundException;
import dev.challenge.portability.application.BeneficiaryNotAuthorizedException;
import dev.challenge.portability.application.CentralGateway;
import dev.challenge.portability.application.CentralIntegrationException;
import dev.challenge.portability.application.CentralOperationStatus;
import dev.challenge.portability.application.CentralSubmission;
import dev.challenge.portability.domain.ReceivingAccount;
import dev.challenge.portability.domain.ScheduledInstallment;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Central HTTP adapter. Signs every request, verifies every response signature before reading its status or body,
 * and maps technical problems to {@link CentralIntegrationException}. Messages never include secrets or bodies.
 */
@Component
class HttpCentralGateway implements CentralGateway {

    /**
     * The Central issues protocols as canonical lowercase UUIDs, and its status endpoint accepts only UUIDs. Anything
     * else could never be polled, so it is rejected before the operation leaves REQUESTED (and is resubmitted with the
     * same key). It also becomes part of a signed path, so it must need no URL encoding.
     */
    private static final Pattern PROTOCOL =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final HttpClient http;
    private final String baseUrl;
    private final Duration readTimeout;
    private final HmacSigner signer;
    private final JsonMapper json;

    HttpCentralGateway(CentralProperties properties, JsonMapper json) {
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout())
                .build();
        this.baseUrl = properties.baseUrl().replaceAll("/+$", "");
        this.readTimeout = properties.readTimeout();
        this.signer = new HmacSigner(properties.hmacSecret());
        this.json = json;
    }

    @Override
    public String authorize(String beneficiaryId, String agreementId) {
        Reply reply = send("POST", "/autorizacoes", null,
                json.writeValueAsBytes(new AuthorizationPayload(beneficiaryId, agreementId)));
        return switch (reply.status()) {
            case 200, 201 -> {
                String id = read(reply.body(), AuthorizationReply.class).autorizacaoId();
                if (id == null || id.isBlank() || id.length() > 100) {
                    throw new CentralIntegrationException(UNEXPECTED_RESPONSE, "Central authorization ID is invalid");
                }
                yield id;
            }
            case 404 -> throw new AgreementNotFoundException(beneficiaryId, agreementId);
            default -> throw unexpectedStatus(reply.status());
        };
    }

    /** Callers must pass an ID that needs no URL encoding, so the signed path equals the path the Central sees. */
    @Override
    public List<ScheduledInstallment> schedule(String beneficiaryId) {
        Reply reply = send("GET", "/beneficiarios/" + beneficiaryId + "/agenda", null, new byte[0]);
        return switch (reply.status()) {
            case 200 -> Arrays.stream(read(reply.body(), ScheduleItem[].class))
                    .map(item -> Objects.requireNonNullElse(item, ScheduleItem.EMPTY).toDomain())
                    .toList();
            case 403 -> throw new BeneficiaryNotAuthorizedException(beneficiaryId);
            default -> throw unexpectedStatus(reply.status());
        };
    }

    /** 202 with the protocol. The Central answers 202 even for ineligible requests and rejects them later. */
    @Override
    public String submitOperation(String idempotencyKey, CentralSubmission submission) {
        ReceivingAccount account = submission.destinationAccount();
        OperationPayload payload = new OperationPayload(submission.beneficiaryId(), submission.installmentIds(),
                submission.assigneeCreditor(), new AccountItem(account.bank(), account.branch(), account.account()));
        Reply reply = send("POST", "/operacoes-portabilidade", idempotencyKey, json.writeValueAsBytes(payload));
        if (reply.status() == 409) {
            throw new CentralIntegrationException(UNEXPECTED_RESPONSE,
                    "Central reported an idempotency conflict for a stable operation key");
        }
        if (reply.status() != 202) {
            throw unexpectedStatus(reply.status());
        }
        String protocol = read(reply.body(), ProtocolReply.class).protocolo();
        if (protocol == null || !PROTOCOL.matcher(protocol).matches()) {
            throw new CentralIntegrationException(UNEXPECTED_RESPONSE, "Central protocol is invalid");
        }
        return protocol;
    }

    /**
     * 200 with PENDENTE, CONFIRMADA or REJEITADA; 204 is also accepted as pending (contract alternative). The
     * response must name the requested protocol, so a validly signed response for another operation is not applied.
     */
    @Override
    public CentralOperationStatus operationStatus(String protocol) {
        if (!PROTOCOL.matcher(protocol).matches()) {
            throw new IllegalArgumentException("Invalid protocol");
        }
        Reply reply = send("GET", "/operacoes-portabilidade/" + protocol, null, new byte[0]);
        if (reply.status() == 204) {
            return new CentralOperationStatus(CentralOperationStatus.State.PENDING, null, reply.retryAfter());
        }
        if (reply.status() != 200) {
            throw unexpectedStatus(reply.status());
        }
        StatusReply status = read(reply.body(), StatusReply.class);
        if (!protocol.equals(status.protocolo())) {
            throw new CentralIntegrationException(UNEXPECTED_RESPONSE, "Central status names another protocol");
        }
        CentralOperationStatus.State state = switch (String.valueOf(status.status())) {
            case "PENDENTE" -> CentralOperationStatus.State.PENDING;
            case "CONFIRMADA" -> CentralOperationStatus.State.CONFIRMED;
            case "REJEITADA" -> CentralOperationStatus.State.REJECTED;
            default -> throw new CentralIntegrationException(UNEXPECTED_RESPONSE, "Central status is unknown");
        };
        return new CentralOperationStatus(state, status.motivoRejeicao(),
                state == CentralOperationStatus.State.PENDING ? reply.retryAfter() : null);
    }

    private Reply send(String method, String path, String idempotencyKey, byte[] body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(readTimeout)
                .method(method, body.length == 0
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(body))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header(HmacSigner.HEADER, signer.sign(HmacSigner.requestMessage(method, path, idempotencyKey, body)));
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        HttpResponse<byte[]> response;
        try {
            response = http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (HttpConnectTimeoutException e) {
            throw new CentralIntegrationException(UNAVAILABLE, "Central connection timed out", e);
        } catch (HttpTimeoutException e) {
            throw new CentralIntegrationException(TIMEOUT, "Central did not respond within " + readTimeout, e);
        } catch (IOException e) {
            throw new CentralIntegrationException(UNAVAILABLE, "Central is unreachable", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CentralIntegrationException(UNAVAILABLE, "Central call was interrupted", e);
        }
        byte[] responseBody = response.body();
        String signature = response.headers().firstValue(HmacSigner.HEADER).orElse(null);
        if (!signer.verify(HmacSigner.responseMessage(response.statusCode(), responseBody), signature)) {
            throw new CentralIntegrationException(INVALID_SIGNATURE,
                    "Central response signature is missing or invalid (status " + response.statusCode() + ")");
        }
        return new Reply(response.statusCode(), responseBody,
                response.headers().firstValue("Retry-After").orElse(null));
    }

    private static CentralIntegrationException unexpectedStatus(int status) {
        return status == 502 || status == 503 || status == 504
                ? new CentralIntegrationException(UNAVAILABLE, "Central answered " + status)
                : new CentralIntegrationException(UNEXPECTED_RESPONSE, "Central answered unexpected status " + status);
    }

    /** @param retryAfterHeader raw Retry-After; it is not covered by the signature, so callers bound its use */
    private record Reply(int status, byte[] body, String retryAfterHeader) {

        /** Retry-After in delay-seconds form; other forms are ignored. */
        Duration retryAfter() {
            if (retryAfterHeader == null || !retryAfterHeader.strip().matches("\\d{1,9}")) {
                return null;
            }
            return Duration.ofSeconds(Long.parseLong(retryAfterHeader.strip()));
        }
    }

    private <T> T read(byte[] body, Class<T> type) {
        try {
            T value = json.readValue(body, type);
            if (value == null) {
                throw new CentralIntegrationException(UNEXPECTED_RESPONSE, "Central response body is empty");
            }
            return value;
        } catch (JacksonException e) {
            throw new CentralIntegrationException(UNEXPECTED_RESPONSE, "Central response is not valid JSON", e);
        }
    }

    private record AuthorizationPayload(String beneficiarioId, String convenioId) {
    }

    private record AuthorizationReply(String autorizacaoId) {
    }

    private record OperationPayload(String beneficiarioId, List<String> parcelas, String credorCessionario,
            AccountItem contaRecebimento) {
    }

    private record ProtocolReply(String protocolo) {
    }

    private record StatusReply(String protocolo, String status, String motivoRejeicao) {
    }

    private record AccountItem(String banco, String agencia, String conta) {
    }

    private record ScheduleItem(String parcelaId, String convenioId, BigDecimal valor, LocalDate dataDesconto,
            String status, String credor, AccountItem contaRecebimento) {

        static final ScheduleItem EMPTY = new ScheduleItem(null, null, null, null, null, null, null);

        ScheduledInstallment toDomain() {
            boolean complete = contaRecebimento != null
                    && Stream.of(parcelaId, convenioId, valor, dataDesconto, status, credor,
                            contaRecebimento.banco(), contaRecebimento.agencia(), contaRecebimento.conta())
                            .allMatch(Objects::nonNull);
            if (!complete) {
                throw new CentralIntegrationException(UNEXPECTED_RESPONSE, "Central schedule item is incomplete");
            }
            return new ScheduledInstallment(parcelaId, convenioId, valor, dataDesconto, status, credor,
                    new ReceivingAccount(contaRecebimento.banco(), contaRecebimento.agencia(), contaRecebimento.conta()));
        }
    }
}
