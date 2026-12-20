package dev.challenge.portability.application;

import dev.challenge.portability.domain.Authorization;
import dev.challenge.portability.domain.AuthorizationRepository;
import dev.challenge.portability.domain.OperationInstallmentRepository;
import dev.challenge.portability.domain.ScheduledInstallment;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
public class AuthorizationService {

    private final AuthorizationRepository authorizations;
    private final OperationInstallmentRepository operationInstallments;
    private final CentralGateway central;
    private final Clock clock;

    public AuthorizationService(AuthorizationRepository authorizations,
            OperationInstallmentRepository operationInstallments, CentralGateway central, Clock clock) {
        this.authorizations = authorizations;
        this.operationInstallments = operationInstallments;
        this.central = central;
        this.clock = clock;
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
                    new Authorization(beneficiaryId, agreementId, externalId, clock.instant()));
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
        Set<String> authorizedAgreements = requireAuthorized(beneficiaryId);
        return central.schedule(beneficiaryId).stream()
                .filter(installment -> authorizedAgreements.contains(installment.agreementId()))
                .toList();
    }

    /** @return the agreements the beneficiary authorized; at least one is required */
    public Set<String> requireAuthorized(String beneficiaryId) {
        Set<String> authorizedAgreements = authorizations.findAgreementIdsByBeneficiaryId(beneficiaryId);
        if (authorizedAgreements.isEmpty()) {
            throw new BeneficiaryNotAuthorizedException(beneficiaryId);
        }
        return authorizedAgreements;
    }

    /**
     * Authorized schedule with eligibility: open, deduction date after today (UTC), and not held by an active local
     * operation.
     */
    public List<ScheduleEntry> scheduleWithEligibility(String beneficiaryId) {
        List<ScheduledInstallment> schedule = authorizedSchedule(beneficiaryId);
        Set<String> active = operationInstallments.findActiveInstallmentIds(
                schedule.stream().map(ScheduledInstallment::installmentId).toList());
        LocalDate today = LocalDate.now(clock);
        return schedule.stream()
                .map(installment -> new ScheduleEntry(installment,
                        installment.isEligibleOn(today) && !active.contains(installment.installmentId())))
                .toList();
    }

    public record ScheduleEntry(ScheduledInstallment installment, boolean eligible) {
    }

    public record AuthorizationResult(Authorization authorization, boolean created) {
    }
}
