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
 * §18 AS): the partial unique index {@code uq_payroll_credit_app_date_type}, which leaves corrections out, can only
 * serve a query that spells {@code credit_type <> 'CORRECTION'}, and none of these does.</p>
 *
 * <p><b>Corrections</b> (plan §18 AS) are credits too, so every read here sees them with their originals: a day's
 * credits, the credited days, the HELD and PENDING credits of an assignment, and the month totals (a correction's
 * amounts are signed, so the sums are what is owed).</p>
 */
public interface PayrollCreditRepository extends JpaRepository<PayrollCredit, UUID>, JpaSpecificationExecutor<PayrollCredit> {

    /**
     * The credit types an assignment already has on a day (the sweep never makes the same type twice; a CORRECTION in
     * the list is never one the sweep makes). Uses {@code idx_payroll_credit_app_date}.
     */
    @Query("select c.creditType from PayrollCredit c where c.vacancyApplicationId = :vacancyApplicationId "
            + "and c.creditDate = :creditDate")
    List<CreditType> findCreditTypes(@Param("vacancyApplicationId") UUID vacancyApplicationId,
                                     @Param("creditDate") LocalDate creditDate);

    /**
     * Whether an assignment has any credit on a day, of any type and in any status: such a day is credited and its
     * attendance is locked (plan §18 AJ-16). A correction keeps its original's day, so it never credits a day on its
     * own. Uses {@code idx_payroll_credit_app_date}.
     */
    boolean existsByVacancyApplicationIdAndCreditDate(UUID vacancyApplicationId, LocalDate creditDate);

    /**
     * The credited days of some assignments between two dates (both included), one row per (assignment, date) however
     * many credits the day has: any type, any status. Uses {@code idx_payroll_credit_app_date}.
     */
    @Query("select distinct new in.anytimework.atwbackend.payroll.credit.domain.CreditedDay(c.vacancyApplicationId, "
            + "c.creditDate) from PayrollCredit c where c.vacancyApplicationId in :vacancyApplicationIds "
            + "and c.creditDate between :from and :to")
    List<CreditedDay> findCreditedDays(@Param("vacancyApplicationIds") Collection<UUID> vacancyApplicationIds,
                                       @Param("from") LocalDate from, @Param("to") LocalDate to);

    /**
     * One assignment's day chain (plan §18 AS): every credit of the day, the originals and their corrections, of any
     * type and in any status, oldest first (ties by id, so the order is the same on every read). What is already posted
     * for an original is the original plus its corrections ({@link PayrollCredit#getCorrectsCreditId()}); the credits
     * of one correction header are those with its {@link PayrollCredit#getPayrollCorrectionId()}. Uses
     * {@code idx_payroll_credit_app_date}.
     */
    @Query("select c from PayrollCredit c where c.vacancyApplicationId = :assignmentId and c.creditDate = :date "
            + "order by c.createdAt asc, c.id asc")
    List<PayrollCredit> findDayChain(@Param("assignmentId") UUID assignmentId, @Param("date") LocalDate date);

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
     * (plan §18 AJ-17). Pending and Released split the net by money state (plan §18 AR-12). Uses
     * {@code idx_payroll_credit_payroll_month_company}.
     */
    @Query("select c.workerId as workerId, count(distinct c.creditDate) as creditDays, sum(c.grossAmount) as gross, "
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
     * One worker's summed credit totals ({@link #sumByWorker}); amounts are the exact 6-decimal sums.
     * Spring Data fills it from the query's column aliases.
     */
    interface WorkerTotals {

        UUID getWorkerId();

        /**
         * The number of distinct credit (work) dates (a worked week-off's two credits count as one day). A late day
         * paid in this month counts too, and so does the work date of a correction paid in this month (plan §18 AS), so
         * it can be more than the days of the month.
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
