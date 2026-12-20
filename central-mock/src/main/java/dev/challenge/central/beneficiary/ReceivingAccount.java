package dev.challenge.central.beneficiary;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

@Embeddable
public record ReceivingAccount(String bank, String branch, @Column(name = "account_number") String number) {
}
