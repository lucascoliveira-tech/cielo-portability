package dev.challenge.portability.domain;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PortabilityOperationRepository extends JpaRepository<PortabilityOperation, UUID> {

    Optional<PortabilityOperation> findByIdempotencyKey(String idempotencyKey);
}
