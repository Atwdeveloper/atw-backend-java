package in.anytimework.atwbackend.payroll.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Optional;
import java.util.UUID;

/**
 * The company months' close rows, and the one (company, month) lock that a month close and the credits paid in that
 * month share (plan §18 AJ-17): a close takes it exclusively ({@link #lockMonthForClose}), each credit shared
 * ({@link #lockMonthForCredit}). So a credit never lands in a month while it is being closed: it waits for the close
 * and then sees the month's new state, and a close waits for the credits already being written into its month (a
 * release then releases the ones still Pending with the rest). An exit release (plan §18 AJ-21) takes the same shared
 * lock of each month its Pending credits are in. Postgres queues new shared requests behind a waiting exclusive one, so
 * a busy month can't starve its close.
 */
public interface PayrollMonthCloseRepository extends JpaRepository<PayrollMonthClose, UUID> {

    Optional<PayrollMonthClose> findByCompanyIdAndPeriodMonth(UUID companyId, LocalDate periodMonth);

    /**
     * A month's close id and state, read as plain values: never a stale entity the persistence context already holds,
     * so a read made after taking the month lock always sees the state committed before it. Empty when the month has
     * no close row (it is open).
     */
    @Query("select m.id as id, m.state as state from PayrollMonthClose m "
            + "where m.companyId = :companyId and m.periodMonth = :periodMonth")
    Optional<MonthCloseStatus> findStatusByCompanyIdAndPeriodMonth(@Param("companyId") UUID companyId,
                                                                   @Param("periodMonth") LocalDate periodMonth);

    /** Locked read-then-write for a month's release and full close - serializes two concurrent close attempts for the same company+month, same reasoning as every other {@code findByIdForUpdate} in this codebase. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from PayrollMonthClose m where m.id = :id")
    Optional<PayrollMonthClose> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Acquires a Postgres transaction-scoped advisory lock ({@code pg_advisory_xact_lock}) keyed on
     * {@code key}, exclusively - serializes two concurrent FIRST-ever {@code lockedFindOrCreate} calls for the SAME
     * (company, month) so they cannot both miss the initial {@link #findByCompanyIdAndPeriodMonth} lookup
     * and both attempt to insert (see {@code MonthReleaser.lockedFindOrCreate}'s own Javadoc), and waits
     * for every credit being written into the month ({@link #acquireMonthCloseLockShared}). Blocks until free;
     * released automatically at COMMIT or ROLLBACK, never needs or allows an explicit unlock. Use
     * {@link #lockMonthForClose}.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(:key)", nativeQuery = true)
    void acquireMonthCloseLock(@Param("key") long key);

    /**
     * The same advisory lock in shared mode ({@code pg_advisory_xact_lock_shared}): any number of credits (and exit
     * releases) hold it at once, a close waits for all of them, and they wait for a close. Released at COMMIT or
     * ROLLBACK; taking it again in the same transaction is fine. Use {@link #lockMonthForCredit}.
     */
    @Query(value = "SELECT pg_advisory_xact_lock_shared(:key)", nativeQuery = true)
    void acquireMonthCloseLockShared(@Param("key") long key);

    /** Locks the company's month for a close (exclusive), until the transaction ends. */
    default void lockMonthForClose(UUID companyId, YearMonth month) {
        acquireMonthCloseLock(monthLockKey(companyId, month));
    }

    /**
     * Locks the company's month for a credit counted in it (shared), until the transaction ends. The exit release takes
     * it too, for each month whose Pending credits it releases, so a month's release and an exit release never touch
     * the same credits at once.
     */
    default void lockMonthForCredit(UUID companyId, YearMonth month) {
        acquireMonthCloseLockShared(monthLockKey(companyId, month));
    }

    /**
     * How many companies' months of {@code periodMonth} (its 1st day) are released: EARNINGS_CLOSED or FULLY_CLOSED,
     * whoever released them (the overview's "released" count).
     */
    @Query("select count(m) from PayrollMonthClose m where m.periodMonth = :periodMonth "
            + "and m.state <> in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState.OPEN")
    long countReleasedInMonth(@Param("periodMonth") LocalDate periodMonth);

    /**
     * Combines the company's UUID with the calendar month into one lock key - bitwise-complemented to keep it apart
     * from the credit writer's per-assignment advisory locks ({@code PayrollCreditRepository#lockAssignment}, keyed on
     * the assignment id's bits). Advisory lock keys are one shared space, so a rare collision is possible; it only
     * makes one transaction wait for the other, never a wrong result. The close and the credits must compute the same
     * key, so it lives here, once.
     */
    static long monthLockKey(UUID companyId, YearMonth month) {
        long monthOrdinal = month.getYear() * 12L + month.getMonthValue();
        return ~(companyId.getMostSignificantBits() ^ companyId.getLeastSignificantBits() ^ monthOrdinal);
    }

    /** A month's close row as two plain values ({@link #findStatusByCompanyIdAndPeriodMonth}). */
    interface MonthCloseStatus {

        UUID getId();

        PayrollMonthCloseState getState();
    }
}
