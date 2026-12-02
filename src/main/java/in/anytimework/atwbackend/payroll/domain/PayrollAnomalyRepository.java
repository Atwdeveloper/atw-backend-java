package in.anytimework.atwbackend.payroll.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface PayrollAnomalyRepository extends JpaRepository<PayrollAnomaly, UUID>, JpaSpecificationExecutor<PayrollAnomaly> {

    /** The de-duplication check {@code PayrollCreditService} runs before raising a worker-level {@code MISSING_UAN}/{@code MISSING_ESIC} anomaly again - see {@link PayrollAnomaly}'s own Javadoc on why those two never carry a {@code payrollCreditId}. */
    boolean existsByWorkerIdAndAnomalyTypeAndResolvedFalse(UUID workerId, PayrollAnomalyType anomalyType);

    /** Locked read-then-write for {@code PayrollAnomalyService.resolve} - same reasoning as every other {@code findByIdForUpdate} in this codebase. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from PayrollAnomaly a where a.id = :id")
    Optional<PayrollAnomaly> findByIdForUpdate(@Param("id") UUID id);
}
