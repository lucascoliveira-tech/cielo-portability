package dev.challenge.portability.adapter.central;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.ByteArrayOutputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * HMAC-SHA256 over the canonical message forms documented in docs/central-mock.md.
 * Kept identical to the Central mock's copy: the two applications are deployed independently.
 * Signatures are lowercase hexadecimal and compared in constant time.
 */
public class HmacSigner {

    public static final String HEADER = "X-Signature";
    private static final String ALGORITHM = "HmacSHA256";
    private static final int MINIMUM_SECRET_BYTES = 32;

    private final SecretKeySpec key;

    public HmacSigner(String secret) {
        if (secret == null || secret.getBytes(UTF_8).length < MINIMUM_SECRET_BYTES) {
            throw new IllegalArgumentException("HMAC secret must have at least " + MINIMUM_SECRET_BYTES + " bytes");
        }
        this.key = new SecretKeySpec(secret.getBytes(UTF_8), ALGORITHM);
    }

    /** METHOD + "\n" + PATH + "\n" + IDEMPOTENCY_KEY (empty when absent) + "\n" + raw body bytes. */
    public static byte[] requestMessage(String method, String path, String idempotencyKey, byte[] body) {
        String head = method + "\n" + path + "\n" + (idempotencyKey == null ? "" : idempotencyKey) + "\n";
        return concat(head.getBytes(UTF_8), body);
    }

    /** STATUS_CODE + "\n" + raw body bytes. */
    public static byte[] responseMessage(int status, byte[] body) {
        return concat((status + "\n").getBytes(UTF_8), body);
    }

    public String sign(byte[] message) {
        return HexFormat.of().formatHex(mac(message));
    }

    public boolean verify(byte[] message, String signature) {
        if (signature == null) {
            return false;
        }
        byte[] provided;
        try {
            provided = HexFormat.of().parseHex(signature);
        } catch (IllegalArgumentException invalidHex) {
            return false;
        }
        return MessageDigest.isEqual(mac(message), provided);
    }

    private byte[] mac(byte[] message) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return mac.doFinal(message);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    private static byte[] concat(byte[] head, byte[] body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(head.length + body.length);
        out.writeBytes(head);
        out.writeBytes(body);
        return out.toByteArray();
    }
}
