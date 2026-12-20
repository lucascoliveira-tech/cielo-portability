package dev.challenge.portability.domain;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface AuthorizationRepository extends JpaRepository<Authorization, UUID> {

    Optional<Authorization> findByBeneficiaryIdAndAgreementId(String beneficiaryId, String agreementId);

    @Query("select a.agreementId from Authorization a where a.beneficiaryId = :beneficiaryId")
    Set<String> findAgreementIdsByBeneficiaryId(String beneficiaryId);
}
