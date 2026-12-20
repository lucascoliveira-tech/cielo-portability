package dev.challenge.central.beneficiary;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface InstallmentRepository extends JpaRepository<Installment, String> {

    @Query("""
            select i from Installment i join fetch i.agreement a
            where a.beneficiaryId = :beneficiaryId and a.id in :agreementIds
            order by i.deductionDate, i.id""")
    List<Installment> findSchedule(String beneficiaryId, Collection<String> agreementIds);

    /** Row locks in id order serialize concurrent reservations of the same installments without deadlocks. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Installment i where i.id in :ids order by i.id")
    List<Installment> lockAllById(Collection<String> ids);

    List<Installment> findByReservedBy(UUID protocol);
}
