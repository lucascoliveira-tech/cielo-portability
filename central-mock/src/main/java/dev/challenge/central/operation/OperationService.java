package dev.challenge.central.operation;

import dev.challenge.central.CentralProperties;
import dev.challenge.central.beneficiary.AuthorizationRepository;
import dev.challenge.central.beneficiary.Beneficiary;
import dev.challenge.central.beneficiary.BeneficiaryRepository;
import dev.challenge.central.beneficiary.Installment;
import dev.challenge.central.beneficiary.InstallmentRepository;
import dev.challenge.central.beneficiary.SimulationScenario;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OperationService {

    static final String SIMULATED_REJECTION = "Rejeicao simulada pela Central para o beneficiario.";
    private static final int DECISION_BATCH_SIZE = 50;

    private final OperationRepository operations;
    private final BeneficiaryRepository beneficiaries;
    private final AuthorizationRepository authorizations;
    private final InstallmentRepository installments;
    private final TransactionTemplate transaction;
    private final CentralProperties.Simulation simulation;
    private final Clock clock;

    OperationService(OperationRepository operations, BeneficiaryRepository beneficiaries,
            AuthorizationRepository authorizations, InstallmentRepository installments,
            TransactionTemplate transaction, CentralProperties properties, Clock clock) {
        this.operations = operations;
        this.beneficiaries = beneficiaries;
        this.authorizations = authorizations;
        this.installments = installments;
        this.transaction = transaction;
        this.simulation = properties.simulation();
        this.clock = clock;
    }

    /**
     * Registers an operation once per idempotency key. A replay with the same logical payload returns the original
     * protocol; a different payload is a conflict. Concurrent first submissions are resolved by the unique key.
     */
    Submission submit(String idempotencyKey, PortabilityRequest request) {
        String requestHash = request.logicalHash();
        Optional<PortabilityOperation> existing = operations.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), requestHash);
        }
        try {
            return transaction.execute(status -> create(idempotencyKey, requestHash, request));
        } catch (DataIntegrityViolationException concurrentSubmission) {
            return operations.findByIdempotencyKey(idempotencyKey)
                    .map(operation -> replay(operation, requestHash))
                    .orElseThrow(() -> concurrentSubmission);
        }
    }

    private Submission replay(PortabilityOperation operation, String requestHash) {
        if (!operation.getRequestHash().equals(requestHash)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Idempotency-Key ja utilizada com outra solicitacao.");
        }
        return new Submission(operation.getProtocol(), false);
    }

    private Submission create(String idempotencyKey, String requestHash, PortabilityRequest request) {
        Instant now = Instant.now();
        Optional<Beneficiary> beneficiary = beneficiaries.findById(request.beneficiarioId());
        List<Installment> selected = installments.lockAllById(request.parcelas());
        String reason = beneficiary.isEmpty()
                ? "Beneficiario nao encontrado."
                : ineligibilityReason(request, selected, LocalDate.now(clock));

        PortabilityOperation operation = reason == null
                ? PortabilityOperation.pending(idempotencyKey, requestHash, request, now,
                        now.plus(simulation.decisionDelay()))
                : PortabilityOperation.rejected(idempotencyKey, requestHash, request, now, reason);
        operations.saveAndFlush(operation);
        if (reason == null) {
            selected.forEach(installment -> installment.reserve(operation.getProtocol()));
        }
        boolean delayResponse = beneficiary.map(b -> b.getScenario() == SimulationScenario.TIMEOUT).orElse(false);
        return new Submission(operation.getProtocol(), delayResponse);
    }

    private String ineligibilityReason(PortabilityRequest request, List<Installment> selected, LocalDate today) {
        List<String> reasons = new ArrayList<>();
        Set<String> found = new HashSet<>();
        Set<String> authorizedAgreements = authorizations.findAuthorizedAgreementIds(request.beneficiarioId());
        for (Installment installment : selected) {
            found.add(installment.getId());
            String reason = installment.ineligibilityReason(request.beneficiarioId(),
                    authorizedAgreements.contains(installment.getAgreement().getId()), today);
            if (reason != null) {
                reasons.add(reason);
            }
        }
        request.parcelas().stream().filter(id -> !found.contains(id)).sorted()
                .forEach(id -> reasons.add("Parcela " + id + " inexistente."));
        return reasons.isEmpty() ? null : String.join(" ", reasons);
    }

    /** Confirms or rejects due pending operations according to the beneficiary's scenario. Returns how many. */
    @Transactional
    public int decideDueOperations() {
        Instant now = Instant.now();
        List<PortabilityOperation> due = operations.lockDue(now, DECISION_BATCH_SIZE);
        for (PortabilityOperation operation : due) {
            List<Installment> reserved = installments.findByReservedBy(operation.getProtocol());
            boolean reject = beneficiaries.findById(operation.getBeneficiaryId())
                    .map(beneficiary -> beneficiary.getScenario() == SimulationScenario.REJECT)
                    .orElse(true);
            if (reject) {
                reserved.forEach(Installment::release);
                operation.reject(SIMULATED_REJECTION, now);
            } else {
                reserved.forEach(installment -> installment.transferTo(
                        operation.getAssigneeCreditor(), operation.getReceivingAccount()));
                operation.confirm(now);
            }
        }
        return due.size();
    }

    PortabilityOperation find(UUID protocol) {
        return operations.findById(protocol).orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Protocolo nao encontrado."));
    }

    /** @param delayResponse true when the TIMEOUT scenario must delay this first response */
    record Submission(UUID protocol, boolean delayResponse) {
    }
}
