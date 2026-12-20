package dev.challenge.portability.domain;

import java.util.regex.Pattern;

/**
 * Last line of defence for audit text. Events are written with safe, purpose-built messages (no payloads, accounts,
 * secrets or signatures); this also strips control characters, masks long hexadecimal runs such as HMAC signatures,
 * and caps the length to the column size.
 */
public final class AuditDetails {

    static final int MAX_LENGTH = 500;
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}+");
    private static final Pattern LONG_HEX = Pattern.compile("(?i)\\b[0-9a-f]{32,}\\b");

    private AuditDetails() {
    }

    public static String sanitize(String details) {
        if (details == null) {
            return null;
        }
        String safe = LONG_HEX.matcher(CONTROL.matcher(details).replaceAll(" ")).replaceAll("[redacted]").strip();
        return safe.length() > MAX_LENGTH ? safe.substring(0, MAX_LENGTH - 3) + "..." : safe;
    }
}
