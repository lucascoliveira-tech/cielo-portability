package dev.challenge.portability.application;

import java.util.List;

public class InstallmentNotEligibleException extends RuntimeException {

    private final List<String> reasons;

    public InstallmentNotEligibleException(List<String> reasons) {
        super("One or more selected installments are not eligible.");
        this.reasons = List.copyOf(reasons);
    }

    public List<String> getReasons() {
        return reasons;
    }
}
