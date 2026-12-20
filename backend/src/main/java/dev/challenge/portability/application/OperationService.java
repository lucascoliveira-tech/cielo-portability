package dev.challenge.portability.application;

import dev.challenge.portability.domain.OperationEvent;
import dev.challenge.portability.domain.OperationEventRepository;
import dev.challenge.portability.domain.OperationEventType;
import dev.challenge.portability.domain.OperationInstallment;
import dev.challenge.portability.domain.OperationInstallmentRepository;
import dev.challenge.portability.domain.OperationStatus;
import dev.challenge.portability.domain.PortabilityOperation;
import dev.challenge.portability.domain.PortabilityOperationRepository;
import dev.challenge.portability.domain.ScheduledInstallment;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Registers portability operations. Transaction boundaries are explicit: the schedule lookup and the Central
 * submission run outside any database transaction; each state change and its audit event commit together.
 */
@Service
public class OperationService {

    private static final String IDEMPOTENCY_KEY_CONSTRAINT = "uk_operations_idempotency_key";
    private static final String ACTIVE_INSTALLMENT_CONSTRAINT = "uk_operation_installments_active";

    private final PortabilityOperationRepository operations;
    private final OperationInstallmentRepository installments;
    private final OperationEventRepository events;
    private final AuthorizationService authorizationService;
    private final CentralGateway central;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public OperationService(PortabilityOperationRepository operations, OperationInstallmentRepository installments,
            OperationEventRepository events, AuthorizationService authorizationService, CentralGateway central,
            TransactionTemplate transaction, Clock clock) {
        this.operations = operations;
        this.installments = installments;
        this.events = events;
        this.authorizationService = authorizationService;
        this.central = central;
        this.transaction = transaction;
        this.clock = clock;
    }

    /**
     * Idempotent registration. A known key with the same logical request returns the stored operation without
     * calling the Central again; a different request is a conflict. A new request is validated, persisted as
     * REQUESTED, then submitted once. Uncertain failures keep it REQUESTED for later recovery (F05).
     */
    public OperationView submit(String idempotencyKey, OperationCommand command) {
        String requestHash = command.requestHash();
        Optional<PortabilityOperation> existing = operations.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), requestHash);
        }
        List<ScheduledInstallment> selected = eligibleInstallments(command);
        PortabilityOperation operation;
        try {
            operation = transaction.execute(status -> register(idempotencyKey, requestHash, command, selected));
        } catch (DataIntegrityViolationException violation) {
            if (violates(violation, IDEMPOTENCY_KEY_CONSTRAINT)) {
                // A concurrent request with the same key committed first.
                return replay(operations.findByIdempotencyKey(idempotencyKey).orElseThrow(() -> violation),
                        requestHash);
            }
            if (violates(violation, ACTIVE_INSTALLMENT_CONSTRAINT)) {
                throw new InstallmentInActiveOperationException(
                        installments.findActiveInstallmentIds(command.installmentIds()));
            }
            throw violation;
        }
        return submitToCentral(operation, command.installmentIds());
    }

    private OperationView replay(PortabilityOperation operation, String requestHash) {
        if (!operation.getRequestHash().equals(requestHash)) {
            throw new IdempotencyConflictException();
        }
        return view(operation);
    }

    /**
     * Authorization, local active operations, then ownership and eligibility against the Central's authoritative
     * schedule. The local check is repeated inside the registration transaction and backed by a unique index.
     */
    private List<ScheduledInstallment> eligibleInstallments(OperationCommand command) {
        authorizationService.requireAuthorized(command.beneficiaryId());
        Set<String> alreadyActive = installments.findActiveInstallmentIds(command.installmentIds());
        if (!alreadyActive.isEmpty()) {
            throw new InstallmentInActiveOperationException(alreadyActive);
        }
        Map<String, ScheduledInstallment> schedule = authorizationService.authorizedSchedule(command.beneficiaryId())
                .stream()
                .collect(Collectors.toMap(ScheduledInstallment::installmentId, Function.identity(), (a, b) -> a));
        LocalDate today = LocalDate.now(clock);
        List<String> reasons = new ArrayList<>();
        List<ScheduledInstallment> selected = new ArrayList<>();
        for (String installmentId : command.installmentIds()) {
            ScheduledInstallment installment = schedule.get(installmentId);
            if (installment == null) {
                reasons.add(installmentId + " is not in the beneficiary's authorized schedule.");
            } else if (!installment.isEligibleOn(today)) {
                reasons.add(installmentId + " is not open with a future deduction date (status "
                        + installment.status() + ", " + installment.deductionDate() + ").");
            } else {
                selected.add(installment);
            }
        }
        if (!reasons.isEmpty()) {
            throw new InstallmentNotEligibleException(reasons);
        }
        return selected;
    }

    private PortabilityOperation register(String idempotencyKey, String requestHash, OperationCommand command,
            List<ScheduledInstallment> selected) {
        Set<String> alreadyActive = installments.findActiveInstallmentIds(command.installmentIds());
        if (!alreadyActive.isEmpty()) {
            throw new InstallmentInActiveOperationException(alreadyActive);
        }
        Instant now = clock.instant();
        // Flushed first so that a concurrent duplicate key fails on the key, before any installment row.
        PortabilityOperation operation = operations.saveAndFlush(PortabilityOperation.requested(idempotencyKey,
                requestHash, command.beneficiaryId(), command.assigneeCreditor(), command.destinationAccount(), now));
        installments.saveAllAndFlush(selected.stream()
                .map(installment -> new OperationInstallment(operation.getId(), installment))
                .toList());
        events.save(new OperationEvent(operation.getId(), OperationEventType.REQUESTED, null,
                OperationStatus.REQUESTED, "Installments: " + String.join(", ", command.installmentIds()), now));
        return operation;
    }

    private OperationView submitToCentral(PortabilityOperation operation, List<String> installmentIds) {
        CentralSubmission submission = new CentralSubmission(operation.getBeneficiaryId(), installmentIds,
                operation.getAssigneeCreditor(), operation.getDestinationAccount());
        UUID operationId = operation.getId();
        try {
            String protocol = central.submitOperation(operation.centralIdempotencyKey(), submission);
            return transaction.execute(status -> markSubmitted(operationId, protocol));
        } catch (CentralIntegrationException failure) {
            return transaction.execute(status -> recordFailure(operationId, failure));
        }
    }

    private OperationView markSubmitted(UUID operationId, String protocol) {
        PortabilityOperation operation = operations.findById(operationId).orElseThrow();
        Instant now = clock.instant();
        if (operation.acceptByCentral(protocol, now)) {
            events.save(new OperationEvent(operationId, OperationEventType.SUBMITTED, OperationStatus.REQUESTED,
                    OperationStatus.PENDING, "Central protocol: " + protocol, now));
        }
        return view(operation);
    }

    private OperationView recordFailure(UUID operationId, CentralIntegrationException failure) {
        PortabilityOperation operation = operations.findById(operationId).orElseThrow();
        Instant now = clock.instant();
        if (operation.recordSubmissionFailure(failure.getFailure().name(), now)) {
            events.save(new OperationEvent(operationId, OperationEventType.INTEGRATION_FAILURE,
                    OperationStatus.REQUESTED, OperationStatus.REQUESTED,
                    failure.getFailure() + ": " + failure.getMessage(), now));
        }
        return view(operation);
    }

    private OperationView view(PortabilityOperation operation) {
        return new OperationView(operation, installments.findByOperationIdOrderByInstallmentId(operation.getId()));
    }

    private static boolean violates(DataIntegrityViolationException violation, String constraint) {
        for (Throwable cause = violation; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException hibernate
                    && constraint.equalsIgnoreCase(hibernate.getConstraintName())) {
                return true;
            }
        }
        return false;
    }
}
