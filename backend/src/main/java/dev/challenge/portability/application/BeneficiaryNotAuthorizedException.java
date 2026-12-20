package dev.challenge.portability.application;

public class BeneficiaryNotAuthorizedException extends RuntimeException {

    public BeneficiaryNotAuthorizedException(String beneficiaryId) {
        super("Beneficiary " + beneficiaryId + " has not authorized access (opt-in) to the schedule.");
    }
}
