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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Registers portability operations. Transaction boundaries are explicit: the schedule lookup and the Central
 * submission run outside any database transaction; each state change and its audit event commit together.
 */
@Service
public class OperationService {

    private final PortabilityOperationRepository operations;
    private final OperationInstallmentRepository installments;
    private final OperationEventRepository events;
    private final AuthorizationService authorizationService;
    private final OperationProcessor processor;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public OperationService(PortabilityOperationRepository operations, OperationInstallmentRepository installments,
            OperationEventRepository events, AuthorizationService authorizationService, OperationProcessor processor,
            TransactionTemplate transaction, Clock clock) {
        this.operations = operations;
        this.installments = installments;
        this.events = events;
        this.authorizationService = authorizationService;
        this.processor = processor;
        this.transaction = transaction;
        this.clock = clock;
    }

    /**
     * Idempotent registration. A known key with the same logical request returns the stored operation without
     * calling the Central again; a different request is a conflict. A new request is validated, persisted as
     * REQUESTED (already claimed by this request, so the scheduler cannot submit it concurrently), then submitted
     * once. Uncertain failures keep it REQUESTED; the scheduler retries it with backoff.
     */
    public OperationView submit(String idempotencyKey, OperationCommand command) {
        String requestHash = command.requestHash();
        Optional<PortabilityOperation> existing = operations.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), requestHash);
        }
        List<ScheduledInstallment> selected;
        try {
            selected = eligibleInstallments(command);
        } catch (InstallmentInActiveOperationException | InstallmentNotEligibleException refused) {
            return replayIfRegisteredMeanwhile(idempotencyKey, requestHash, refused);
        }
        UUID claimToken = processor.newClaimToken();
        PortabilityOperation operation;
        try {
            operation = transaction.execute(status -> register(idempotencyKey, requestHash, command, selected,
                    claimToken));
        } catch (InstallmentInActiveOperationException refused) {
            return replayIfRegisteredMeanwhile(idempotencyKey, requestHash, refused);
        } catch (DataIntegrityViolationException violation) {
            if (Constraints.violated(violation, Constraints.IDEMPOTENCY_KEY)) {
                // A concurrent request with the same key committed first.
                return replay(operations.findByIdempotencyKey(idempotencyKey).orElseThrow(() -> violation),
                        requestHash);
            }
            if (Constraints.violated(violation, Constraints.ACTIVE_INSTALLMENT)) {
                return replayIfRegisteredMeanwhile(idempotencyKey, requestHash, new InstallmentInActiveOperationException(
                        installments.findActiveInstallmentIds(command.installmentIds())));
            }
            throw violation;
        }
        return processor.process(new OperationProcessor.Claim(operation.getId(), claimToken));
    }

    private OperationView replay(PortabilityOperation operation, String requestHash) {
        if (!operation.getRequestHash().equals(requestHash)) {
            throw new IdempotencyConflictException();
        }
        return view(operation);
    }

    /**
     * A request with the same key may have committed after this request's first lookup, and its reservation (or the
     * Central's view of it) is then the reason for the refusal. The key decides first: the same logical request gets
     * that operation, a different one an idempotency conflict. Without such an operation the refusal stands.
     */
    private OperationView replayIfRegisteredMeanwhile(String idempotencyKey, String requestHash,
            RuntimeException refusal) {
        Optional<PortabilityOperation> registered = operations.findByIdempotencyKey(idempotencyKey);
        if (registered.isEmpty()) {
            throw refusal;
        }
        return replay(registered.get(), requestHash);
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
            List<ScheduledInstallment> selected, UUID claimToken) {
        Set<String> alreadyActive = installments.findActiveInstallmentIds(command.installmentIds());
        if (!alreadyActive.isEmpty()) {
            throw new InstallmentInActiveOperationException(alreadyActive);
        }
        Instant now = clock.instant();
        // Flushed first so that a concurrent duplicate key fails on the key, before any installment row.
        PortabilityOperation operation = operations.saveAndFlush(PortabilityOperation.requested(idempotencyKey,
                requestHash, command.beneficiaryId(), command.assigneeCreditor(), command.destinationAccount(), now,
                claimToken, processor.claimExpiry(now)));
        installments.saveAllAndFlush(selected.stream()
                .map(installment -> new OperationInstallment(operation.getId(), installment))
                .toList());
        events.save(new OperationEvent(operation.getId(), OperationEventType.REQUESTED, null,
                OperationStatus.REQUESTED, "Installments: " + String.join(", ", command.installmentIds()), now));
        return operation;
    }

    private OperationView view(PortabilityOperation operation) {
        return new OperationView(operation, installments.findByOperationIdOrderByInstallmentId(operation.getId()));
    }
}
