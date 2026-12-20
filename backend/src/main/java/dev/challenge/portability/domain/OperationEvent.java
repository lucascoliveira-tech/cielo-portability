package dev.challenge.portability.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Append-only audit entry. It has no setters and is only ever inserted. */
@Entity
@Table(name = "operation_events")
public class OperationEvent {

    @Id
    private UUID id;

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
        this.details = details;
        this.createdAt = createdAt;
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
