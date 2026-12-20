package dev.challenge.portability.application;

public class AgreementNotFoundException extends RuntimeException {

    public AgreementNotFoundException(String beneficiaryId, String agreementId) {
        super("Agreement " + agreementId + " was not found for beneficiary " + beneficiaryId + ".");
    }
}
