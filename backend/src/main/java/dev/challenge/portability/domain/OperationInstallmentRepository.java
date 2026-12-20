package dev.challenge.portability.domain;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OperationInstallmentRepository extends JpaRepository<OperationInstallment, UUID> {

    List<OperationInstallment> findByOperationIdOrderByInstallmentId(UUID operationId);

    @Query("select i.installmentId from OperationInstallment i where i.active and i.installmentId in :installmentIds")
    Set<String> findActiveInstallmentIds(Collection<String> installmentIds);
}
