package dev.challenge.portability.application;

import dev.challenge.portability.domain.OperationEvent;
import dev.challenge.portability.domain.OperationEventRepository;
import dev.challenge.portability.domain.OperationInstallment;
import dev.challenge.portability.domain.OperationInstallmentRepository;
import dev.challenge.portability.domain.PortabilityOperation;
import dev.challenge.portability.domain.PortabilityOperationRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Read side for operations and their audit history. */
@Service
public class OperationQueries {

    private final PortabilityOperationRepository operations;
    private final OperationInstallmentRepository installments;
    private final OperationEventRepository events;

    public OperationQueries(PortabilityOperationRepository operations, OperationInstallmentRepository installments,
            OperationEventRepository events) {
        this.operations = operations;
        this.installments = installments;
        this.events = events;
    }

    /** The 100 most recent operations, optionally for one beneficiary, with their installments (two queries). */
    public List<OperationView> recent(String beneficiaryId) {
        List<PortabilityOperation> found = beneficiaryId == null
                ? operations.findTop100ByOrderByCreatedAtDescIdAsc()
                : operations.findTop100ByBeneficiaryIdOrderByCreatedAtDescIdAsc(beneficiaryId);
        Map<UUID, List<OperationInstallment>> byOperation = installments
                .findByOperationIdInOrderByInstallmentId(found.stream().map(PortabilityOperation::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(OperationInstallment::getOperationId));
        return found.stream()
                .map(operation -> new OperationView(operation, byOperation.getOrDefault(operation.getId(), List.of())))
                .toList();
    }

    public OperationView get(UUID id) {
        PortabilityOperation operation = operations.findById(id).orElseThrow(() -> new OperationNotFoundException(id));
        return new OperationView(operation, installments.findByOperationIdOrderByInstallmentId(id));
    }

    /** Audit events in the order they were written. */
    public List<OperationEvent> events(UUID id) {
        if (!operations.existsById(id)) {
            throw new OperationNotFoundException(id);
        }
        return events.findByOperationIdOrderBySequenceNumberAsc(id);
    }
}
