package in.anytimework.atwbackend.payroll.credit.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PayrollRunningTotalRepository extends JpaRepository<PayrollRunningTotal, UUID> {

    /**
     * Creates the row at zero if it doesn't exist yet. Two transactions racing here both succeed: the loser's insert
     * does nothing ({@code ON CONFLICT DO NOTHING}) and it then waits on the winner's row lock in {@link #lockAll}.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "INSERT INTO payroll_running_total (id, worker_id, period_month, statutory_component_id, base_used, "
            + "amount_used, created_at, updated_at, created_by, version) "
            + "VALUES (gen_random_uuid(), :workerId, :periodMonth, :componentId, 0, 0, now(), now(), 'system', 0) "
            + "ON CONFLICT (worker_id, period_month, statutory_component_id) DO NOTHING", nativeQuery = true)
    int insertIfMissing(@Param("workerId") UUID workerId, @Param("periodMonth") LocalDate periodMonth,
                        @Param("componentId") UUID componentId);

    /**
     * The worker's rows for the month, locked until the transaction ends ({@code FOR UPDATE}), always in the same
     * order (statutory row id) so two transactions locking several rows can't deadlock each other.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from PayrollRunningTotal t where t.workerId = :workerId and t.periodMonth = :periodMonth "
            + "and t.statutoryComponentId in :componentIds order by t.statutoryComponentId")
    List<PayrollRunningTotal> lockAll(@Param("workerId") UUID workerId, @Param("periodMonth") LocalDate periodMonth,
                                      @Param("componentIds") Collection<UUID> componentIds);

    /** The same rows without a lock: an unpaid-trial (HELD) credit only reads the totals (plan §18 N). */
    List<PayrollRunningTotal> findByWorkerIdAndPeriodMonthAndStatutoryComponentIdIn(UUID workerId, LocalDate periodMonth,
                                                                                   Collection<UUID> componentIds);
}
