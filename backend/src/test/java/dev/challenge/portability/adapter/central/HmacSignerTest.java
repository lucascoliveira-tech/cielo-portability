package dev.challenge.portability.adapter.central;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class HmacSignerTest {

    private static final String SECRET = "unit-test-secret-with-at-least-32-bytes";
    private final HmacSigner signer = new HmacSigner(SECRET);

    @Test
    void producesTheDocumentedCanonicalRequestForm() {
        byte[] message = HmacSigner.requestMessage("POST", "/autorizacoes", "key-1", "{}".getBytes(UTF_8));

        assertThat(new String(message, UTF_8)).isEqualTo("POST\n/autorizacoes\nkey-1\n{}");
        assertThat(new String(HmacSigner.requestMessage("GET", "/x", null, new byte[0]), UTF_8))
                .isEqualTo("GET\n/x\n\n");
        assertThat(new String(HmacSigner.responseMessage(202, "{}".getBytes(UTF_8)), UTF_8)).isEqualTo("202\n{}");
    }

    @Test
    void matchesAnIndependentHmacSha256ReferenceValue() {
        // Reference computed with: printf 'GET\n/x\n\n' | openssl dgst -sha256 -hmac "$SECRET"
        String expected = "ce1930fa83af87ab7d7dba806081fc2b4b4f38be332794cfc45fcbac795e9df8";

        assertThat(signer.sign(HmacSigner.requestMessage("GET", "/x", null, new byte[0]))).isEqualTo(expected);
    }

    @Test
    void verifiesOnlyTheExactMessageWithTheSameSecret() {
        byte[] message = HmacSigner.responseMessage(200, "{\"status\":\"PENDENTE\"}".getBytes(UTF_8));
        String signature = signer.sign(message);

        assertThat(signer.verify(message, signature)).isTrue();
        assertThat(signer.verify(message, signature.toUpperCase())).isTrue();
        assertThat(signer.verify(HmacSigner.responseMessage(200, "{\"status\":\"CONFIRMADA\"}".getBytes(UTF_8)),
                signature)).isFalse();
        assertThat(signer.verify(HmacSigner.responseMessage(201, "{\"status\":\"PENDENTE\"}".getBytes(UTF_8)),
                signature)).isFalse();
        assertThat(new HmacSigner("another-secret-with-at-least-32-bytes!!").verify(message, signature)).isFalse();
        assertThat(signer.verify(message, null)).isFalse();
        assertThat(signer.verify(message, "not-hex")).isFalse();
        assertThat(signer.verify(message, signature.substring(2))).isFalse();
    }

    @Test
    void rejectsMissingOrShortSecrets() {
        assertThatIllegalArgumentException().isThrownBy(() -> new HmacSigner(null));
        assertThatIllegalArgumentException().isThrownBy(() -> new HmacSigner("too-short"));
    }
}
