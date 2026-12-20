package dev.challenge.portability.domain;

import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * Local portability operation. REQUESTED and PENDING are active and processed by whoever holds the claim
 * ({@code claimToken} until {@code claimedUntil}); CONFIRMED and REJECTED are terminal. Every transition is
 * conditional on the current status, and the version column rejects stale concurrent updates.
 */
@Entity
@Table(name = "portability_operations")
public class PortabilityOperation {

    private static final int MAX_REJECTION_REASON = 1000;

    @Id
    private UUID id;

    private String idempotencyKey;

    private String requestHash;

    private String beneficiaryId;

    private String assigneeCreditor;

    @Embedded
    private ReceivingAccount destinationAccount;

    @Enumerated(EnumType.STRING)
    private OperationStatus status;

    private String protocol;

    private int submissionAttempts;

    /** When the next Central call (submission or status check) is due; null once terminal. */
    private Instant nextAttemptAt;

    /** Last technical failure kind, cleared after the next successful Central exchange. */
    private String lastFailure;

    private int consecutiveFailures;

    private UUID claimToken;

    private Instant claimedUntil;

    private String rejectionReason;

    private Instant completedAt;

    private Instant createdAt;

    private Instant updatedAt;

    @Version
    private long version;

    protected PortabilityOperation() {
    }

    /** A new local operation, already claimed by the request that submits it, so the scheduler leaves it alone. */
    public static PortabilityOperation requested(String idempotencyKey, String requestHash, String beneficiaryId,
            String assigneeCreditor, ReceivingAccount destinationAccount, Instant now, UUID claimToken,
            Instant claimedUntil) {
        PortabilityOperation operation = new PortabilityOperation();
        operation.id = UUID.randomUUID();
        operation.idempotencyKey = idempotencyKey;
        operation.requestHash = requestHash;
        operation.beneficiaryId = beneficiaryId;
        operation.assigneeCreditor = assigneeCreditor;
        operation.destinationAccount = destinationAccount;
        operation.status = OperationStatus.REQUESTED;
        operation.nextAttemptAt = now;
        operation.claimToken = claimToken;
        operation.claimedUntil = claimedUntil;
        operation.createdAt = now;
        operation.updatedAt = now;
        return operation;
    }

    public boolean isActive() {
        return status == OperationStatus.REQUESTED || status == OperationStatus.PENDING;
    }

    public void claim(UUID token, Instant until) {
        claimToken = token;
        claimedUntil = until;
    }

    public boolean holdsClaim(UUID token) {
        return isActive() && token.equals(claimToken);
    }

    /** REQUESTED -> PENDING. Returns false, changing nothing, if the operation already left REQUESTED. */
    public boolean acceptByCentral(String centralProtocol, Instant now, Instant firstStatusCheckAt) {
        if (status != OperationStatus.REQUESTED) {
            return false;
        }
        status = OperationStatus.PENDING;
        protocol = centralProtocol;
        submissionAttempts++;
        succeeded(now, firstStatusCheckAt);
        return true;
    }

    /** The Central still reports the operation as pending. */
    public boolean stillPending(Instant now, Instant nextStatusCheckAt) {
        if (status != OperationStatus.PENDING) {
            return false;
        }
        succeeded(now, nextStatusCheckAt);
        return true;
    }

    /**
     * Records a technical failure. The status does not change: the Central may or may not have processed the call,
     * so a failure is never treated as a rejection. Retried at {@code retryAt} with the same idempotency key.
     */
    public boolean recordFailure(String failure, Instant now, Instant retryAt) {
        if (!isActive()) {
            return false;
        }
        if (status == OperationStatus.REQUESTED) {
            submissionAttempts++;
        }
        consecutiveFailures++;
        lastFailure = failure;
        nextAttemptAt = retryAt;
        releaseClaim(now);
        return true;
    }

    /** PENDING -> CONFIRMED, only on the Central's confirmation. */
    public boolean confirm(Instant now) {
        return complete(OperationStatus.CONFIRMED, null, now);
    }

    /** PENDING -> REJECTED, only on the Central's rejection. */
    public boolean reject(String reason, Instant now) {
        String safeReason = reason == null || reason.isBlank() ? "No reason provided by the Central." : reason;
        return complete(OperationStatus.REJECTED,
                safeReason.length() > MAX_REJECTION_REASON ? safeReason.substring(0, MAX_REJECTION_REASON) : safeReason,
                now);
    }

    private boolean complete(OperationStatus terminal, String reason, Instant now) {
        if (status != OperationStatus.PENDING) {
            return false;
        }
        status = terminal;
        rejectionReason = reason;
        completedAt = now;
        consecutiveFailures = 0;
        lastFailure = null;
        nextAttemptAt = null;
        releaseClaim(now);
        return true;
    }

    private void succeeded(Instant now, Instant nextAt) {
        consecutiveFailures = 0;
        lastFailure = null;
        nextAttemptAt = nextAt;
        releaseClaim(now);
    }

    private void releaseClaim(Instant now) {
        claimToken = null;
        claimedUntil = null;
        updatedAt = now;
    }

    /** Stable key sent to the Central for every submission attempt of this operation. */
    public String centralIdempotencyKey() {
        return id.toString();
    }

    public UUID getId() {
        return id;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public String getBeneficiaryId() {
        return beneficiaryId;
    }

    public String getAssigneeCreditor() {
        return assigneeCreditor;
    }

    public ReceivingAccount getDestinationAccount() {
        return destinationAccount;
    }

    public OperationStatus getStatus() {
        return status;
    }

    public String getProtocol() {
        return protocol;
    }

    public int getSubmissionAttempts() {
        return submissionAttempts;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public String getLastFailure() {
        return lastFailure;
    }

    public int getConsecutiveFailures() {
        return consecutiveFailures;
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
