package in.anytimework.atwbackend.payroll.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WorkerDeductionRepository extends JpaRepository<WorkerDeduction, UUID>, JpaSpecificationExecutor<WorkerDeduction> {

    /**
     * Locked single-row read for {@code DeductionService}'s decide and stop - serializes them with each other and with
     * a credit taking the deduction ({@link #findDueForCredit} locks the same rows).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from WorkerDeduction d where d.id = :id")
    Optional<WorkerDeduction> findByIdForUpdate(@Param("id") UUID id);

    /**
     * The deductions one credit of {@code vacancyApplicationId} dated {@code creditDate} may take, locked: usable
     * ({@code approvalStatuses}), not stopped, started on or before the date; a recurring one not ended before it, a
     * one-time one not fully recovered. Oldest first, so the walls cut them in a fixed order. {@code workerId} is a
     * second guard (the assignment already names one worker). The lock makes a stop, a decision or another credit wait
     * until this credit's transaction ends.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select d from WorkerDeduction d
            where d.vacancyApplicationId = :vacancyApplicationId and d.workerId = :workerId
              and d.approvalStatus in :approvalStatuses
              and d.stoppedAt is null
              and d.deductFrom <= :creditDate
              and ((d.recurring = true and (d.deductUntil is null or d.deductUntil >= :creditDate))
                   or (d.recurring = false and d.fullyRecoveredAt is null))
            order by d.createdAt, d.id
            """)
    List<WorkerDeduction> findDueForCredit(@Param("vacancyApplicationId") UUID vacancyApplicationId,
                                           @Param("workerId") UUID workerId, @Param("creditDate") LocalDate creditDate,
                                           @Param("approvalStatuses") Collection<DeductionApprovalStatus> approvalStatuses);

    /**
     * Marks a one-time deduction fully recovered. The caller holds its row lock ({@link #findDueForCredit}); 1 when
     * marked, 0 when it is recurring, stopped or already marked.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "UPDATE worker_deduction SET fully_recovered_at = :at, updated_at = :at, version = version + 1 "
            + "WHERE id = :id AND recurring = FALSE AND stopped_at IS NULL AND fully_recovered_at IS NULL",
            nativeQuery = true)
    int markFullyRecovered(@Param("id") UUID id, @Param("at") Instant at);

    /**
     * Clears "fully recovered" on the one-time deductions that have a line on any of {@code forfeitedCreditIds}: a
     * forfeited credit is never paid, so what it took no longer counts and the rest is owed again.
     *
     * @return how many deductions were reopened
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "UPDATE worker_deduction SET fully_recovered_at = NULL, updated_at = :at, version = version + 1 "
            + "WHERE fully_recovered_at IS NOT NULL AND id IN (SELECT l.worker_deduction_id "
            + "FROM payroll_credit_deduction l WHERE l.payroll_credit_id IN (:forfeitedCreditIds))", nativeQuery = true)
    int reopenRecoveredBy(@Param("forfeitedCreditIds") Collection<UUID> forfeitedCreditIds, @Param("at") Instant at);
}
