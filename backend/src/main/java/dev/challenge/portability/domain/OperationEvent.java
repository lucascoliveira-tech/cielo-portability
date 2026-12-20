package dev.challenge.portability.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Append-only audit entry. It has no setters, is only ever inserted, and the database rejects updates, deletes and
 * truncation (V4 triggers).
 */
@Entity
@Table(name = "operation_events")
public class OperationEvent {

    @Id
    private UUID id;

    /** Assigned by the database; defines chronological order. */
    @Column(insertable = false, updatable = false)
    private Long sequenceNumber;

    private UUID operationId;

    @Enumerated(EnumType.STRING)
    private OperationEventType type;

    @Enumerated(EnumType.STRING)
    private OperationStatus previousStatus;

    @Enumerated(EnumType.STRING)
    private OperationStatus currentStatus;

    /** Safe details only: never secrets, signatures or full payloads. */
    private String details;

    private Instant createdAt;

    protected OperationEvent() {
    }

    public OperationEvent(UUID operationId, OperationEventType type, OperationStatus previousStatus,
            OperationStatus currentStatus, String details, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.operationId = operationId;
        this.type = type;
        this.previousStatus = previousStatus;
        this.currentStatus = currentStatus;
        this.details = AuditDetails.sanitize(details);
        this.createdAt = createdAt;
    }

    public Long getSequenceNumber() {
        return sequenceNumber;
    }

    public UUID getOperationId() {
        return operationId;
    }

    public OperationEventType getType() {
        return type;
    }

    public OperationStatus getPreviousStatus() {
        return previousStatus;
    }

    public OperationStatus getCurrentStatus() {
        return currentStatus;
    }

    public String getDetails() {
        return details;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
