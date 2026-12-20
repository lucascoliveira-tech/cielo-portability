package dev.challenge.portability.domain;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Installment selected by an operation, with a snapshot taken from the Central schedule at request time. */
@Entity
@Table(name = "operation_installments")
public class OperationInstallment {

    @Id
    private UUID id;

    private UUID operationId;

    private String installmentId;

    private String agreementId;

    private BigDecimal amount;

    private LocalDate deductionDate;

    private String originalCreditor;

    @Embedded
    @AttributeOverride(name = "bank", column = @Column(name = "original_bank"))
    @AttributeOverride(name = "branch", column = @Column(name = "original_branch"))
    @AttributeOverride(name = "account", column = @Column(name = "original_account_number"))
    private ReceivingAccount originalAccount;

    /** True while the operation is REQUESTED or PENDING; a unique partial index allows one active row per installment. */
    private boolean active;

    protected OperationInstallment() {
    }

    public OperationInstallment(UUID operationId, ScheduledInstallment snapshot) {
        this.id = UUID.randomUUID();
        this.operationId = operationId;
        this.installmentId = snapshot.installmentId();
        this.agreementId = snapshot.agreementId();
        this.amount = snapshot.amount();
        this.deductionDate = snapshot.deductionDate();
        this.originalCreditor = snapshot.creditor();
        this.originalAccount = snapshot.receivingAccount();
        this.active = true;
    }

    public UUID getOperationId() {
        return operationId;
    }

    public String getInstallmentId() {
        return installmentId;
    }

    public String getAgreementId() {
        return agreementId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public LocalDate getDeductionDate() {
        return deductionDate;
    }

    public String getOriginalCreditor() {
        return originalCreditor;
    }

    public ReceivingAccount getOriginalAccount() {
        return originalAccount;
    }

    public boolean isActive() {
        return active;
    }
}
