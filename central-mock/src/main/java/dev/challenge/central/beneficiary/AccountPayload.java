package dev.challenge.central.beneficiary;

/** Wire format of a receiving account (contaRecebimento). */
public record AccountPayload(String banco, String agencia, String conta) {

    public static AccountPayload from(ReceivingAccount account) {
        return new AccountPayload(account.bank(), account.branch(), account.number());
    }

    public ReceivingAccount toReceivingAccount() {
        return new ReceivingAccount(banco, agencia, conta);
    }
}
