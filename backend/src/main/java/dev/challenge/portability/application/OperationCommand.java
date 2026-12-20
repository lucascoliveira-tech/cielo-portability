package dev.challenge.portability.application;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.challenge.portability.domain.ReceivingAccount;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * A portability request, already validated and normalized by the caller: trimmed text and installment IDs sorted
 * without duplicates. Equal logical requests therefore have equal hashes.
 */
public record OperationCommand(String beneficiaryId, List<String> installmentIds, String assigneeCreditor,
        ReceivingAccount destinationAccount) {

    public OperationCommand {
        installmentIds = installmentIds.stream().sorted().distinct().toList();
    }

    /** SHA-256 over length-prefixed fields, so no separator inside a value can make two requests collide. */
    public String requestHash() {
        StringBuilder canonical = new StringBuilder();
        for (String field : List.of(beneficiaryId, String.join(",", installmentIds), assigneeCreditor,
                destinationAccount.bank(), destinationAccount.branch(), destinationAccount.account())) {
            canonical.append(field.length()).append(':').append(field).append(';');
        }
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(canonical.toString().getBytes(UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
