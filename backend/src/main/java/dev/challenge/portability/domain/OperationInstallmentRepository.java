package dev.challenge.portability.domain;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface OperationInstallmentRepository extends JpaRepository<OperationInstallment, UUID> {

    List<OperationInstallment> findByOperationIdOrderByInstallmentId(UUID operationId);

    List<OperationInstallment> findByOperationIdInOrderByInstallmentId(Collection<UUID> operationIds);

    @Query("select i.installmentId from OperationInstallment i where i.active and i.installmentId in :installmentIds")
    Set<String> findActiveInstallmentIds(Collection<String> installmentIds);

    /** Frees the operation's installments for new operations once it is terminal. */
    @Modifying(flushAutomatically = true)
    @Query("update OperationInstallment i set i.active = false where i.operationId = :operationId and i.active")
    int releaseReservations(UUID operationId);
}
