package dev.challenge.portability.application;

import dev.challenge.portability.domain.Authorization;
import dev.challenge.portability.domain.AuthorizationRepository;
import dev.challenge.portability.domain.ScheduledInstallment;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
public class AuthorizationService {

    private final AuthorizationRepository authorizations;
    private final CentralGateway central;

    public AuthorizationService(AuthorizationRepository authorizations, CentralGateway central) {
        this.authorizations = authorizations;
        this.central = central;
    }

    /**
     * Returns the stored authorization for the pair, or registers it at the Central and stores it. The Central call
     * happens outside any database transaction. Concurrent requests resolve to one row through the unique constraint;
     * the Central returns the same ID for the same pair.
     */
    public AuthorizationResult authorize(String beneficiaryId, String agreementId) {
        Optional<Authorization> existing = authorizations.findByBeneficiaryIdAndAgreementId(beneficiaryId, agreementId);
        if (existing.isPresent()) {
            return new AuthorizationResult(existing.get(), false);
        }
        String externalId = central.authorize(beneficiaryId, agreementId);
        try {
            Authorization created = authorizations.saveAndFlush(
                    new Authorization(beneficiaryId, agreementId, externalId, Instant.now()));
            return new AuthorizationResult(created, true);
        } catch (DataIntegrityViolationException concurrentCreation) {
            return authorizations.findByBeneficiaryIdAndAgreementId(beneficiaryId, agreementId)
                    .map(authorization -> new AuthorizationResult(authorization, false))
                    .orElseThrow(() -> concurrentCreation);
        }
    }

    /**
     * Schedule restricted to agreements the beneficiary authorized locally. Without a local authorization the Central
     * is not called.
     */
    public List<ScheduledInstallment> authorizedSchedule(String beneficiaryId) {
        Set<String> authorizedAgreements = authorizations.findAgreementIdsByBeneficiaryId(beneficiaryId);
        if (authorizedAgreements.isEmpty()) {
            throw new BeneficiaryNotAuthorizedException(beneficiaryId);
        }
        return central.schedule(beneficiaryId).stream()
                .filter(installment -> authorizedAgreements.contains(installment.agreementId()))
                .toList();
    }

    public record AuthorizationResult(Authorization authorization, boolean created) {
    }
}
