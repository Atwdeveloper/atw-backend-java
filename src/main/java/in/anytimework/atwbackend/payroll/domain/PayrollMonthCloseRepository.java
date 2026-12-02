package in.anytimework.atwbackend.payroll.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

public interface PayrollMonthCloseRepository extends JpaRepository<PayrollMonthClose, UUID> {

    Optional<PayrollMonthClose> findByCompanyIdAndPeriodMonth(UUID companyId, LocalDate periodMonth);

    /** Locked read-then-write for {@code PayrollMonthCloseService.closeEarnings/closeFully} - serializes two concurrent close attempts for the same company+month, same reasoning as every other {@code findByIdForUpdate} in this codebase. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from PayrollMonthClose m where m.id = :id")
    Optional<PayrollMonthClose> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Acquires a Postgres transaction-scoped advisory lock ({@code pg_advisory_xact_lock}) keyed on
     * {@code key} - serializes two concurrent FIRST-ever {@code lockedFindOrCreate} calls for the SAME
     * (company, month) so they cannot both miss the initial {@link #findByCompanyIdAndPeriodMonth} lookup
     * and both attempt to insert (see {@code PayrollMonthCloseService.lockedFindOrCreate}'s own Javadoc).
     * Blocks until free; released automatically at COMMIT or ROLLBACK, never needs or allows an explicit
     * unlock.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(:key)", nativeQuery = true)
    void acquireMonthCloseLock(@Param("key") long key);
}
