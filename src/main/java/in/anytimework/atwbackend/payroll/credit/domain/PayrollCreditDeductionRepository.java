package in.anytimework.atwbackend.payroll.credit.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PayrollCreditDeductionRepository extends JpaRepository<PayrollCreditDeduction, UUID> {

    /**
     * Every breakdown line across a batch of credits - the earning calendar's one-month-at-a-time read (one
     * query instead of one per day), and the single-credit admin detail view (a one-element batch).
     */
    List<PayrollCreditDeduction> findByPayrollCreditIdIn(Collection<UUID> payrollCreditIds);

    /**
     * Whether a deduction already has a line on a credit dated {@code creditDate} (a recurring one is charged once a
     * day). A FORFEITED credit doesn't count: it is never paid, so a later credit that day may still take the charge
     * (step 1f review). A same-day credit saved before the forfeit isn't charged again (rare: two assignments at one
     * company on the same day). A correction credit never takes a deduction (plan §18 AS), so it adds no line here.
     */
    @Query("select count(l) > 0 from PayrollCreditDeduction l, PayrollCredit c "
            + "where l.payrollCreditId = c.id and l.workerDeductionId = :deductionId and c.creditDate = :creditDate "
            + "and c.status <> in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus.FORFEITED")
    boolean existsRecurringOn(@Param("deductionId") UUID deductionId, @Param("creditDate") LocalDate creditDate);

    /**
     * What each of {@code deductionIds} has taken so far: the sum of its lines on credits that aren't FORFEITED (a
     * forfeited credit is never paid, so it recovered nothing). A deduction with no such line is left out (it has taken
     * nothing). This is the only record of what a deduction has taken (plan §18 AX): a one-time deduction is carried
     * forward until it reaches the amount.
     */
    @Query("select l.workerDeductionId as deductionId, sum(l.amount) as taken "
            + "from PayrollCreditDeduction l, PayrollCredit c "
            + "where l.payrollCreditId = c.id and l.workerDeductionId in :deductionIds "
            + "and c.status <> in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus.FORFEITED "
            + "group by l.workerDeductionId")
    List<DeductionTaken> sumTakenByDeduction(@Param("deductionIds") Collection<UUID> deductionIds);

    /** One deduction's total so far ({@link #sumTakenByDeduction}). */
    /**
     * What each worker deduction took from a company's payable credits (PENDING and RELEASED) of one payroll month (the
     * 1st of the month), summed by the database per (worker, deduction), with the first work date it was taken on: the
     * deduction rows of month-end rounding (step 2c, plan §18 AZ-10). Found through
     * {@code idx_payroll_credit_payroll_month_company}.
     */
    @Query("select c.workerId as workerId, l.workerDeductionId as deductionId, sum(l.amount) as amount, "
            + "min(c.creditDate) as firstCreditDate "
            + "from PayrollCreditDeduction l, PayrollCredit c where l.payrollCreditId = c.id "
            + "and c.companyId = :companyId and c.payrollMonth = :payrollMonth "
            + "and c.status in (in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus.PENDING, "
            + "in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus.RELEASED) "
            + "group by c.workerId, l.workerDeductionId")
    List<WorkerDeductionTotal> sumPayableByWorkerAndDeduction(@Param("companyId") UUID companyId,
                                                              @Param("payrollMonth") LocalDate payrollMonth);

    /** One worker deduction's month total ({@link #sumPayableByWorkerAndDeduction}). */
    interface WorkerDeductionTotal {

        UUID getWorkerId();

        UUID getDeductionId();

        BigDecimal getAmount();

        LocalDate getFirstCreditDate();
    }

    interface DeductionTaken {

        UUID getDeductionId();

        BigDecimal getTaken();
    }
}
