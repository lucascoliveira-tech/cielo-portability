package dev.challenge.portability.application;

import dev.challenge.portability.domain.ReceivingAccount;
import java.util.List;

/** Payload sent to the Central. Built from stored data so every attempt sends the same logical request. */
public record CentralSubmission(String beneficiaryId, List<String> installmentIds, String assigneeCreditor,
        ReceivingAccount destinationAccount) {
}
