package dev.challenge.central.operation;

import dev.challenge.central.beneficiary.ReceivingAccount;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "portability_operations")
public class PortabilityOperation {

    static final int MAX_REJECTION_REASON = 1000;

    @Id
    private UUID protocol;

    private String idempotencyKey;

    private String requestHash;

    private String beneficiaryId;

    private String assigneeCreditor;

    @Embedded
    private ReceivingAccount receivingAccount;

    @Enumerated(EnumType.STRING)
    private OperationStatus status;

    private String rejectionReason;

    private Instant createdAt;

    private Instant decideAt;

    private Instant decidedAt;

    protected PortabilityOperation() {
    }

    private PortabilityOperation(String idempotencyKey, String requestHash, PortabilityRequest request, Instant now) {
        this.protocol = UUID.randomUUID();
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.beneficiaryId = request.beneficiarioId();
        this.assigneeCreditor = request.credorCessionario();
        this.receivingAccount = request.contaRecebimento().toReceivingAccount();
        this.createdAt = now;
    }

    static PortabilityOperation pending(String idempotencyKey, String requestHash, PortabilityRequest request,
            Instant now, Instant decideAt) {
        PortabilityOperation operation = new PortabilityOperation(idempotencyKey, requestHash, request, now);
        operation.status = OperationStatus.PENDENTE;
        operation.decideAt = decideAt;
        return operation;
    }

    static PortabilityOperation rejected(String idempotencyKey, String requestHash, PortabilityRequest request,
            Instant now, String reason) {
        PortabilityOperation operation = new PortabilityOperation(idempotencyKey, requestHash, request, now);
        operation.status = OperationStatus.REJEITADA;
        operation.rejectionReason = bounded(reason);
        operation.decidedAt = now;
        return operation;
    }

    void confirm(Instant now) {
        requirePending();
        status = OperationStatus.CONFIRMADA;
        decideAt = null;
        decidedAt = now;
    }

    void reject(String reason, Instant now) {
        requirePending();
        status = OperationStatus.REJEITADA;
        rejectionReason = bounded(reason);
        decideAt = null;
        decidedAt = now;
    }

    /** The reason fits its column (varchar(1000)); a longer one is cut and marked with "...". */
    static String bounded(String reason) {
        return reason.length() <= MAX_REJECTION_REASON ? reason
                : reason.substring(0, MAX_REJECTION_REASON - 3) + "...";
    }

    private void requirePending() {
        if (status != OperationStatus.PENDENTE) {
            throw new IllegalStateException("Operation " + protocol + " is already " + status);
        }
    }

    public UUID getProtocol() {
        return protocol;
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

    public ReceivingAccount getReceivingAccount() {
        return receivingAccount;
    }

    public OperationStatus getStatus() {
        return status;
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    public Instant getDecideAt() {
        return decideAt;
    }
}
