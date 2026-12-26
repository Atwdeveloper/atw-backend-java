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

    /**
     * The statutory money of some statutory rows (a category's) over the credits dated from {@code from} to {@code to}
     * (both included) that aren't FORFEITED, summed by the database per (row, payer, rate row), with the rate row's
     * rate: a statutory change's preview works out its monthly money from last month's (payroll redesign step 2d,
     * owner decision Q4). Each result row is priced at one rate (the row's rate in the law version in force on those
     * days), so the preview can scale it from that rate to any other; a month that crosses a law change has two rate
     * rows for one statutory row. Every type of credit counts, corrections and month-end adjustments too.
     * {@code amount} adds the CALCULATED and the signed CORRECTION lines (a correction line names the rate row its day
     * was last priced under, so it stays with its day's lines). A late notice's ARREARS lines are left out: each only
     * lifts the rate of a base the day's own lines already carry (its base is 0), so scaling it as well would count
     * that base twice. {@code calculatedBase} adds the bases of the CALCULATED lines only (each one the credit's base
     * in the category; a correction's base is a difference). A row with no such line in the range has no result row.
     *
     * <p>The credits are found through {@code idx_payroll_credit_payroll_month_company}: a credit is paid in the month
     * its day was worked or a later one, never an earlier one (V79's
     * {@code chk_payroll_credit_payroll_month_not_before_work_month} holds it for every credit, and
     * {@link PayrollCredit} checks it too), and {@code payroll_month} is always the 1st of its month. So
     * {@code payroll_month} from the 1st of {@code from}'s month on keeps every credit the dates keep, and the earlier
     * months are never read. Never pass an empty collection.</p>
     */
    @Query(value = """
            SELECT s.statutory_component_id AS statutoryComponentId, s.paid_by AS paidBy,
                   s.statutory_component_rate_id AS statutoryComponentRateId, r.rate_percent AS ratePercent,
                   COUNT(DISTINCT s.payroll_credit_id) AS credits,
                   CAST(COALESCE(SUM(s.amount), 0) AS numeric(16, 6)) AS amount,
                   CAST(COALESCE(SUM(s.base_amount) FILTER (WHERE s.line_kind = 'CALCULATED'), 0) AS numeric(16, 6))
                       AS calculatedBase
            FROM payroll_credit_statutory s
            JOIN payroll_credit c ON c.id = s.payroll_credit_id
            JOIN statutory_component_rate r ON r.id = s.statutory_component_rate_id
            WHERE s.statutory_component_id IN (:componentIds)
              AND s.line_kind <> 'ARREARS'
              AND c.payroll_month >= CAST(date_trunc('month', CAST(:from AS timestamp)) AS date)
              AND c.credit_date BETWEEN :from AND :to
              AND c.status <> 'FORFEITED'
            GROUP BY s.statutory_component_id, s.paid_by, s.statutory_component_rate_id, r.rate_percent
            """, nativeQuery = true)
    List<ComponentMoney> sumByComponentAndPayer(@Param("componentIds") Collection<UUID> componentIds,
                                                @Param("from") LocalDate from, @Param("to") LocalDate to);

    /**
     * Over the credits of the same dates as {@link #sumByComponentAndPayer}: how many have a line on any of these
     * statutory rows, and the category base, the sum over those credits of each one's largest CALCULATED base on these
     * rows (one base per credit; the rows of a category share it). A statutory change's preview works out a row that
     * had no line last month (one switched on, a new one) as its new rate of this base. Always one row (0 and 0 when no
     * credit has such a line). Found through {@code idx_payroll_credit_payroll_month_company}, by the same rule as
     * {@link #sumByComponentAndPayer}. Never pass an empty collection.
     */
    @Query(value = """
            SELECT COUNT(*) AS credits, CAST(COALESCE(SUM(b.base), 0) AS numeric(16, 6)) AS categoryBase
            FROM (
                SELECT s.payroll_credit_id, MAX(s.base_amount) FILTER (WHERE s.line_kind = 'CALCULATED') AS base
                FROM payroll_credit_statutory s
                JOIN payroll_credit c ON c.id = s.payroll_credit_id
                WHERE s.statutory_component_id IN (:componentIds)
                  AND c.payroll_month >= CAST(date_trunc('month', CAST(:from AS timestamp)) AS date)
                  AND c.credit_date BETWEEN :from AND :to
                  AND c.status <> 'FORFEITED'
                GROUP BY s.payroll_credit_id
            ) b
            """, nativeQuery = true)
    CategoryBase sumCategoryBase(@Param("componentIds") Collection<UUID> componentIds,
                                 @Param("from") LocalDate from, @Param("to") LocalDate to);

    /**
     * One statutory row's money for one payer and one rate row over a range of credits
     * ({@link #sumByComponentAndPayer}). Spring Data fills it from the query's column aliases; amounts are the exact
     * 6-decimal sums.
     */
    interface ComponentMoney {

        UUID getStatutoryComponentId();

        PaidBy getPaidBy();

        /** The rate row the lines were worked out with (it names the law version). */
        UUID getStatutoryComponentRateId();

        /** That rate row's rate, in percent (0 to 100, 4 decimals). */
        BigDecimal getRatePercent();

        /** The different credits with a line on this row for this payer and rate row. */
        Long getCredits();

        /** The CALCULATED and CORRECTION lines' amounts added up (corrections are signed; ARREARS lines left out). */
        BigDecimal getAmount();

        /** The CALCULATED lines' bases added up (0 when none). */
        BigDecimal getCalculatedBase();
    }

    /** How many credits a category's rows reach, and their category base ({@link #sumCategoryBase}). */
    interface CategoryBase {

        /** The different credits with a line on any of the rows. */
        Long getCredits();

        /** The sum over those credits of each one's largest CALCULATED base on the rows (0 when none). */
        BigDecimal getCategoryBase();
    }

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
