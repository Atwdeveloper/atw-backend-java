package in.anytimework.atwbackend.payroll.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface PayrollAnomalyRepository extends JpaRepository<PayrollAnomaly, UUID>, JpaSpecificationExecutor<PayrollAnomaly> {

    /**
     * Raises a worker-level anomaly (no credit: MISSING_UAN, MISSING_ESIC, MISSING_DOB) unless the same one is already
     * open for the worker; the partial unique index {@code uq_payroll_anomaly_open_worker_level} makes this safe when
     * two credits raise it at the same moment. 1 when it was added, 0 when it was already open.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "INSERT INTO payroll_anomaly (id, worker_id, company_id, payroll_credit_id, anomaly_type, detected_at, "
            + "details, resolved, created_at, updated_at, created_by, version) "
            + "VALUES (gen_random_uuid(), :workerId, :companyId, NULL, :anomalyType, :detectedAt, :details, FALSE, "
            + "now(), now(), 'system', 0) "
            + "ON CONFLICT (worker_id, anomaly_type) WHERE resolved = FALSE AND payroll_credit_id IS NULL DO NOTHING",
            nativeQuery = true)
    int raiseWorkerLevelOnce(@Param("workerId") UUID workerId, @Param("companyId") UUID companyId,
                             @Param("anomalyType") String anomalyType, @Param("detectedAt") Instant detectedAt,
                             @Param("details") String details);

    /** Locked read-then-write for {@code PayrollAnomalyService.resolve} - same reasoning as every other {@code findByIdForUpdate} in this codebase. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from PayrollAnomaly a where a.id = :id")
    Optional<PayrollAnomaly> findByIdForUpdate(@Param("id") UUID id);
}
