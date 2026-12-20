package dev.challenge.central;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import dev.challenge.central.signature.HmacSigner;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Real HTTP tests against the Central on a random port and a PostgreSQL container. Every request is signed and every
 * response signature is verified, so all tests also exercise the HMAC contract. The schema and seed data are rebuilt
 * before each test.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
public abstract class IntegrationTest {

    protected static final JsonMapper JSON = JsonMapper.builder().build();
    protected static final HttpClient HTTP = HttpClient.newHttpClient();

    @LocalServerPort
    int port;

    @Autowired
    Flyway flyway;

    @Autowired
    protected CentralProperties properties;

    @Autowired
    protected JdbcTemplate jdbc;

    protected HmacSigner signer;

    @BeforeEach
    void resetDatabase() {
        flyway.clean();
        flyway.migrate();
        signer = new HmacSigner(properties.hmacSecret());
    }

    protected CentralResponse get(String path) {
        return send("GET", path, null, new byte[0], null, null);
    }

    protected CentralResponse post(String path, String idempotencyKey, Object body) {
        return send("POST", path, idempotencyKey, JSON.writeValueAsBytes(body), null, null);
    }

    protected CentralResponse authorize(String beneficiaryId, String agreementId) {
        return post("/autorizacoes", null, Map.of("beneficiarioId", beneficiaryId, "convenioId", agreementId));
    }

    protected static Map<String, Object> portability(String beneficiaryId, List<String> installments) {
        return Map.of("beneficiarioId", beneficiaryId, "parcelas", installments,
                "credorCessionario", "Banco Gama (ficticio)",
                "contaRecebimento", Map.of("banco", "903", "agencia", "0003", "conta", "30003-9"));
    }

    /**
     * @param signature explicit X-Signature value; null signs the request correctly
     * @param timeout   client timeout; null waits indefinitely
     */
    protected CentralResponse send(String method, String path, String idempotencyKey, byte[] body, String signature,
            Duration timeout) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, HttpRequest.BodyPublishers.ofByteArray(body))
                .header("Content-Type", "application/json")
                .header(HmacSigner.HEADER, signature != null ? signature
                        : signer.sign(HmacSigner.requestMessage(method, path, idempotencyKey, body)));
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        if (timeout != null) {
            request.timeout(timeout);
        }
        try {
            HttpResponse<byte[]> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
            assertThat(signer.verify(HmacSigner.responseMessage(response.statusCode(), response.body()),
                    response.headers().firstValue(HmacSigner.HEADER).orElse(null)))
                    .as("response X-Signature for %s %s", method, path)
                    .isTrue();
            return new CentralResponse(response.statusCode(), new String(response.body(), UTF_8), response.headers());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    protected record CentralResponse(int status, String body, java.net.http.HttpHeaders headers) {

        public JsonNode json() {
            return JSON.readTree(body);
        }
    }
}
