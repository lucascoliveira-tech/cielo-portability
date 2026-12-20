package dev.challenge.portability.application;

import dev.challenge.portability.domain.OperationEvent;
import dev.challenge.portability.domain.OperationEventRepository;
import dev.challenge.portability.domain.OperationEventType;
import dev.challenge.portability.domain.OperationInstallment;
import dev.challenge.portability.domain.OperationInstallmentRepository;
import dev.challenge.portability.domain.OperationStatus;
import dev.challenge.portability.domain.PortabilityOperation;
import dev.challenge.portability.domain.PortabilityOperationRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Drives active operations with the Central: submits REQUESTED ones (same payload and idempotency key on every
 * attempt) and polls PENDING ones by protocol. Used by the initial request and by the durable scheduler.
 *
 * <p>Concurrency: an operation is processed only by the holder of its claim. Claims are taken in a short
 * transaction ({@code FOR UPDATE SKIP LOCKED}), the Central call runs without a transaction, and the outcome is
 * committed only if the claim is still held. State, reservations and audit event change in one transaction.
 */
@Service
public class OperationProcessor {

    private static final Logger log = LoggerFactory.getLogger(OperationProcessor.class);

    private final PortabilityOperationRepository operations;
    private final OperationInstallmentRepository installments;
    private final OperationEventRepository events;
    private final CentralGateway central;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final ProcessingProperties properties;

    public OperationProcessor(PortabilityOperationRepository operations, OperationInstallmentRepository installments,
            OperationEventRepository events, CentralGateway central, TransactionTemplate transaction, Clock clock,
            ProcessingProperties properties) {
        this.operations = operations;
        this.installments = installments;
        this.events = events;
        this.central = central;
        this.transaction = transaction;
        this.clock = clock;
        this.properties = properties;
    }

    /** A claim on one operation, held until committed or until {@code claimDuration} elapses. */
    public record Claim(UUID operationId, UUID token) {
    }

    public UUID newClaimToken() {
        return UUID.randomUUID();
    }

    public Instant claimExpiry(Instant now) {
        return now.plus(properties.claimDuration());
    }

    /**
     * Claims due operations and processes them one by one. Unclaimed and expired-claim operations are picked up, so
     * work interrupted by a crash or restart resumes once its claim expires.
     *
     * @return how many operations were claimed
     */
    public int processDueOperations() {
        List<Claim> claims = transaction.execute(status -> claimDue());
        for (Claim claim : claims) {
            try {
                process(claim);
            } catch (RuntimeException unexpected) {
                // The claim expires and the operation is retried later; nothing is lost.
                log.error("Processing operation {} failed unexpectedly", claim.operationId(), unexpected);
            }
        }
        return claims.size();
    }

    private List<Claim> claimDue() {
        Instant now = clock.instant();
        return operations.lockDueUnclaimed(now, properties.batchSize()).stream()
                .map(operation -> {
                    UUID token = newClaimToken();
                    operation.claim(token, claimExpiry(now));
                    return new Claim(operation.getId(), token);
                })
                .toList();
    }

    /** Performs one Central exchange for a claimed operation and returns its resulting state. */
    public OperationView process(Claim claim) {
        PortabilityOperation operation = operations.findById(claim.operationId()).orElseThrow();
        if (!operation.holdsClaim(claim.token())) {
            return view(operation);
        }
        return switch (operation.getStatus()) {
            case REQUESTED -> submit(operation, claim);
            case PENDING -> checkStatus(operation, claim);
            case CONFIRMED, REJECTED -> view(operation);
        };
    }

    private OperationView submit(PortabilityOperation operation, Claim claim) {
        List<String> installmentIds = installments.findByOperationIdOrderByInstallmentId(operation.getId()).stream()
                .map(OperationInstallment::getInstallmentId)
                .toList();
        CentralSubmission submission = new CentralSubmission(operation.getBeneficiaryId(), installmentIds,
                operation.getAssigneeCreditor(), operation.getDestinationAccount());
        String protocol;
        try {
            protocol = central.submitOperation(operation.centralIdempotencyKey(), submission);
        } catch (CentralIntegrationException failure) {
            return recordFailure(claim, "SUBMISSION", failure);
        }
        try {
            return commit(claim, current -> {
                Instant now = clock.instant();
                if (current.acceptByCentral(protocol, now, now.plus(properties.polling().defaultInterval()))) {
                    events.save(new OperationEvent(current.getId(), OperationEventType.SUBMITTED,
                            OperationStatus.REQUESTED, OperationStatus.PENDING, "Central protocol: " + protocol, now));
                }
            });
        } catch (DataIntegrityViolationException violation) {
            if (!Constraints.violated(violation, Constraints.PROTOCOL)) {
                throw violation;
            }
            // The Central must issue one protocol per operation; a reused one cannot be trusted. Recoverable: the
            // operation stays REQUESTED and is resubmitted with backoff, never rejected.
            return recordFailure(claim, "SUBMISSION", new CentralIntegrationException(
                    CentralIntegrationException.Failure.UNEXPECTED_RESPONSE,
                    "Central returned protocol " + protocol + ", already assigned to another operation"));
        }
    }

    private OperationView checkStatus(PortabilityOperation operation, Claim claim) {
        CentralOperationStatus status;
        try {
            status = central.operationStatus(operation.getProtocol());
        } catch (CentralIntegrationException failure) {
            return recordFailure(claim, "STATUS_CHECK", failure);
        }
        return commit(claim, current -> {
            Instant now = clock.instant();
            switch (status.state()) {
                case PENDING -> current.stillPending(now, now.plus(properties.pollDelay(status.retryAfter())));
                case CONFIRMED -> {
                    if (current.confirm(now)) {
                        installments.releaseReservations(current.getId());
                        events.save(new OperationEvent(current.getId(), OperationEventType.CONFIRMED,
                                OperationStatus.PENDING, OperationStatus.CONFIRMED,
                                "Confirmed by the Central; receiving account changed there.", now));
                    }
                }
                case REJECTED -> {
                    if (current.reject(status.rejectionReason(), now)) {
                        installments.releaseReservations(current.getId());
                        // The Central's reason is untrusted free text and may contain personal or account data:
                        // it is kept (bounded) on the operation for display, never copied into the permanent audit.
                        events.save(new OperationEvent(current.getId(), OperationEventType.REJECTED,
                                OperationStatus.PENDING, OperationStatus.REJECTED,
                                "Rejected by the Central. The reason is kept on the operation.", now));
                    }
                }
            }
        });
    }

    private OperationView recordFailure(Claim claim, String phase, CentralIntegrationException failure) {
        return commit(claim, current -> {
            Instant now = clock.instant();
            OperationStatus status = current.getStatus();
            Instant retryAt = now.plus(properties.retryDelay(current.getConsecutiveFailures() + 1));
            if (current.recordFailure(failure.getFailure().name(), now, retryAt)) {
                events.save(new OperationEvent(current.getId(), OperationEventType.INTEGRATION_FAILURE, status,
                        status, phase + " " + failure.getFailure() + ": " + failure.getMessage() + ". Retry at "
                                + retryAt + ".", now));
            }
        });
    }

    /** Applies an outcome only while the claim is still held; otherwise another worker owns the operation. */
    private OperationView commit(Claim claim, Consumer<PortabilityOperation> outcome) {
        return transaction.execute(status -> {
            PortabilityOperation current = operations.findById(claim.operationId()).orElseThrow();
            if (current.holdsClaim(claim.token())) {
                outcome.accept(current);
                // Flush here so constraint violations surface as translated exceptions inside this method.
                operations.flush();
            } else {
                log.info("Claim on operation {} was lost; outcome discarded", claim.operationId());
            }
            return view(current);
        });
    }

    private OperationView view(PortabilityOperation operation) {
        return new OperationView(operation, installments.findByOperationIdOrderByInstallmentId(operation.getId()));
    }
}
