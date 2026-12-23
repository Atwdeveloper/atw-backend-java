package in.anytimework.atwbackend.payroll.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WorkerDeductionRepository extends JpaRepository<WorkerDeduction, UUID>, JpaSpecificationExecutor<WorkerDeduction> {

    /** Locked single-row read for {@code DeductionService.approve/reject} - serializes concurrent decisions on the same row, same reasoning as every other {@code findByIdForUpdate} in this codebase. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from WorkerDeduction d where d.id = :id")
    Optional<WorkerDeduction> findByIdForUpdate(@Param("id") UUID id);

    /**
     * The exact set {@code DeductionLookupServiceImpl.activeDeductionsFor} needs for one worker+company:
     * every RECURRING row (read fresh every eligible day, regardless of {@code appliedAt}) plus every
     * ONE_TIME row not yet consumed ({@code appliedAt IS NULL}) - both restricted to an {@code
     * approvalStatus} the caller considers usable (an unapproved deduction must never silently
     * reduce anyone's pay - see that interface's own Javadoc).
     */
    @Query("""
            select d from WorkerDeduction d
            where d.workerId = :workerId and d.companyId = :companyId
              and d.approvalStatus in :approvalStatuses
              and (d.recurring = true or d.appliedAt is null)
            """)
    List<WorkerDeduction> findActiveForCredit(@Param("workerId") UUID workerId, @Param("companyId") UUID companyId,
                                              @Param("approvalStatuses") Collection<DeductionApprovalStatus> approvalStatuses);

    /**
     * Uses up a ONE_TIME deduction if nothing has yet: 1 when this call took it, 0 when it was already used (or is
     * recurring). A plain conditional UPDATE, so a second transaction waits on the row and then finds it used.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "UPDATE worker_deduction SET applied_at = :at, updated_at = :at, version = version + 1 "
            + "WHERE id = :id AND recurring = FALSE AND applied_at IS NULL", nativeQuery = true)
    int claimOneTime(@Param("id") UUID id, @Param("at") Instant at);
}
