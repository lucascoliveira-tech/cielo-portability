package dev.challenge.central.beneficiary;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "authorizations")
public class Authorization {

    @Id
    private UUID id;

    private String beneficiaryId;

    private String agreementId;

    private Instant createdAt;

    protected Authorization() {
    }

    Authorization(String beneficiaryId, String agreementId, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.beneficiaryId = beneficiaryId;
        this.agreementId = agreementId;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }
}
