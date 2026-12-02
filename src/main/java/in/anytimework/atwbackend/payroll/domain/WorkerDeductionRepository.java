package in.anytimework.atwbackend.payroll.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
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
     * approvalStatus} the caller considers usable (an unapproved CUSTOM deduction must never silently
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
}
