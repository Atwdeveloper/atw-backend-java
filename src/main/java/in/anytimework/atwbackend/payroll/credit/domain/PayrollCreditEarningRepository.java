package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PayrollCreditEarningRepository extends JpaRepository<PayrollCreditEarning, UUID> {

    /** The earning lines of a batch of credits (one query for a month's pay slip or a credit's detail). */
    List<PayrollCreditEarning> findByPayrollCreditIdIn(Collection<UUID> payrollCreditIds);

    /**
     * Each worker's earning lines over a company's credits of one payroll month (the 1st of the month) in these
     * statuses, summed by the database per (worker, component, section, destination): the salary sheet's earnings
     * breakdown (e.g. Basic, HRA, and a Bonus or EL paid into its fund), never one query per worker.
     */
    @Query("select c.workerId as workerId, e.payComponentId as payComponentId, e.section as section, "
            + "e.goesTo as goesTo, sum(e.amount) as amount "
            + "from PayrollCreditEarning e, PayrollCredit c where e.payrollCreditId = c.id "
            + "and c.companyId = :companyId and c.payrollMonth = :payrollMonth and c.status in :statuses "
            + "group by c.workerId, e.payComponentId, e.section, e.goesTo")
    List<WorkerComponentTotal> sumByWorkerAndComponent(@Param("companyId") UUID companyId,
                                                       @Param("payrollMonth") LocalDate payrollMonth,
                                                       @Param("statuses") Collection<PayrollCreditStatus> statuses);

    /**
     * Each worker's earning lines over a company's payable credits (PENDING and RELEASED) of one payroll month (the 1st
     * of the month), summed by the database per (worker, component, section, destination), with step 2b's month-end
     * adjustment lines (no component) summed per work month instead (the month of their credit's date): the rows of
     * month-end rounding (step 2c, plan §18 AZ-10), as the pay slip lists them. Found through
     * {@code idx_payroll_credit_payroll_month_company}.
     */
    @Query(value = """
            SELECT c.worker_id AS workerId, e.pay_component_id AS payComponentId, e.section AS section,
                   e.goes_to AS goesTo,
                   CASE WHEN e.pay_component_id IS NULL
                        THEN CAST(date_trunc('month', CAST(c.credit_date AS timestamp)) AS date) END AS workMonth,
                   CAST(SUM(e.amount) AS numeric(18, 6)) AS amount
            FROM payroll_credit_earning e
            JOIN payroll_credit c ON c.id = e.payroll_credit_id
            WHERE c.company_id = :companyId AND c.payroll_month = :payrollMonth
              AND c.status IN ('PENDING', 'RELEASED')
            GROUP BY c.worker_id, e.pay_component_id, e.section, e.goes_to,
                     CASE WHEN e.pay_component_id IS NULL
                          THEN CAST(date_trunc('month', CAST(c.credit_date AS timestamp)) AS date) END
            """, nativeQuery = true)
    List<MonthEndEarningTotal> sumPayableForMonthEnd(@Param("companyId") UUID companyId,
                                                     @Param("payrollMonth") LocalDate payrollMonth);

    /** One earnings row of month-end rounding ({@link #sumPayableForMonthEnd}). */
    interface MonthEndEarningTotal {

        UUID getWorkerId();

        /** Empty for step 2b's month-end adjustment. */
        UUID getPayComponentId();

        PaySection getSection();

        PayDestination getGoesTo();

        /** The 1st of the month an adjustment adjusts; empty for a component row. */
        LocalDate getWorkMonth();

        BigDecimal getAmount();
    }

    /** One worker's summed earning lines for one component and destination ({@link #sumByWorkerAndComponent}). */
    interface WorkerComponentTotal {

        UUID getWorkerId();

        /**
         * Empty only for a system line without a component: the month-end adjustment (step 2b), whose lines are
         * totalled together, per section and destination. A correction's arrears line always names its component (a
         * CHECK holds it), so its change is totalled with that component.
         */
        UUID getPayComponentId();

        PaySection getSection();

        PayDestination getGoesTo();

        BigDecimal getAmount();
    }
}
