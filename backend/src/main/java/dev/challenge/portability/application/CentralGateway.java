package dev.challenge.portability.application;

import dev.challenge.portability.domain.ScheduledInstallment;
import java.util.List;

/**
 * Port to the external Central. Implementations verify message integrity and throw
 * {@link CentralIntegrationException} for technical failures, never a business outcome.
 */
public interface CentralGateway {

    /**
     * @return the Central's authorization ID; the Central returns the same ID for a repeated pair
     * @throws AgreementNotFoundException when the agreement does not belong to the beneficiary
     */
    String authorize(String beneficiaryId, String agreementId);

    /** @throws BeneficiaryNotAuthorizedException when the Central has no authorization for the beneficiary */
    List<ScheduledInstallment> schedule(String beneficiaryId);

    /**
     * Registers a portability operation. The same idempotency key must be used for every attempt of one operation;
     * the Central then returns the original protocol instead of creating a second operation.
     *
     * @return the Central protocol
     */
    String submitOperation(String idempotencyKey, CentralSubmission submission);

    /** Current status of an operation the Central accepted. An unknown protocol is a technical failure. */
    CentralOperationStatus operationStatus(String protocol);
}
