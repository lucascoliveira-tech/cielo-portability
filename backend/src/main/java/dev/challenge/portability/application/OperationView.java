package dev.challenge.portability.application;

import dev.challenge.portability.domain.OperationInstallment;
import dev.challenge.portability.domain.PortabilityOperation;
import java.util.List;

public record OperationView(PortabilityOperation operation, List<OperationInstallment> installments) {
}
