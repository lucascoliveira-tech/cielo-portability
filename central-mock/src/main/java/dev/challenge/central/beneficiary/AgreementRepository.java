package dev.challenge.central.beneficiary;

import org.springframework.data.jpa.repository.JpaRepository;

interface AgreementRepository extends JpaRepository<Agreement, String> {

    boolean existsByIdAndBeneficiaryId(String id, String beneficiaryId);
}
