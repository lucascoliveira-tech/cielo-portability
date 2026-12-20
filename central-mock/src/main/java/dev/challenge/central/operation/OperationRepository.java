package dev.challenge.central.operation;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface OperationRepository extends JpaRepository<PortabilityOperation, UUID> {

    Optional<PortabilityOperation> findByIdempotencyKey(String idempotencyKey);

    /** Claims due pending operations; SKIP LOCKED lets concurrent processors work without deciding twice. */
    @Query(value = """
            select * from portability_operations
            where status = 'PENDENTE' and decide_at <= :now
            order by decide_at
            limit :limit
            for update skip locked""", nativeQuery = true)
    List<PortabilityOperation> lockDue(Instant now, int limit);
}
