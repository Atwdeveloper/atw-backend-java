package in.anytimework.atwbackend.payroll.credit.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PayrollCreditRepository extends JpaRepository<PayrollCredit, UUID>, JpaSpecificationExecutor<PayrollCredit> {

    /** The credit types an assignment already has on a day (the sweep never makes the same type twice). */
    @Query("select c.creditType from PayrollCredit c where c.vacancyApplicationId = :vacancyApplicationId "
            + "and c.creditDate = :creditDate")
    List<CreditType> findCreditTypes(@Param("vacancyApplicationId") UUID vacancyApplicationId,
                                     @Param("creditDate") LocalDate creditDate);

    /**
     * Whether an assignment has any credit on a day, of any type and in any status: such a day is credited and its
     * attendance is locked (plan §18 AJ-16). Uses {@code uq_payroll_credit_app_date_type}.
     */
    boolean existsByVacancyApplicationIdAndCreditDate(UUID vacancyApplicationId, LocalDate creditDate);

    /**
     * The credited days of some assignments between two dates (both included), one row per (assignment, date) however
     * many credits the day has: any type, any status. Uses {@code uq_payroll_credit_app_date_type}.
     */
    @Query("select distinct new in.anytimework.atwbackend.payroll.credit.domain.CreditedDay(c.vacancyApplicationId, "
            + "c.creditDate) from PayrollCredit c where c.vacancyApplicationId in :vacancyApplicationIds "
            + "and c.creditDate between :from and :to")
    List<CreditedDay> findCreditedDays(@Param("vacancyApplicationIds") Collection<UUID> vacancyApplicationIds,
                                       @Param("from") LocalDate from, @Param("to") LocalDate to);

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

    /**
     * A worker's credits across a range of work dates, oldest first (the earning calendar, which goes by the day
     * worked, not by the month a credit is paid in).
     */
    List<PayrollCredit> findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(UUID workerId, LocalDate from, LocalDate to);

    /**
     * The credits of one payroll month (the 1st of the month) in one status that {@code
     * PayrollMonthCloseService.closeEarnings} advances (OPEN). A late credit paid in this month is one of them, a
     * credit of a day of this month that is paid in a later month isn't (plan §18 AJ-17). Uses
     * {@code idx_payroll_credit_company_payroll_month}.
     */
    List<PayrollCredit> findByCompanyIdAndPayrollMonthAndStatus(UUID companyId, LocalDate payrollMonth,
                                                                PayrollCreditStatus status);

    /**
     * The credits of one payroll month (the 1st of the month) in these statuses that {@code
     * PayrollMonthCloseService.closeFully} advances (OPEN and EARNINGS_CLOSED). Uses
     * {@code idx_payroll_credit_company_payroll_month}.
     */
    List<PayrollCredit> findByCompanyIdAndPayrollMonthAndStatusIn(UUID companyId, LocalDate payrollMonth,
                                                                  Collection<PayrollCreditStatus> statuses);

    /**
     * A worker's credits of one payroll month (the 1st of the month) in some statuses, oldest work date first (the pay
     * slip reads only the payable ones: OPEN, EARNINGS_CLOSED and PENDING_WALLET_CREDIT). Uses
     * {@code idx_payroll_credit_worker_payroll_month}.
     */
    List<PayrollCredit> findByWorkerIdAndPayrollMonthAndStatusInOrderByCreditDateAsc(
            UUID workerId, LocalDate payrollMonth, Collection<PayrollCreditStatus> statuses);

    /**
     * The Pay Structure versions a company's credits of one payroll month (the 1st of the month) in these statuses used
     * (the salary sheet names each component as the newest of them has it).
     */
    @Query("select distinct c.payStructureVersionId from PayrollCredit c where c.companyId = :companyId "
            + "and c.payrollMonth = :payrollMonth and c.status in :statuses")
    List<UUID> findPayStructureVersionIds(@Param("companyId") UUID companyId,
                                          @Param("payrollMonth") LocalDate payrollMonth,
                                          @Param("statuses") Collection<PayrollCreditStatus> statuses);

    /**
     * Each worker's totals over a company's credits of one payroll month (the 1st of the month) in these statuses (the
     * salary sheet), summed by the database: one row per worker, whatever the number of credits. A late day paid in
     * this month counts here (plan §18 AJ-17). Uses {@code idx_payroll_credit_company_payroll_month}.
     */
    @Query("select c.workerId as workerId, count(distinct c.creditDate) as creditDays, sum(c.grossAmount) as gross, "
            + "sum(c.fundTotal) as fundTotal, sum(c.workerStatutoryTotal) as workerStatutory, "
            + "sum(c.companyStatutoryTotal) as companyStatutory, sum(c.totalDeductionsApplied) as deductions, "
            + "sum(c.netAmount) as net "
            + "from PayrollCredit c where c.companyId = :companyId and c.payrollMonth = :payrollMonth "
            + "and c.status in :statuses group by c.workerId")
    List<WorkerTotals> sumByWorker(@Param("companyId") UUID companyId, @Param("payrollMonth") LocalDate payrollMonth,
                                   @Param("statuses") Collection<PayrollCreditStatus> statuses);

    /**
     * One worker's summed credit totals ({@link #sumByWorker}); amounts are the exact 6-decimal sums.
     * Spring Data fills it from the query's column aliases.
     */
    interface WorkerTotals {

        UUID getWorkerId();

        /**
         * The number of distinct credit (work) dates (a worked week-off's two credits count as one day). A late day
         * paid in this month counts too, so it can be more than the days of the month.
         */
        Long getCreditDays();

        BigDecimal getGross();

        BigDecimal getFundTotal();

        BigDecimal getWorkerStatutory();

        BigDecimal getCompanyStatutory();

        BigDecimal getDeductions();

        BigDecimal getNet();
    }
}
