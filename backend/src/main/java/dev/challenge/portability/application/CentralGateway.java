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
}
