package dev.challenge.portability.application;

import java.util.Collection;
import java.util.List;

public class InstallmentInActiveOperationException extends RuntimeException {

    private final List<String> installmentIds;

    public InstallmentInActiveOperationException(Collection<String> installmentIds) {
        super(installmentIds.isEmpty()
                ? "A selected installment is already part of another active operation."
                : "Installments already part of another active operation: " + String.join(", ", installmentIds) + ".");
        this.installmentIds = installmentIds.stream().sorted().toList();
    }

    public List<String> getInstallmentIds() {
        return installmentIds;
    }
}
