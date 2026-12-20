package dev.challenge.portability.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AuditDetailsTest {

    @Test
    void masksSignatureLikeHexAndControlCharacters() {
        String signature = "ab12".repeat(16);

        assertThat(AuditDetails.sanitize("bad X-Signature " + signature + "\nnext\tline"))
                .isEqualTo("bad X-Signature [redacted] next line");
    }

    @Test
    void keepsProtocolsAndOrdinaryText() {
        assertThat(AuditDetails.sanitize("Central protocol: 3c767f3c-f846-463d-a199-bcabc5b48449"))
                .isEqualTo("Central protocol: 3c767f3c-f846-463d-a199-bcabc5b48449");
        assertThat(AuditDetails.sanitize(null)).isNull();
    }

    @Test
    void capsTheLengthToTheColumnSize() {
        assertThat(AuditDetails.sanitize("x".repeat(2_000))).hasSize(AuditDetails.MAX_LENGTH).endsWith("...");
    }
}
