package in.anytimework.atwbackend.uniform.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface WorkerUniformEntitlementRepository extends JpaRepository<WorkerUniformEntitlement, UUID> {

    Optional<WorkerUniformEntitlement> findByWorkerId(UUID workerId);

    /**
     * Locked read for order placement/eligibility checks - see {@link WorkerUniformEntitlement}'s own
     * Javadoc for the concurrency reasoning. Does NOT protect the first-ever-row-insert race for a brand
     * new worker (nothing to lock yet); the {@code UNIQUE(worker_id)} constraint is the backstop for that
     * specific case, matching this codebase's already-accepted precedent for an identical,
     * vanishingly-rare gap (face-enrollment double-submit).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from WorkerUniformEntitlement e where e.workerId = :workerId")
    Optional<WorkerUniformEntitlement> findByWorkerIdForUpdate(@Param("workerId") UUID workerId);
}
