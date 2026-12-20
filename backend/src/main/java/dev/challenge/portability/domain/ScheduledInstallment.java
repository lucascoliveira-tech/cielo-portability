package dev.challenge.portability.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/** A future deduction as reported by the Central, which owns the authoritative schedule. */
public record ScheduledInstallment(String installmentId, String agreementId, BigDecimal amount,
        LocalDate deductionDate, String status, String creditor, ReceivingAccount receivingAccount) {

    public static final String OPEN = "ABERTA";

    /** Open installments with a future deduction date. Active local operations are checked when one is submitted. */
    public boolean isEligibleOn(LocalDate today) {
        return OPEN.equals(status) && deductionDate.isAfter(today);
    }
}
