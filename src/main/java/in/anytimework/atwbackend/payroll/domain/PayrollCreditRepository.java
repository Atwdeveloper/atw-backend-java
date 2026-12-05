package in.anytimework.atwbackend.payroll.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PayrollCreditRepository extends JpaRepository<PayrollCredit, UUID>, JpaSpecificationExecutor<PayrollCredit> {

    /** The sweep's own idempotency check - see {@code PayrollCreditService}'s own Javadoc: "a credit for that (vacancyApplicationId, date, creditType) already exists -&gt; skip it". */
    boolean existsByVacancyApplicationIdAndCreditDateAndCreditType(UUID vacancyApplicationId, LocalDate creditDate, CreditType creditType);

    /** Resume point for the sweep's forward walk over one assignment - empty for an assignment with no credits recorded at all yet (mirrors {@code AttendanceRepository#findLatestAttendanceDate}'s identical "resume from the gap" reasoning). */
    @Query("select max(c.creditDate) from PayrollCredit c where c.vacancyApplicationId = :vacancyApplicationId")
    Optional<LocalDate> findLatestCreditDate(@Param("vacancyApplicationId") UUID vacancyApplicationId);

    /**
     * The RUNNING MONTHLY CAP query (Sec 3.2/3.3): total employee-PF ALREADY applied for this worker across
     * EVERY credit, at ANY company ("caps are applied at worker level across all companies"), within
     * {@code [from, to]} (a calendar month's own first/last day). A DB-side aggregate - never loads every
     * row into Java - mirroring {@code AttendanceRepository#sumPresentWorkedMinutes}'s identical
     * native-aggregate-query precedent so this scales with a worker's credit history rather than memory.
     * {@code NULL} (an OVERTIME credit's own {@code employee_pf}) is excluded from the sum automatically by
     * plain SQL semantics - no extra filter needed.
     *
     * <p><strong>Excludes {@code HELD}/{@code FORFEITED} credits</strong> - a held credit's PF has not
     * actually been deducted from anyone yet (its trial outcome is still pending), and a forfeited one
     * never will be; counting either toward this cap would wrongly reserve headroom against money that may
     * never move, understating what OTHER, unrelated credits this worker/month are allowed to deduct. See
     * {@link PayrollCreditStatus#HELD}'s own Javadoc.</p>
     */
    @Query(value = "SELECT COALESCE(SUM(employee_pf), 0) FROM payroll_credit "
            + "WHERE worker_id = :workerId AND credit_date BETWEEN :from AND :to AND status NOT IN ('HELD', 'FORFEITED')",
            nativeQuery = true)
    BigDecimal sumEmployeePf(@Param("workerId") UUID workerId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    /** Every currently-{@code HELD} credit for one assignment - lets {@code PayrollCreditService#releaseHeldCredits}/{@code #forfeitHeldCredits} resolve them once the trial's outcome becomes known (see {@link PayrollCreditStatus#HELD}'s own Javadoc). */
    List<PayrollCredit> findByVacancyApplicationIdAndStatus(UUID vacancyApplicationId, PayrollCreditStatus status);

    /**
     * Acquires a Postgres transaction-scoped advisory lock ({@code pg_advisory_xact_lock}) keyed on
     * {@code key} - serializes concurrent {@code ingestWorkingDay} calls for the SAME (worker, month) around
     * the Sec 3.2/3.3 running PF cap's read-then-write window (see
     * {@code PayrollCreditService#capEmployeePf}'s own Javadoc). Without this, two concurrent credits for
     * the same worker/month - e.g. two overlapping sweep runs, or a worker with simultaneous assignments at
     * different companies - could both read the same {@link #sumEmployeePf} total and both under-cap
     * against it, letting the combined employee PF deducted this month exceed the legal cap. No single
     * entity row exists for "this worker's this month" to take a pessimistic {@code findByIdForUpdate} lock
     * on instead, hence a value-keyed advisory lock rather than a row lock. Blocks until free; released
     * automatically at COMMIT or ROLLBACK, never needs or allows an explicit unlock.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(:key)", nativeQuery = true)
    void acquireEmployeePfCapLock(@Param("key") long key);

    /** Backs the earning calendar / month-close sweep - every credit for one worker across a date range, oldest first. */
    List<PayrollCredit> findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(UUID workerId, LocalDate from, LocalDate to);

    /** Backs the salary sheet / ECR-ESIC file / month-close sweep - every credit for one company across a date range. */
    List<PayrollCredit> findByCompanyIdAndCreditDateBetweenOrderByCreditDateAsc(UUID companyId, LocalDate from, LocalDate to);

    /** The exact set {@code PayrollMonthCloseService.closeEarnings} advances for one company+month - only still-{@code OPEN} credits. */
    List<PayrollCredit> findByCompanyIdAndCreditDateBetweenAndStatus(UUID companyId, LocalDate from, LocalDate to, PayrollCreditStatus status);

    /** The exact set {@code PayrollMonthCloseService.closeFully} advances - "remaining items system-approved at billing" (Sec 9.2) means anything not already {@code PENDING_WALLET_CREDIT}, i.e. both {@code OPEN} (never even earnings-closed) and {@code EARNINGS_CLOSED}. */
    List<PayrollCredit> findByCompanyIdAndCreditDateBetweenAndStatusIn(UUID companyId, LocalDate from, LocalDate to, Collection<PayrollCreditStatus> statuses);
}
