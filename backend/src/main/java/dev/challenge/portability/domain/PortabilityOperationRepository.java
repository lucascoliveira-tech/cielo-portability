package dev.challenge.portability.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PortabilityOperationRepository extends JpaRepository<PortabilityOperation, UUID> {

    Optional<PortabilityOperation> findByIdempotencyKey(String idempotencyKey);

    List<PortabilityOperation> findTop100ByOrderByCreatedAtDescIdAsc();

    List<PortabilityOperation> findTop100ByBeneficiaryIdOrderByCreatedAtDescIdAsc(String beneficiaryId);

    /**
     * Locks due active operations that nobody holds (or whose claim expired). SKIP LOCKED lets concurrent schedulers,
     * including other instances, claim disjoint sets.
     */
    @Query(value = """
            select * from portability_operations
            where status in ('REQUESTED', 'PENDING')
              and next_attempt_at <= :now
              and (claimed_until is null or claimed_until < :now)
            order by next_attempt_at
            limit :limit
            for update skip locked""", nativeQuery = true)
    List<PortabilityOperation> lockDueUnclaimed(Instant now, int limit);
}
