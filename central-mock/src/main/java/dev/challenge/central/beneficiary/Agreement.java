package dev.challenge.central.beneficiary;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "agreements")
public class Agreement {

    @Id
    private String id;

    private String beneficiaryId;

    protected Agreement() {
    }

    public String getId() {
        return id;
    }

    public String getBeneficiaryId() {
        return beneficiaryId;
    }
}
