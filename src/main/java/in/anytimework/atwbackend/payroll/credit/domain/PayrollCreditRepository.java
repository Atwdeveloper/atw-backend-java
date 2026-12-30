package in.anytimework.atwbackend.payroll.credit.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * The payroll credits. Besides the derived finders it has the bulk Salary releases (plan §18 AJ-20, AJ-21, AR-4) and
 * the reads that find what is still waiting ({@code PENDING}) and what the month overview shows.
 *
 * <p><b>Payroll months</b> are passed as their 1st day, like the column. <b>Indexes</b> (plan §18 AR-16):
 * {@code idx_payroll_credit_payroll_month_company} (payroll_month, company_id) serves one company's month and one
 * month's companies; the partial {@code idx_payroll_credit_pending} (same columns, {@code WHERE status = 'PENDING'})
 * serves the reads of what still waits, so those queries spell {@code status = 'PENDING'} as a literal.
 * {@code idx_payroll_credit_app_date} (vacancy_application_id, credit_date) serves every read by assignment (plan
 * §18 AS): the partial unique index {@code uq_payroll_credit_app_date_type}, which leaves corrections and month-end
 * adjustments out, can only serve a query that spells {@code credit_type NOT IN ('CORRECTION',
 * 'MONTH_END_ADJUSTMENT')}, and none of these does.</p>
 *
 * <p><b>Corrections</b> (plan §18 AS) are credits too, so every read here sees them with their originals: a day's
 * credits, the credited days, the HELD and PENDING credits of an assignment, and the month totals (a correction's
 * amounts are signed, so the sums are what is owed). The salary sheet's day count is the one read that treats them
 * apart: a correction never is a day of its own, it only keeps or drops the day it corrects
 * ({@link #countSalarySheetDays}, AS-64).</p>
 *
 * <p><b>Month-end adjustments</b> (step 2b) and <b>roundings</b> (step 2c) are credits too, but month lines (dated on
 * the month's last employed day, or the payroll month's last day), never a day of their own. So the day-level reads leave them out: a day's credit types ({@link #findCreditTypes}),
 * whether a day is credited ({@link #existsByVacancyApplicationIdAndCreditDate}), the credited days
 * ({@link #findCreditedDays}), a day's chain ({@link #findDayChain}) and the distinct-day count of
 * {@link #sumByWorker}; the salary sheet's day count only ever counts DAY and SALARY_DAY credits. Every read that moves
 * or totals money keeps them (signed, like corrections): the bulk releases, an assignment's HELD credits, the month
 * totals and overview, the pay slip and the earning calendar.</p>
 */
public interface PayrollCreditRepository extends JpaRepository<PayrollCredit, UUID>, JpaSpecificationExecutor<PayrollCredit> {

    /**
     * The credit types an assignment already has on a day (the sweep never makes the same type twice; a CORRECTION in
     * the list is never one the sweep makes). A month-end adjustment dated on the day is left out: it is the month's
     * line, not the day's. Uses {@code idx_payroll_credit_app_date}.
     */
    @Query("select c.creditType from PayrollCredit c where c.vacancyApplicationId = :vacancyApplicationId "
            + "and c.creditDate = :creditDate "
            + "and c.creditType not in (in.anytimework.atwbackend.payroll.credit.domain.CreditType.MONTH_END_ADJUSTMENT, "
            + "in.anytimework.atwbackend.payroll.credit.domain.CreditType.ROUNDING)")
    List<CreditType> findCreditTypes(@Param("vacancyApplicationId") UUID vacancyApplicationId,
                                     @Param("creditDate") LocalDate creditDate);

    /**
     * Whether an assignment has any credit on a day, of any type but the month-end adjustment and in any status: such a
     * day is credited and its attendance is locked (plan §18 AJ-16). A correction keeps its original's day, so it never
     * credits a day on its own; a month-end adjustment never does either (it is dated on the month's last employed day,
     * which it doesn't credit, so the day's attendance stays open until the day itself is credited). A query, not a
     * derived finder, only to leave the adjustment out; the name is kept for its callers. Uses
     * {@code idx_payroll_credit_app_date}.
     */
    @Query("select count(c) > 0 from PayrollCredit c where c.vacancyApplicationId = :vacancyApplicationId "
            + "and c.creditDate = :creditDate "
            + "and c.creditType not in (in.anytimework.atwbackend.payroll.credit.domain.CreditType.MONTH_END_ADJUSTMENT, "
            + "in.anytimework.atwbackend.payroll.credit.domain.CreditType.ROUNDING)")
    boolean existsByVacancyApplicationIdAndCreditDate(@Param("vacancyApplicationId") UUID vacancyApplicationId,
                                                      @Param("creditDate") LocalDate creditDate);

    /**
     * The credited days of some assignments between two dates (both included), one row per (assignment, date) however
     * many credits the day has: any type but the month-end adjustment (a month line, which credits no day), any
     * status. Uses {@code idx_payroll_credit_app_date}.
     */
    @Query("select distinct new in.anytimework.atwbackend.payroll.credit.domain.CreditedDay(c.vacancyApplicationId, "
            + "c.creditDate) from PayrollCredit c where c.vacancyApplicationId in :vacancyApplicationIds "
            + "and c.creditDate between :from and :to "
            + "and c.creditType not in (in.anytimework.atwbackend.payroll.credit.domain.CreditType.MONTH_END_ADJUSTMENT, "
            + "in.anytimework.atwbackend.payroll.credit.domain.CreditType.ROUNDING)")
    List<CreditedDay> findCreditedDays(@Param("vacancyApplicationIds") Collection<UUID> vacancyApplicationIds,
                                       @Param("from") LocalDate from, @Param("to") LocalDate to);

    /**
     * One assignment's day chain (plan §18 AS): every credit of the day, the originals and their corrections, of any
     * type and in any status, oldest first (ties by id, so the order is the same on every read). What is already posted
     * for an original is the original plus its corrections ({@link PayrollCredit#getCorrectsCreditId()}); the credits
     * of one correction header are those with its {@link PayrollCredit#getPayrollCorrectionId()}. A month-end
     * adjustment dated on the day is not part of it: it belongs to the month, is never corrected, and a correction of
     * the day only changes it through the month's next adjustment (step 2b). Uses {@code idx_payroll_credit_app_date}.
     */
    @Query("select c from PayrollCredit c where c.vacancyApplicationId = :assignmentId and c.creditDate = :date "
            + "and c.creditType not in (in.anytimework.atwbackend.payroll.credit.domain.CreditType.MONTH_END_ADJUSTMENT, "
            + "in.anytimework.atwbackend.payroll.credit.domain.CreditType.ROUNDING) "
            + "order by c.createdAt asc, c.id asc")
    List<PayrollCredit> findDayChain(@Param("assignmentId") UUID assignmentId, @Param("date") LocalDate date);

    /**
     * One assignment's credits dated from {@code firstDay} to {@code lastDay} (both included; the month-end adjustment
     * passes one work month): every type, in any status, by date, then when they were made, then id (so the order is
     * the same on every read). The month-end adjustment reads the month's Salary day credits, their corrections and its
     * own earlier rows here, in one query (step 2b). Uses {@code idx_payroll_credit_app_date}.
     */
    @Query("select c from PayrollCredit c where c.vacancyApplicationId = :assignmentId "
            + "and c.creditDate between :firstDay and :lastDay "
            + "order by c.creditDate asc, c.createdAt asc, c.id asc")
    List<PayrollCredit> findCreditsOfMonth(@Param("assignmentId") UUID assignmentId,
                                           @Param("firstDay") LocalDate firstDay, @Param("lastDay") LocalDate lastDay);

    /**
     * When the first of one assignment's Salary day credits dated from {@code firstDay} to {@code lastDay} was
     * released, or {@code null} when none is RELEASED yet. A negative month-end adjustment released after this moment
     * lowers pay already released, so it is "to recover" (step 2b, {@code PayrollCreditView#isToRecover}); one
     * released in the same batch (a month release, an exit or a trial release stamps one time on all it releases) was
     * netted there. Uses {@code idx_payroll_credit_app_date}.
     */
    @Query("select min(c.releasedAt) from PayrollCredit c where c.vacancyApplicationId = :assignmentId "
            + "and c.creditDate between :firstDay and :lastDay "
            + "and c.creditType = in.anytimework.atwbackend.payroll.credit.domain.CreditType.SALARY_DAY "
            + "and c.status = in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus.RELEASED")
    Instant findFirstSalaryDayRelease(@Param("assignmentId") UUID assignmentId,
                                      @Param("firstDay") LocalDate firstDay, @Param("lastDay") LocalDate lastDay);

    /**
     * The corrections of one original credit (plan §18 AS-65, the chain on the credit detail): every CORRECTION credit
     * that points at it, in any status, oldest first (ties by id, so the order is the same on every read). Empty for a
     * credit nobody corrected. Uses the partial {@code idx_payroll_credit_corrects_credit}.
     */
    @Query("select c from PayrollCredit c where c.correctsCreditId = :creditId order by c.createdAt asc, c.id asc")
    List<PayrollCredit> findCorrectionsOf(@Param("creditId") UUID creditId);

    /**
     * The types of some credits, by id, without loading their rows or snapshots: the pay slip's Corrections block names
     * the type of the credit each correction corrects (plan §18 AS-23). One query for the whole batch; an unknown id is
     * simply missing from the result.
     */
    @Query("select c.id as id, c.creditType as creditType from PayrollCredit c where c.id in :ids")
    List<CreditTypeOf> findCreditTypesOf(@Param("ids") Collection<UUID> ids);

    /**
     * Serialises payroll writes for one assignment until the transaction ends ({@code pg_advisory_xact_lock}): two
     * sweeps (or two app instances) working on the same assignment wait for each other instead of racing on the same
     * day. Released automatically at commit or rollback. A key shared by two assignments only costs a wait. The
     * assignment's exit marker ({@link PayrollExitRelease}) is read and written only under it.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(:key)", nativeQuery = true)
    void lockAssignment(@Param("key") long key);

    /** An assignment's credits in one status, oldest first (the sweep's release and forfeit of HELD credits). */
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
     * A worker's credits of one payroll month in some statuses, oldest work date first (the pay slip reads the payable
     * ones: PENDING and RELEASED). Uses {@code idx_payroll_credit_worker_payroll_month}.
     */
    List<PayrollCredit> findByWorkerIdAndPayrollMonthAndStatusInOrderByCreditDateAsc(
            UUID workerId, LocalDate payrollMonth, Collection<PayrollCreditStatus> statuses);

    /**
     * Each worker's latest payable credit (PENDING or RELEASED; a ROUNDING credit never counts) paid in one company's
     * payroll month (the 1st of the month): latest work date, then the latest made, then the largest id. A worker's
     * ROUNDING credit is posted on it (step 2c, plan §18 AZ-11). One row per worker, found through
     * {@code idx_payroll_credit_payroll_month_company}.
     */
    @Query(value = """
            SELECT DISTINCT ON (c.worker_id) c.id
            FROM payroll_credit c
            WHERE c.company_id = :companyId AND c.payroll_month = :payrollMonth
              AND c.status IN ('PENDING', 'RELEASED') AND c.credit_type <> 'ROUNDING'
            ORDER BY c.worker_id, c.credit_date DESC, c.created_at DESC, c.id DESC
            """, nativeQuery = true)
    List<UUID> findLatestPayableCreditIdPerWorker(@Param("companyId") UUID companyId,
                                                  @Param("payrollMonth") LocalDate payrollMonth);

    /**
     * The Pay Structure versions a company's credits of one payroll month in these statuses used (the salary sheet
     * names each component as the newest of them has it).
     */
    @Query("select distinct c.payStructureVersionId from PayrollCredit c where c.companyId = :companyId "
            + "and c.payrollMonth = :payrollMonth and c.status in :statuses")
    List<UUID> findPayStructureVersionIds(@Param("companyId") UUID companyId,
                                          @Param("payrollMonth") LocalDate payrollMonth,
                                          @Param("statuses") Collection<PayrollCreditStatus> statuses);

    /**
     * Each worker's totals over a company's credits of one payroll month in these statuses (the salary sheet), summed
     * by the database: one row per worker, whatever the number of credits. A late day paid in this month counts here
     * (plan §18 AJ-17). Pending and Released split the net by money state (plan §18 AR-12). Month-end adjustments are
     * in every sum, but their date is never counted as a day ({@link WorkerTotals#getCreditDays()}). Uses
     * {@code idx_payroll_credit_payroll_month_company}.
     */
    @Query("select c.workerId as workerId, count(distinct case when c.creditType not in ("
            + "in.anytimework.atwbackend.payroll.credit.domain.CreditType.MONTH_END_ADJUSTMENT, "
            + "in.anytimework.atwbackend.payroll.credit.domain.CreditType.ROUNDING) "
            + "then c.creditDate end) "
            + "as creditDays, sum(c.grossAmount) as gross, "
            + "sum(c.fundTotal) as fundTotal, sum(c.workerStatutoryTotal) as workerStatutory, "
            + "sum(c.companyStatutoryTotal) as companyStatutory, sum(c.totalDeductionsApplied) as deductions, "
            + "sum(c.netAmount) as net, "
            + "sum(case when c.status = in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus.PENDING "
            + "then c.netAmount else 0 end) as pendingNet, "
            + "sum(case when c.status = in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus.RELEASED "
            + "then c.netAmount else 0 end) as releasedNet, "
            + "sum(case when c.status = in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus.PENDING "
            + "then 1 else 0 end) as pendingCredits "
            + "from PayrollCredit c where c.companyId = :companyId and c.payrollMonth = :payrollMonth "
            + "and c.status in :statuses group by c.workerId")
    List<WorkerTotals> sumByWorker(@Param("companyId") UUID companyId, @Param("payrollMonth") LocalDate payrollMonth,
                                   @Param("statuses") Collection<PayrollCreditStatus> statuses);

    /**
     * The salary sheet's days (plan §18 AS-64, the detail of AS-23): for each worker of a company, how many dates of one
     * payroll month (its 1st day) count as days. A date counts only when both hold:
     * <ul>
     *   <li>the worker has a {@code DAY} or {@code SALARY_DAY} credit for it paid in this month, and</li>
     *   <li>that credit plus its corrections paid in this month nets above zero in gross.</li>
     * </ul>
     * So a day corrected to Absent in the same month drops out, and a date whose only credit paid in this month is
     * extra pay (e.g. overtime approved a month late) doesn't count; a worked week-off (its day credit plus its
     * week-off work) is one day. A correction paid in a later month never adds or removes a day: it is joined only to
     * an original of its own payroll month, so a closed month's count never changes (plan §7: "Closed months are never
     * recomputed"); the later month shows the money only. Gross is the measure, not net, so a day whose net the
     * deductions took still counts.
     *
     * <p>Credits and corrections count with the sheet's own status filter, written here as literals:
     * {@code PENDING} and {@code RELEASED} ({@code PayrollReportService.PAYABLE}). A worker with no counted date has no
     * row. Uses {@code idx_payroll_credit_payroll_month_company} for the originals and the partial
     * {@code idx_payroll_credit_corrects_credit} for their corrections.</p>
     */
    @Query(value = """
            SELECT d.worker_id AS workerId, COUNT(DISTINCT d.credit_date) AS creditDays
            FROM (
                SELECT c.worker_id, c.credit_date
                FROM payroll_credit c
                LEFT JOIN payroll_credit k ON k.corrects_credit_id = c.id
                                          AND k.payroll_month = c.payroll_month
                                          AND k.status IN ('PENDING', 'RELEASED')
                WHERE c.company_id = :companyId AND c.payroll_month = :payrollMonth
                  AND c.credit_type IN ('DAY', 'SALARY_DAY') AND c.status IN ('PENDING', 'RELEASED')
                GROUP BY c.id, c.worker_id, c.credit_date, c.gross_amount
                HAVING c.gross_amount + COALESCE(SUM(k.gross_amount), 0) > 0
            ) d
            GROUP BY d.worker_id
            """, nativeQuery = true)
    List<WorkerDays> countSalarySheetDays(@Param("companyId") UUID companyId,
                                          @Param("payrollMonth") LocalDate payrollMonth);

    /**
     * Releases a company's month (plan §18 AJ-20, AR-4): every PENDING credit paid in it becomes RELEASED (kind
     * MONTH_RELEASE, released at {@code at}) in ONE statement, which also moves each row's version on. The caller holds
     * the month's lock exclusively and has locked the month's close row, so no credit is being written into the month
     * meanwhile; it must run in READ COMMITTED (see {@code ReadCommittedGuard}).
     *
     * <p>Pending changes are flushed first. Credits already loaded in this persistence context keep their old status in
     * memory: don't change them afterwards (their version moved on, so a save would fail rather than overwrite).</p>
     *
     * @param at the release time (also the rows' update time)
     * @param by the audit name of who released: the admin's id, or {@code "system"}
     * @return how many credits were released
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query(value = "UPDATE payroll_credit SET status = 'RELEASED', release_kind = 'MONTH_RELEASE', released_at = :at, "
            + "updated_at = :at, updated_by = :by, version = version + 1 "
            + "WHERE company_id = :companyId AND payroll_month = :payrollMonth AND status = 'PENDING'",
            nativeQuery = true)
    int releasePendingOfMonth(@Param("companyId") UUID companyId, @Param("payrollMonth") LocalDate payrollMonth,
                              @Param("at") Instant at, @Param("by") String by);

    /**
     * Releases an assignment's Salary pay at the worker's exit (plan §18 AJ-21): every PENDING credit of the assignment
     * for a day up to {@code releasedThrough} (every day when {@code null}) becomes RELEASED (kind EXIT, released at
     * {@code at}) in ONE statement, which also moves each row's version on. The credits stay in their payroll months.
     * The caller holds the assignment's advisory lock ({@link #lockAssignment}) and the shared lock of every month the
     * credits are in ({@link #findPendingMonthsOfAssignment}); it must run in READ COMMITTED.
     *
     * <p>Pending changes are flushed first. Credits already loaded in this persistence context keep their old status in
     * memory: don't change them afterwards (their version moved on, so a save would fail rather than overwrite).</p>
     *
     * @param releasedThrough the last day released (a vacancy end date that passed), or {@code null} for every day (the
     *                        assignment ended)
     * @param at              the release time (also the rows' update time)
     * @param by              the audit name of who released: the admin's id, or {@code "system"}
     * @return how many credits were released
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query(value = "UPDATE payroll_credit SET status = 'RELEASED', release_kind = 'EXIT', released_at = :at, "
            + "updated_at = :at, updated_by = :by, version = version + 1 "
            + "WHERE vacancy_application_id = :vacancyApplicationId AND status = 'PENDING' "
            + "AND (CAST(:releasedThrough AS date) IS NULL OR credit_date <= CAST(:releasedThrough AS date))",
            nativeQuery = true)
    int releasePendingOfAssignment(@Param("vacancyApplicationId") UUID vacancyApplicationId,
                                   @Param("releasedThrough") LocalDate releasedThrough,
                                   @Param("at") Instant at, @Param("by") String by);

    /**
     * The (company, payroll month) pairs an exit release of the assignment would touch: those of its PENDING credits
     * for a day up to {@code releasedThrough} (every day when {@code null}), each once, oldest month first. The exit
     * release takes these months' shared locks, in this order, before {@link #releasePendingOfAssignment}.
     *
     * @param releasedThrough the last day released, or {@code null} for every day
     */
    @Query(value = "SELECT DISTINCT company_id AS companyId, payroll_month AS payrollMonth FROM payroll_credit "
            + "WHERE vacancy_application_id = :vacancyApplicationId AND status = 'PENDING' "
            + "AND (CAST(:releasedThrough AS date) IS NULL OR credit_date <= CAST(:releasedThrough AS date)) "
            + "ORDER BY payroll_month, company_id",
            nativeQuery = true)
    List<CompanyMonth> findPendingMonthsOfAssignment(@Param("vacancyApplicationId") UUID vacancyApplicationId,
                                                     @Param("releasedThrough") LocalDate releasedThrough);

    /**
     * The company-months the nightly release should release on billing day (plan §18 AJ-20, AR-8, AR-19), oldest month
     * first, then by company:
     * <ol>
     *   <li>every (company, payroll month) up to {@code releasedThrough} that still has a PENDING credit (a month the
     *       job missed, or a stray Pending credit in an already released month, is caught up), and</li>
     *   <li>every company with a credit (any status) paid in {@code releasedThrough} whose month isn't released yet
     *       (no close row, or one still OPEN): its month is released even when nothing in it is Pending (a Daily-only
     *       company's month too), so it shows as released.</li>
     * </ol>
     * Only months that have a credit at all appear.
     *
     * @param releasedThrough the month just ended (its 1st day): the latest month the release may touch
     */
    @Query(value = """
            SELECT due.company_id AS companyId, due.payroll_month AS payrollMonth
            FROM (
                SELECT c.company_id, c.payroll_month
                FROM payroll_credit c
                WHERE c.status = 'PENDING' AND c.payroll_month <= :releasedThrough
                UNION
                SELECT c.company_id, c.payroll_month
                FROM payroll_credit c
                WHERE c.payroll_month = :releasedThrough
                  AND NOT EXISTS (SELECT 1 FROM payroll_month_close m
                                  WHERE m.company_id = c.company_id AND m.period_month = c.payroll_month
                                    AND m.state <> 'OPEN')
            ) due
            ORDER BY due.payroll_month, due.company_id
            """, nativeQuery = true)
    List<CompanyMonth> findCompanyMonthsDueForRelease(@Param("releasedThrough") LocalDate releasedThrough);

    /**
     * The companies with a credit (any status) paid in {@code payrollMonth} whose month isn't released yet (no close
     * row, or one still OPEN), by id: "Release last month" for every company releases these (plan §18 AR-5).
     *
     * @param payrollMonth the month (its 1st day)
     */
    @Query(value = """
            SELECT DISTINCT c.company_id
            FROM payroll_credit c
            WHERE c.payroll_month = :payrollMonth
              AND NOT EXISTS (SELECT 1 FROM payroll_month_close m
                              WHERE m.company_id = c.company_id AND m.period_month = c.payroll_month
                                AND m.state <> 'OPEN')
            ORDER BY c.company_id
            """, nativeQuery = true)
    List<UUID> findCompaniesWithUnreleasedMonth(@Param("payrollMonth") LocalDate payrollMonth);

    /**
     * The month overview (plan §18 AR-12, AR-13): one row per company with a PENDING or RELEASED credit paid in
     * {@code payrollMonth}, with where its month stands and its Pending and Released net. Each worker's month total is
     * rounded UP to the paisa first, exactly as the salary sheet and the month view round it
     * ({@code PayrollReportService.roundUpAtMonthEnd}: to 3 decimals half up, then up to the paisa), then the company's
     * workers are added up, so the overview never shows a paisa more than those screens. Ordered by the most Pending
     * first, then by company id.
     *
     * @param state    only companies whose month is in this state ({@code PayrollMonthCloseState} name; OPEN also
     *                 matches a company with no close row), or {@code null} for all
     * @param pageable the page; pass it unsorted (the order is fixed by the query)
     */
    @Query(value = """
            SELECT t.company_id AS companyId,
                   COALESCE(m.state, 'OPEN') AS state,
                   m.earnings_closed_at AS earningsClosedAt,
                   m.earnings_closed_by_admin_id AS earningsClosedByAdminId,
                   m.fully_closed_at AS fullyClosedAt,
                   t.pending_net AS pendingNet,
                   t.released_net AS releasedNet,
                   t.pending_credits AS pendingCredits
            FROM (
                SELECT w.company_id,
                       CAST(SUM(CEIL(ROUND(w.pending_net, 3) * 100) / 100) AS numeric(16, 2)) AS pending_net,
                       CAST(SUM(CEIL(ROUND(w.released_net, 3) * 100) / 100) AS numeric(16, 2)) AS released_net,
                       CAST(SUM(w.pending_credits) AS bigint) AS pending_credits
                FROM (
                    SELECT c.company_id, c.worker_id,
                           COALESCE(SUM(c.net_amount) FILTER (WHERE c.status = 'PENDING'), 0) AS pending_net,
                           COALESCE(SUM(c.net_amount) FILTER (WHERE c.status = 'RELEASED'), 0) AS released_net,
                           COUNT(*) FILTER (WHERE c.status = 'PENDING') AS pending_credits
                    FROM payroll_credit c
                    WHERE c.payroll_month = :payrollMonth AND c.status IN ('PENDING', 'RELEASED')
                    GROUP BY c.company_id, c.worker_id
                ) w
                GROUP BY w.company_id
            ) t
            LEFT JOIN payroll_month_close m ON m.company_id = t.company_id AND m.period_month = :payrollMonth
            WHERE CAST(:state AS varchar) IS NULL OR COALESCE(m.state, 'OPEN') = CAST(:state AS varchar)
            ORDER BY t.pending_net DESC, t.company_id
            """,
            countQuery = """
            SELECT COUNT(*)
            FROM (
                SELECT DISTINCT c.company_id
                FROM payroll_credit c
                WHERE c.payroll_month = :payrollMonth AND c.status IN ('PENDING', 'RELEASED')
            ) t
            LEFT JOIN payroll_month_close m ON m.company_id = t.company_id AND m.period_month = :payrollMonth
            WHERE CAST(:state AS varchar) IS NULL OR COALESCE(m.state, 'OPEN') = CAST(:state AS varchar)
            """,
            nativeQuery = true)
    Page<MonthOverviewRow> findMonthOverview(@Param("payrollMonth") LocalDate payrollMonth,
                                             @Param("state") String state, Pageable pageable);

    /**
     * The corrections list (plan §18 AS-65): one row per (correction header, payroll month) with the header's audit
     * fields and its correction credits of that month summed, newest posting first (then by header id, then by month).
     * A header's credits can be paid in different months (each correction goes into its own original's month, or the
     * first later one not released, plan §18 AS-6; a held one moves at its trial's release, AS-27), and then the header
     * has a row in each. A header with no correction credit has no payroll month, so it has no row: a correction that
     * changed no money (e.g. of a forfeited day), or one that only made new pay payable (e.g. overtime the day had none
     * of: normal crediting pays it as its own credit after the approval, AS-33, so it is on the credits list).
     *
     * <p>Every status counts in {@code creditCount}, {@code grossChange} and {@code netChange}, as on the credits list,
     * and {@code status} says which it is: a header's credits of one month are released, held or forfeited together,
     * so they share one ({@code null} if they ever didn't). {@code toRecover} is the sum of the net of the row's
     * RELEASED credits that are below zero, as a positive amount
     * (0 when none). Amounts are the exact 6-decimal sums. The company of a row is its credits' (every credit of one
     * header belongs to the same assignment, so to one worker and one company). Spells {@code credit_type =
     * 'CORRECTION'} so the partial {@code idx_payroll_credit_correction_company_month} (company_id, payroll_month)
     * serves it.</p>
     *
     * <p>Step 2a-3 (plan §18 AT-6): a row says what asked for its correction ({@code source}): an approved attendance
     * correction, or a late government notice's arrears, which name the notice ({@code statutoryCategoryVersionId}) and
     * no maker or checker (the system posts them). {@code source} filters by it.</p>
     *
     * @param companyId    only this company's corrections, or {@code null} for every company
     * @param payrollMonth only the correction credits paid in this month (its 1st day), or {@code null} for every month
     * @param source       only the corrections of this {@link CorrectionSource} (its name), or {@code null} for both
     * @param pageable     the page; pass it unsorted (the order is fixed by the query)
     */
    @Query(value = """
            SELECT h.id AS payrollCorrectionId,
                   h.source AS source,
                   h.statutory_category_version_id AS statutoryCategoryVersionId,
                   c.payroll_month AS payrollMonth,
                   c.company_id AS companyId,
                   h.vacancy_application_id AS vacancyApplicationId,
                   c.worker_id AS workerId,
                   h.credit_date AS workDate,
                   h.reason AS reason,
                   h.change_summary AS changeSummary,
                   h.requested_by_admin_id AS requestedByAdminId,
                   h.approved_by_admin_id AS approvedByAdminId,
                   h.self_approved AS selfApproved,
                   h.created_at AS postedAt,
                   CASE WHEN MIN(c.status) = MAX(c.status) THEN MIN(c.status) END AS status,
                   COUNT(*) AS creditCount,
                   CAST(SUM(c.gross_amount) AS numeric(16, 6)) AS grossChange,
                   CAST(SUM(c.net_amount) AS numeric(16, 6)) AS netChange,
                   CAST(COALESCE(SUM(-c.net_amount) FILTER (WHERE c.status = 'RELEASED' AND c.net_amount < 0), 0)
                        AS numeric(16, 6)) AS toRecover
            FROM payroll_credit c
            JOIN payroll_correction h ON h.id = c.payroll_correction_id
            WHERE c.credit_type = 'CORRECTION'
              AND (CAST(:companyId AS uuid) IS NULL OR c.company_id = CAST(:companyId AS uuid))
              AND (CAST(:payrollMonth AS date) IS NULL OR c.payroll_month = CAST(:payrollMonth AS date))
              AND (CAST(:source AS varchar) IS NULL OR h.source = CAST(:source AS varchar))
            GROUP BY h.id, c.payroll_month, c.company_id, c.worker_id
            ORDER BY h.created_at DESC, h.id, c.payroll_month
            """,
            countQuery = """
            SELECT COUNT(*)
            FROM (
                SELECT c.payroll_correction_id, c.payroll_month
                FROM payroll_credit c
                JOIN payroll_correction h ON h.id = c.payroll_correction_id
                WHERE c.credit_type = 'CORRECTION'
                  AND (CAST(:companyId AS uuid) IS NULL OR c.company_id = CAST(:companyId AS uuid))
                  AND (CAST(:payrollMonth AS date) IS NULL OR c.payroll_month = CAST(:payrollMonth AS date))
                  AND (CAST(:source AS varchar) IS NULL OR h.source = CAST(:source AS varchar))
                GROUP BY c.payroll_correction_id, c.payroll_month
            ) g
            """,
            nativeQuery = true)
    Page<CorrectionRow> findCorrectionRows(@Param("companyId") UUID companyId,
                                           @Param("payrollMonth") LocalDate payrollMonth,
                                           @Param("source") String source, Pageable pageable);

    /**
     * The credits a statutory late notice reaches back to (payroll redesign step 2d, its impact preview): dated from
     * {@code from} to {@code to} (both included), worked out with any of these statutory rows (a CALCULATED line on one
     * of them), with how many workers and companies they are for. Originals only: a correction or a month-end
     * adjustment is never a day of its own. FORFEITED credits are left out (never paid). Always one row (zeros when
     * none).
     *
     * <p>The credits are found through {@code idx_payroll_credit_payroll_month_company}: a credit is paid in the month
     * its day was worked or a later one, never an earlier one (a held trial credit moves later when it is released, a
     * day approved after its month was closed goes to the next open month; V79's
     * {@code chk_payroll_credit_payroll_month_not_before_work_month} holds it for every credit, and
     * {@link PayrollCredit} checks it too), and {@code payroll_month} is always the 1st of its month. So
     * {@code payroll_month} from the 1st of {@code from}'s month on keeps every credit the dates keep, and the earlier
     * months are never read. The lines are found through {@code uq_payroll_credit_statutory_credit_component} (the
     * credit first). Never pass an empty collection.</p>
     */
    @Query(value = """
            SELECT COUNT(*) AS credits, COUNT(DISTINCT c.worker_id) AS workers,
                   COUNT(DISTINCT c.company_id) AS companies
            FROM payroll_credit c
            WHERE c.payroll_month >= CAST(date_trunc('month', CAST(:from AS timestamp)) AS date)
              AND c.credit_date BETWEEN :from AND :to
              AND c.credit_type NOT IN ('CORRECTION', 'MONTH_END_ADJUSTMENT', 'ROUNDING')
              AND c.status <> 'FORFEITED'
              AND EXISTS (SELECT 1 FROM payroll_credit_statutory s
                          WHERE s.payroll_credit_id = c.id AND s.line_kind = 'CALCULATED'
                            AND s.statutory_component_id IN (:componentIds))
            """, nativeQuery = true)
    CreditReach countCreditedWithStatutory(@Param("componentIds") Collection<UUID> componentIds,
                                           @Param("from") LocalDate from, @Param("to") LocalDate to);

    /**
     * The credits a minimum wage late notice reaches back to (payroll redesign step 2d, its impact preview): dated from
     * {@code from} to {@code to} (both included), worked out with any of these minimum wage rows (one state and skill
     * category's), with how many workers and companies they are for. Originals only, FORFEITED left out, as in
     * {@link #countCreditedWithStatutory}. Always one row (zeros when none). The credits are found through
     * {@code idx_payroll_credit_payroll_month_company}, by the same rule as there: a credit is never paid in a month
     * before the one its day was worked in (V79's {@code chk_payroll_credit_payroll_month_not_before_work_month}), so
     * {@code payroll_month} from the 1st of {@code from}'s month on keeps every credit the dates keep. Never pass an
     * empty collection.
     */
    @Query(value = """
            SELECT COUNT(*) AS credits, COUNT(DISTINCT c.worker_id) AS workers,
                   COUNT(DISTINCT c.company_id) AS companies
            FROM payroll_credit c
            WHERE c.payroll_month >= CAST(date_trunc('month', CAST(:from AS timestamp)) AS date)
              AND c.credit_date BETWEEN :from AND :to
              AND c.credit_type NOT IN ('CORRECTION', 'MONTH_END_ADJUSTMENT', 'ROUNDING')
              AND c.status <> 'FORFEITED'
              AND c.minimum_wage_rate_id IN (:rateIds)
            """, nativeQuery = true)
    CreditReach countCreditedWithMinimumWage(@Param("rateIds") Collection<UUID> rateIds,
                                             @Param("from") LocalDate from, @Param("to") LocalDate to);

    /**
     * One worker's summed credit totals ({@link #sumByWorker}); amounts are the exact 6-decimal sums.
     * Spring Data fills it from the query's column aliases.
     */
    interface WorkerTotals {

        UUID getWorkerId();

        /**
         * The number of distinct credit (work) dates among the credits summed, of any type but the month-end
         * adjustment (a month line, whose date is not a day of its own), corrections included (a worked week-off's two
         * credits count as one day; a late day paid in this month counts too, so it can be more than the days of the
         * month). 0 for a worker whose only credits summed are adjustments. The salary sheet doesn't show this count
         * any more: its days follow plan §18 AS-64 ({@link #countSalarySheetDays}), which counts a date only while its
         * day pay, plus its corrections paid in the same month, is above zero.
         */
        Long getCreditDays();

        BigDecimal getGross();

        BigDecimal getFundTotal();

        BigDecimal getWorkerStatutory();

        BigDecimal getCompanyStatutory();

        BigDecimal getDeductions();

        BigDecimal getNet();

        /** The net of the worker's PENDING credits (Salary pay not released yet); 0 when none. */
        BigDecimal getPendingNet();

        /** The net of the worker's RELEASED credits; 0 when none. */
        BigDecimal getReleasedNet();

        /** How many of the worker's credits are PENDING. */
        Long getPendingCredits();
    }

    /** The minimum-wage report's query ({@link #findMinWageRows}); the company filter is added by the two queries. */
    String MIN_WAGE_ROWS_HEAD = """
            WITH r AS (
                SELECT c.id, c.corrects_credit_id, c.company_id, c.vacancy_application_id, c.worker_id, c.vacancy_type,
                       c.credit_date, c.min_wage_top_up, c.below_minimum_wage, c.created_at
                FROM payroll_credit c
                WHERE c.payroll_month = :payrollMonth
                  AND c.status <> 'FORFEITED' AND c.credit_type NOT IN ('MONTH_END_ADJUSTMENT', 'ROUNDING')
            """;

    /** The rest of the minimum-wage report's query, after the company filter. */
    String MIN_WAGE_ROWS_TAIL = """
            ), chain AS (
                SELECT r.company_id, r.vacancy_application_id, r.worker_id, r.vacancy_type, r.credit_date,
                       SUM(r.min_wage_top_up) AS top_up,
                       BOOL_OR(r.corrects_credit_id IS NULL) AS has_original,
                       (ARRAY_AGG(r.below_minimum_wage ORDER BY r.created_at DESC, r.id DESC))[1] AS below_now
                FROM r
                GROUP BY r.company_id, r.vacancy_application_id, r.worker_id, r.vacancy_type, r.credit_date,
                         COALESCE(r.corrects_credit_id, r.id)
            )
            SELECT company_id AS companyId, vacancy_application_id AS vacancyApplicationId, worker_id AS workerId,
                   vacancy_type AS vacancyType,
                   COUNT(DISTINCT credit_date) FILTER (WHERE has_original AND top_up > 0) AS toppedUpDays,
                   COALESCE(SUM(top_up), 0) AS topUpTotal,
                   COUNT(DISTINCT credit_date) FILTER (WHERE has_original AND below_now) AS belowMinimumDays
            FROM chain
            GROUP BY company_id, vacancy_application_id, worker_id, vacancy_type
            HAVING COALESCE(SUM(top_up), 0) <> 0
                OR COUNT(*) FILTER (WHERE has_original AND below_now) > 0
            """;

    /**
     * The minimum-wage report (payroll redesign step 2g, plan §18 BA): for each worker and assignment with credits paid
     * in one payroll month (its 1st day), the days the engine topped up to the minimum wage, the top-up money, and the
     * Piece Rate days that stayed below it (the top-up switch is Off). Read like the salary sheet: by payroll month,
     * a day counted only from its original credit paid in the month, the original and its corrections paid in the
     * month summed (a day corrected so it no longer needs a top-up drops out). The "below" flag is the newest of
     * those rows'. A correction paid in a later month to an earlier day adds its money only. FORFEITED credits (a
     * failed unpaid trial), month-end adjustments and ROUNDING lines are left out; HELD credits count. A worker with
     * nothing to show has no row. Uses {@code idx_payroll_credit_payroll_month_company}.
     */
    @Query(value = MIN_WAGE_ROWS_HEAD + MIN_WAGE_ROWS_TAIL, nativeQuery = true)
    List<MinWageRow> findMinWageRows(@Param("payrollMonth") LocalDate payrollMonth);

    /** {@link #findMinWageRows} for one company. */
    @Query(value = MIN_WAGE_ROWS_HEAD + "      AND c.company_id = :companyId\n" + MIN_WAGE_ROWS_TAIL,
            nativeQuery = true)
    List<MinWageRow> findMinWageRowsOfCompany(@Param("payrollMonth") LocalDate payrollMonth,
                                              @Param("companyId") UUID companyId);

    /** One worker on one assignment in the minimum-wage report ({@link #findMinWageRows}). */
    interface MinWageRow {

        UUID getCompanyId();

        UUID getVacancyApplicationId();

        UUID getWorkerId();

        /** The vacancy type's name ({@code PayStructureType}). */
        String getVacancyType();

        /** The dates whose day credit, with its corrections paid in the month, carries a top-up above 0. */
        Long getToppedUpDays();

        /** The top-up money paid in the month, corrections included (6 decimals). */
        BigDecimal getTopUpTotal();

        /** The dates whose day credit is still flagged below the minimum wage (Piece Rate, not topped up). */
        Long getBelowMinimumDays();
    }

    /** One worker's day count on the salary sheet ({@link #countSalarySheetDays}, plan §18 AS-64). */
    interface WorkerDays {

        UUID getWorkerId();

        /** The dates counted as days: each a DAY or SALARY_DAY credit whose same-month chain nets above zero. */
        Long getCreditDays();
    }

    /** One credit's type, by id ({@link #findCreditTypesOf}). */
    interface CreditTypeOf {

        UUID getId();

        CreditType getCreditType();
    }

    /**
     * One row of the corrections list ({@link #findCorrectionRows}, plan §18 AS-65): one correction header in one
     * payroll month. Spring Data fills it from the query's column aliases; amounts are the exact 6-decimal sums.
     */
    interface CorrectionRow {

        UUID getPayrollCorrectionId();

        /** What asked for the correction: an attendance correction, or a late government notice's arrears (V85). */
        CorrectionSource getSource();

        /** The late notice an arrears correction was posted for; {@code null} for an attendance correction. */
        UUID getStatutoryCategoryVersionId();

        /** The month the row's correction credits are paid in (its 1st day). */
        LocalDate getPayrollMonth();

        UUID getCompanyId();

        UUID getVacancyApplicationId();

        UUID getWorkerId();

        /** The corrected day (the header's credit date, the work date of every credit of the header). */
        LocalDate getWorkDate();

        String getReason();

        /** What changed, as attendance wrote it (AS-61); empty for a header written without one. */
        String getChangeSummary();

        UUID getRequestedByAdminId();

        UUID getApprovedByAdminId();

        Boolean getSelfApproved();

        /** When the correction was posted (the header's creation time). */
        Instant getPostedAt();

        /** The status the row's credits share (a header's credits of one month move together); null if they don't. */
        PayrollCreditStatus getStatus();

        /** How many of the header's correction credits are paid in this month. */
        Long getCreditCount();

        BigDecimal getGrossChange();

        BigDecimal getNetChange();

        /** The sum of the net of the row's RELEASED credits that are below zero, as a positive amount (0 when none). */
        BigDecimal getToRecover();
    }

    /**
     * How many credits a late notice reaches back to, and for how many different workers and companies
     * ({@link #countCreditedWithStatutory}, {@link #countCreditedWithMinimumWage}).
     */
    interface CreditReach {

        Long getCredits();

        Long getWorkers();

        Long getCompanies();
    }

    /** One (company, payroll month) pair; the month is its 1st day. */
    interface CompanyMonth {

        UUID getCompanyId();

        LocalDate getPayrollMonth();
    }

    /**
     * One company on the month overview ({@link #findMonthOverview}). Spring Data fills it from the query's column
     * aliases.
     */
    interface MonthOverviewRow {

        UUID getCompanyId();

        /** The month's {@code PayrollMonthCloseState} name; OPEN also when the company has no close row for it. */
        String getState();

        /** When the month was released (its earnings closed); empty while OPEN. */
        Instant getEarningsClosedAt();

        /** The admin who released it; empty while OPEN and when the system (the nightly release) did. */
        UUID getEarningsClosedByAdminId();

        /** When the month was fully closed; empty until then. */
        Instant getFullyClosedAt();

        /**
         * The Pending net: each worker's month total rounded up to the paisa as the salary sheet does (3 decimals half
         * up first), then added up (2 decimals).
         */
        BigDecimal getPendingNet();

        /** The Released net, worked out the same way (2 decimals). */
        BigDecimal getReleasedNet();

        /** How many of the month's credits are PENDING. */
        Long getPendingCredits();
    }
}
