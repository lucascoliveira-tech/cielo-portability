package dev.challenge.central.beneficiary;

import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "installments")
public class Installment {

    @Id
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "agreement_id")
    private Agreement agreement;

    private BigDecimal amount;

    private LocalDate deductionDate;

    @Enumerated(EnumType.STRING)
    private InstallmentStatus status;

    private String creditor;

    @Embedded
    private ReceivingAccount receivingAccount;

    /** Protocol of the active operation holding this installment, or null. */
    private UUID reservedBy;

    protected Installment() {
    }

    /** Returns why this installment cannot join a portability for the beneficiary, or null if it is eligible. */
    public String ineligibilityReason(String beneficiaryId, boolean agreementAuthorized, LocalDate today) {
        if (!agreement.getBeneficiaryId().equals(beneficiaryId)) {
            return "Parcela " + id + " nao pertence ao beneficiario.";
        }
        if (!agreementAuthorized) {
            return "Parcela " + id + " pertence a convenio sem autorizacao do beneficiario.";
        }
        if (status != InstallmentStatus.ABERTA || !deductionDate.isAfter(today)) {
            return "Parcela " + id + " nao esta aberta com desconto futuro.";
        }
        if (reservedBy != null) {
            return "Parcela " + id + " ja participa de outra operacao ativa.";
        }
        return null;
    }

    public void reserve(UUID protocol) {
        this.reservedBy = protocol;
    }

    public void release() {
        this.reservedBy = null;
    }

    /** Applied only when the Central confirms the operation. */
    public void transferTo(String newCreditor, ReceivingAccount newAccount) {
        this.creditor = newCreditor;
        this.receivingAccount = newAccount;
        this.reservedBy = null;
    }

    public String getId() {
        return id;
    }

    public Agreement getAgreement() {
        return agreement;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public LocalDate getDeductionDate() {
        return deductionDate;
    }

    /** ABERTA, DESCONTADA, or EM_PORTABILIDADE while held by an active operation. */
    public String getDisplayStatus() {
        return reservedBy != null ? "EM_PORTABILIDADE" : status.name();
    }

    public String getCreditor() {
        return creditor;
    }

    public ReceivingAccount getReceivingAccount() {
        return receivingAccount;
    }

    public UUID getReservedBy() {
        return reservedBy;
    }
}
