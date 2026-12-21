package in.anytimework.atwbackend.payroll.credit.domain;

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

    /** The credit types an assignment already has on a day (the sweep never makes the same type twice). */
    @Query("select c.creditType from PayrollCredit c where c.vacancyApplicationId = :vacancyApplicationId "
            + "and c.creditDate = :creditDate")
    List<CreditType> findCreditTypes(@Param("vacancyApplicationId") UUID vacancyApplicationId,
                                     @Param("creditDate") LocalDate creditDate);

    /** Where the sweep's walk over one assignment resumes; empty for an assignment with no credits yet. */
    @Query("select max(c.creditDate) from PayrollCredit c where c.vacancyApplicationId = :vacancyApplicationId")
    Optional<LocalDate> findLatestCreditDate(@Param("vacancyApplicationId") UUID vacancyApplicationId);

    /**
     * Serialises payroll writes for one assignment until the transaction ends ({@code pg_advisory_xact_lock}): two
     * sweeps (or two app instances) working on the same assignment wait for each other instead of racing on the same
     * day. Released automatically at commit or rollback. A key shared by two assignments only costs a wait.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(:key)", nativeQuery = true)
    void lockAssignment(@Param("key") long key);

    /** An assignment's credits in one status, oldest first (the sweep's release and forfeit). */
    List<PayrollCredit> findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(UUID vacancyApplicationId,
                                                                               PayrollCreditStatus status);

    /** Whether an assignment still has a credit in this status (the sweep settles an ended assignment only without HELD ones). */
    boolean existsByVacancyApplicationIdAndStatus(UUID vacancyApplicationId, PayrollCreditStatus status);

    /** A worker's credits across a date range, oldest first (earning calendar, pay slip). */
    List<PayrollCredit> findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(UUID workerId, LocalDate from, LocalDate to);

    /** A company's credits across a date range (month close). */
    List<PayrollCredit> findByCompanyIdAndCreditDateBetweenOrderByCreditDateAsc(UUID companyId, LocalDate from, LocalDate to);

    /** The OPEN credits {@code PayrollMonthCloseService.closeEarnings} advances. */
    List<PayrollCredit> findByCompanyIdAndCreditDateBetweenAndStatus(UUID companyId, LocalDate from, LocalDate to,
                                                                     PayrollCreditStatus status);

    /** The OPEN and EARNINGS_CLOSED credits {@code PayrollMonthCloseService.closeFully} advances. */
    List<PayrollCredit> findByCompanyIdAndCreditDateBetweenAndStatusIn(UUID companyId, LocalDate from, LocalDate to,
                                                                       Collection<PayrollCreditStatus> statuses);

    /**
     * A worker's credits in some statuses across a date range, oldest first (the pay slip reads only the payable ones:
     * OPEN, EARNINGS_CLOSED and PENDING_WALLET_CREDIT). Uses {@code idx_payroll_credit_worker_date}.
     */
    List<PayrollCredit> findByWorkerIdAndCreditDateBetweenAndStatusInOrderByCreditDateAsc(
            UUID workerId, LocalDate from, LocalDate to, Collection<PayrollCreditStatus> statuses);

    /**
     * The Pay Structure versions a company's credits in these statuses used across a date range (the salary sheet
     * names each component as the newest of them has it).
     */
    @Query("select distinct c.payStructureVersionId from PayrollCredit c where c.companyId = :companyId "
            + "and c.creditDate between :from and :to and c.status in :statuses")
    List<UUID> findPayStructureVersionIds(@Param("companyId") UUID companyId, @Param("from") LocalDate from,
                                          @Param("to") LocalDate to,
                                          @Param("statuses") Collection<PayrollCreditStatus> statuses);

    /**
     * Each worker's totals over a company's credits in these statuses across a date range (the salary sheet), summed by
     * the database: one row per worker, whatever the number of credits. Uses {@code idx_payroll_credit_company_date}.
     */
    @Query("select c.workerId as workerId, count(distinct c.creditDate) as creditDays, sum(c.grossAmount) as gross, "
            + "sum(c.fundTotal) as fundTotal, sum(c.workerStatutoryTotal) as workerStatutory, "
            + "sum(c.companyStatutoryTotal) as companyStatutory, sum(c.totalDeductionsApplied) as deductions, "
            + "sum(c.netAmount) as net "
            + "from PayrollCredit c where c.companyId = :companyId and c.creditDate between :from and :to "
            + "and c.status in :statuses group by c.workerId")
    List<WorkerTotals> sumByWorker(@Param("companyId") UUID companyId, @Param("from") LocalDate from,
                                   @Param("to") LocalDate to,
                                   @Param("statuses") Collection<PayrollCreditStatus> statuses);

    /**
     * One worker's summed credit totals ({@link #sumByWorker}); amounts are the exact 6-decimal sums.
     * Spring Data fills it from the query's column aliases.
     */
    interface WorkerTotals {

        UUID getWorkerId();

        /** The number of distinct credit dates (a worked week-off's two credits count as one day). */
        Long getCreditDays();

        BigDecimal getGross();

        BigDecimal getFundTotal();

        BigDecimal getWorkerStatutory();

        BigDecimal getCompanyStatutory();

        BigDecimal getDeductions();

        BigDecimal getNet();
    }
}
