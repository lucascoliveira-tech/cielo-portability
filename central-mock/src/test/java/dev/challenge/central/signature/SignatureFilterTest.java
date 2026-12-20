package dev.challenge.central.signature;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import dev.challenge.central.IntegrationTest;
import org.junit.jupiter.api.Test;

class SignatureFilterTest extends IntegrationTest {

    private static final byte[] BODY = "{\"beneficiarioId\":\"BEN-001\",\"convenioId\":\"CONV-001\"}".getBytes(UTF_8);

    @Test
    void acceptsCorrectlySignedRequest() {
        assertThat(send("POST", "/autorizacoes", null, BODY, null, null).status()).isEqualTo(201);
    }

    @Test
    void rejectsMissingSignatureWithSignedProblemResponse() {
        CentralResponse response = send("POST", "/autorizacoes", null, BODY, "", null);

        assertThat(response.status()).isEqualTo(401);
        assertThat(response.json().get("detail").asString()).isEqualTo("Missing or invalid X-Signature.");
        assertThat(countAuthorizations()).isZero();
    }

    @Test
    void rejectsTamperedBody() {
        String signature = signer.sign(HmacSigner.requestMessage("POST", "/autorizacoes", null, BODY));
        byte[] tampered = new String(BODY, UTF_8).replace("CONV-001", "CONV-002").getBytes(UTF_8);

        assertThat(send("POST", "/autorizacoes", null, tampered, signature, null).status()).isEqualTo(401);
        assertThat(countAuthorizations()).isZero();
    }

    @Test
    void rejectsSignatureReusedForAnotherPathOrIdempotencyKey() {
        String agendaSignature = signer.sign(
                HmacSigner.requestMessage("GET", "/beneficiarios/BEN-001/agenda", null, new byte[0]));
        String keySignature = signer.sign(HmacSigner.requestMessage("POST", "/autorizacoes", "key-a", BODY));

        assertThat(send("GET", "/beneficiarios/BEN-002/agenda", null, new byte[0], agendaSignature, null).status())
                .isEqualTo(401);
        assertThat(send("POST", "/autorizacoes", "key-b", BODY, keySignature, null).status()).isEqualTo(401);
    }

    @Test
    void rejectsSignatureMadeWithAnotherSecret() {
        String foreign = new HmacSigner("a-different-secret-with-at-least-32-bytes")
                .sign(HmacSigner.requestMessage("POST", "/autorizacoes", null, BODY));

        assertThat(send("POST", "/autorizacoes", null, BODY, foreign, null).status()).isEqualTo(401);
    }

    @Test
    void signsErrorResponses() {
        // send() asserts the response signature for every status, including these errors.
        assertThat(get("/rota-inexistente").status()).isEqualTo(404);
        assertThat(send("POST", "/autorizacoes", null, "{not json".getBytes(UTF_8), null, null).status())
                .isEqualTo(400);
    }

    private int countAuthorizations() {
        return jdbc.queryForObject("select count(*) from authorizations", Integer.class);
    }
}
