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

@Entity
@Table(name = "portability_operations")
public class PortabilityOperation {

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

    /** When the next Central call (submission or status check) is due. */
    private Instant nextAttemptAt;

    /** Last technical failure kind, cleared when the Central accepts the operation. */
    private String lastFailure;

    private Instant createdAt;

    private Instant updatedAt;

    @Version
    private long version;

    protected PortabilityOperation() {
    }

    /** A new local operation, due for submission to the Central immediately. */
    public static PortabilityOperation requested(String idempotencyKey, String requestHash, String beneficiaryId,
            String assigneeCreditor, ReceivingAccount destinationAccount, Instant now) {
        PortabilityOperation operation = new PortabilityOperation();
        operation.id = UUID.randomUUID();
        operation.idempotencyKey = idempotencyKey;
        operation.requestHash = requestHash;
        operation.beneficiaryId = beneficiaryId;
        operation.assigneeCreditor = assigneeCreditor;
        operation.destinationAccount = destinationAccount;
        operation.status = OperationStatus.REQUESTED;
        operation.nextAttemptAt = now;
        operation.createdAt = now;
        operation.updatedAt = now;
        return operation;
    }

    /** REQUESTED -> PENDING. Returns false, changing nothing, if the operation already left REQUESTED. */
    public boolean acceptByCentral(String centralProtocol, Instant now) {
        if (status != OperationStatus.REQUESTED) {
            return false;
        }
        status = OperationStatus.PENDING;
        protocol = centralProtocol;
        submissionAttempts++;
        lastFailure = null;
        nextAttemptAt = now;
        updatedAt = now;
        return true;
    }

    /**
     * Records a failed or uncertain submission. The operation stays REQUESTED: the Central may or may not have
     * registered it, so it is never treated as rejected. Resubmission uses the same idempotency key.
     */
    public boolean recordSubmissionFailure(String failure, Instant now) {
        if (status != OperationStatus.REQUESTED) {
            return false;
        }
        submissionAttempts++;
        lastFailure = failure;
        updatedAt = now;
        return true;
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

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
