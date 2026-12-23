package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PayrollCreditStatutoryRepository extends JpaRepository<PayrollCreditStatutory, UUID> {

    /** The statutory lines of a batch of credits (one query for a month's pay slip, a credit's detail or a release). */
    List<PayrollCreditStatutory> findByPayrollCreditIdIn(Collection<UUID> payrollCreditIds);

    /**
     * What an assignment's HELD credits of one payroll month (the 1st of the month) have already taken on some
     * statutory rows, summed per row: the credit writer adds it to that month's running totals for the next HELD
     * credit of the same trial, so the trial's held days see each other under a monthly ceiling (they are added to the
     * totals only on release). Returned as {@code [statutoryComponentId, sum(amount)]} pairs.
     */
    @Query("select s.statutoryComponentId, sum(s.amount) from PayrollCreditStatutory s, PayrollCredit c "
            + "where c.id = s.payrollCreditId and c.vacancyApplicationId = :vacancyApplicationId "
            + "and c.status = in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus.HELD "
            + "and c.payrollMonth = :payrollMonth and s.statutoryComponentId in :componentIds "
            + "group by s.statutoryComponentId")
    List<Object[]> sumHeldByComponent(@Param("vacancyApplicationId") UUID vacancyApplicationId,
                                      @Param("payrollMonth") LocalDate payrollMonth,
                                      @Param("componentIds") Collection<UUID> componentIds);

    /** One payer's statutory lines of a batch of credits (the earning calendar shows the worker's own, in one query). */
    List<PayrollCreditStatutory> findByPayrollCreditIdInAndPaidBy(Collection<UUID> payrollCreditIds, PaidBy paidBy);

    /**
     * Each worker's statutory lines over a company's credits of one payroll month (the 1st of the month) in these
     * statuses, summed by the database per (worker, statutory row, rate row, payer): the salary sheet. The rate row is
     * kept apart (with the latest work date it was used on) so the caller can name each statutory row as its newest
     * rate row does; a month that crosses a law change, or holds a late day of an earlier month, has two rate rows for
     * one statutory row.
     */
    @Query("select c.workerId as workerId, s.statutoryComponentId as statutoryComponentId, "
            + "s.statutoryComponentRateId as statutoryComponentRateId, s.paidBy as paidBy, sum(s.amount) as amount, "
            + "max(c.creditDate) as lastCreditDate "
            + "from PayrollCreditStatutory s, PayrollCredit c where s.payrollCreditId = c.id "
            + "and c.companyId = :companyId and c.payrollMonth = :payrollMonth and c.status in :statuses "
            + "group by c.workerId, s.statutoryComponentId, s.statutoryComponentRateId, s.paidBy")
    List<WorkerRateTotal> sumByWorkerAndRate(@Param("companyId") UUID companyId,
                                             @Param("payrollMonth") LocalDate payrollMonth,
                                             @Param("statuses") Collection<PayrollCreditStatus> statuses);

    /**
     * Each worker's statutory lines over a company's credits of one payroll month (the 1st of the month) in these
     * statuses, summed by the database per (worker, category, report field, payer), for the categories asked for (the
     * ECR / ESIC file: EPF and ESIC). {@code wages} is the sum of the lines' bases, {@code amount} the sum of their
     * amounts. The report field and category come from the rate row each line used.
     */
    @Query("select c.workerId as workerId, cat.code as categoryCode, r.reportField as reportField, "
            + "s.paidBy as paidBy, sum(s.baseAmount) as wages, sum(s.amount) as amount "
            + "from PayrollCreditStatutory s, PayrollCredit c, StatutoryComponentRate r, "
            + "StatutoryCategoryVersion v, StatutoryCategory cat "
            + "where s.payrollCreditId = c.id and r.id = s.statutoryComponentRateId "
            + "and v.id = r.statutoryCategoryVersionId and cat.id = v.statutoryCategoryId "
            + "and c.companyId = :companyId and c.payrollMonth = :payrollMonth and c.status in :statuses "
            + "and cat.code in :categoryCodes "
            + "group by c.workerId, cat.code, r.reportField, s.paidBy")
    List<WorkerReportFieldTotal> sumByWorkerAndReportField(@Param("companyId") UUID companyId,
                                                           @Param("payrollMonth") LocalDate payrollMonth,
                                                           @Param("statuses") Collection<PayrollCreditStatus> statuses,
                                                           @Param("categoryCodes") Collection<String> categoryCodes);

    /** One worker's summed statutory lines for one rate row and payer ({@link #sumByWorkerAndRate}). */
    interface WorkerRateTotal {

        UUID getWorkerId();

        UUID getStatutoryComponentId();

        UUID getStatutoryComponentRateId();

        PaidBy getPaidBy();

        BigDecimal getAmount();

        /** The latest credit (work) date this rate row was used on (picks the name to show). */
        LocalDate getLastCreditDate();
    }

    /** One worker's summed statutory lines for one report field and payer ({@link #sumByWorkerAndReportField}). */
    interface WorkerReportFieldTotal {

        UUID getWorkerId();

        String getCategoryCode();

        String getReportField();

        PaidBy getPaidBy();

        BigDecimal getWages();

        BigDecimal getAmount();
    }
}
