package dev.challenge.central.beneficiary;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
class BeneficiaryService {

    private final AgreementRepository agreements;
    private final AuthorizationRepository authorizations;
    private final BeneficiaryRepository beneficiaries;
    private final InstallmentRepository installments;
    private final TransactionTemplate transaction;

    BeneficiaryService(AgreementRepository agreements, AuthorizationRepository authorizations,
            BeneficiaryRepository beneficiaries, InstallmentRepository installments, TransactionTemplate transaction) {
        this.agreements = agreements;
        this.authorizations = authorizations;
        this.beneficiaries = beneficiaries;
        this.installments = installments;
        this.transaction = transaction;
    }

    /** Returns the existing authorization for the pair, or creates it. Concurrent creations resolve to one record. */
    AuthorizationResult authorize(String beneficiaryId, String agreementId) {
        if (!agreements.existsByIdAndBeneficiaryId(agreementId, beneficiaryId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Convenio nao encontrado para o beneficiario.");
        }
        var existing = authorizations.findByBeneficiaryIdAndAgreementId(beneficiaryId, agreementId);
        if (existing.isPresent()) {
            return new AuthorizationResult(existing.get().getId(), false);
        }
        try {
            Authorization created = transaction.execute(status -> authorizations.saveAndFlush(
                    new Authorization(beneficiaryId, agreementId, Instant.now())));
            return new AuthorizationResult(created.getId(), true);
        } catch (DataIntegrityViolationException concurrentCreation) {
            return authorizations.findByBeneficiaryIdAndAgreementId(beneficiaryId, agreementId)
                    .map(authorization -> new AuthorizationResult(authorization.getId(), false))
                    .orElseThrow(() -> concurrentCreation);
        }
    }

    /** Installments of the agreements the beneficiary authorized. */
    List<Installment> schedule(String beneficiaryId) {
        if (!beneficiaries.existsById(beneficiaryId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Beneficiario nao encontrado.");
        }
        Set<String> authorizedAgreements = authorizations.findAuthorizedAgreementIds(beneficiaryId);
        if (authorizedAgreements.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Beneficiario sem autorizacao (opt-in).");
        }
        return installments.findSchedule(beneficiaryId, authorizedAgreements);
    }

    record AuthorizationResult(UUID authorizationId, boolean created) {
    }
}
