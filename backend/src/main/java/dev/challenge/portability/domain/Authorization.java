package dev.challenge.portability.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Beneficiary opt-in for one agreement, identified at the Central by an external authorization ID. */
@Entity
@Table(name = "authorizations")
public class Authorization {

    @Id
    private UUID id;

    private String beneficiaryId;

    private String agreementId;

    private String externalAuthorizationId;

    private Instant createdAt;

    protected Authorization() {
    }

    public Authorization(String beneficiaryId, String agreementId, String externalAuthorizationId, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.beneficiaryId = beneficiaryId;
        this.agreementId = agreementId;
        this.externalAuthorizationId = externalAuthorizationId;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public String getBeneficiaryId() {
        return beneficiaryId;
    }

    public String getAgreementId() {
        return agreementId;
    }

    public String getExternalAuthorizationId() {
        return externalAuthorizationId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
