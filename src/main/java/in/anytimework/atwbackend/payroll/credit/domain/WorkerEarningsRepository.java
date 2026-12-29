package in.anytimework.atwbackend.payroll.credit.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * One worker's credits as the wallet reads them ({@code payroll.application.WorkerEarningsLookupImpl}, wallet build
 * D2): the month sums its balance is built from, and its Earnings page. Read-only.
 *
 * <p>Deliberately a plain {@link Repository} of its own, not more methods on {@link PayrollCreditRepository}: the
 * wallet's reads stay apart from the credit writers' repository (payroll step 2c is changing that one). Both queries
 * are native and start from {@code worker_id}, which {@code idx_payroll_credit_worker_payroll_month} (worker_id,
 * payroll_month, credit_date) serves.</p>
 */
public interface WorkerEarningsRepository extends Repository<PayrollCredit, UUID> {

    /**
     * The worker's exact 6-decimal net by payroll month, across every company: one sum for each status that counts
     * (RELEASED, PENDING, HELD), each 0 when the month has none. FORFEITED credits are left out. No row at all for a
     * worker with no such credits, or an unknown id.
     */
    @Query(value = """
            SELECT payroll_month AS payrollMonth,
                   COALESCE(SUM(net_amount) FILTER (WHERE status = 'RELEASED'), 0) AS released,
                   COALESCE(SUM(net_amount) FILTER (WHERE status = 'PENDING'), 0)  AS pending,
                   COALESCE(SUM(net_amount) FILTER (WHERE status = 'HELD'), 0)     AS held
            FROM payroll_credit
            WHERE worker_id = :workerId AND status IN ('RELEASED', 'PENDING', 'HELD')
            GROUP BY payroll_month
            """, nativeQuery = true)
    List<MonthNet> sumNetByPayrollMonth(@Param("workerId") UUID workerId);

    /**
     * One page of the worker's credits in these statuses, newest first: by credit date, then created time, then id,
     * all descending. The id makes the order total, so paging never repeats or skips a credit.
     *
     * @param statuses     the {@link PayrollCreditStatus} names to return; never empty
     * @param payrollMonth only the credits paid in this month (its 1st day), or {@code null} for every month
     * @param pageable     the page; pass it unsorted (the order is fixed by the query)
     */
    @Query(value = """
            SELECT c.id AS creditId,
                   c.credit_date AS creditDate,
                   c.payroll_month AS payrollMonth,
                   c.company_id AS companyId,
                   c.credit_type AS creditType,
                   c.status AS status,
                   c.net_amount AS netAmount,
                   c.released_at AS releasedAt,
                   c.release_kind AS releaseKind,
                   c.trial AS trial
            FROM payroll_credit c
            WHERE c.worker_id = :workerId
              AND c.status IN (:statuses)
              AND (CAST(:payrollMonth AS date) IS NULL OR c.payroll_month = CAST(:payrollMonth AS date))
            ORDER BY c.credit_date DESC, c.created_at DESC, c.id DESC
            """,
            countQuery = """
            SELECT COUNT(*)
            FROM payroll_credit c
            WHERE c.worker_id = :workerId
              AND c.status IN (:statuses)
              AND (CAST(:payrollMonth AS date) IS NULL OR c.payroll_month = CAST(:payrollMonth AS date))
            """,
            nativeQuery = true)
    Page<EarningRow> findEarnings(@Param("workerId") UUID workerId, @Param("statuses") Collection<String> statuses,
                                  @Param("payrollMonth") LocalDate payrollMonth, Pageable pageable);

    /** One payroll month's sums ({@link #sumNetByPayrollMonth}). Spring Data fills it from the column aliases. */
    interface MonthNet {

        /** The month, as its 1st day. */
        LocalDate getPayrollMonth();

        /** The exact net of the month's RELEASED credits; 0 when none. */
        BigDecimal getReleased();

        /** The exact net of the month's PENDING credits; 0 when none. */
        BigDecimal getPending();

        /** The exact net of the month's HELD credits; 0 when none. */
        BigDecimal getHeld();
    }

    /** One credit of the Earnings page ({@link #findEarnings}). Spring Data fills it from the column aliases. */
    interface EarningRow {

        UUID getCreditId();

        LocalDate getCreditDate();

        /** The month it is paid in, as its 1st day. */
        LocalDate getPayrollMonth();

        UUID getCompanyId();

        /** Its {@link CreditType} name. */
        String getCreditType();

        /** Its money state ({@link PayrollCreditStatus} name). */
        String getStatus();

        /** Its net, either sign, at the stored scale (6). */
        BigDecimal getNetAmount();

        /** When it was released; {@code null} until it is. */
        Instant getReleasedAt();

        /** How it was released ({@link ReleaseKind} name); {@code null} until it is. */
        String getReleaseKind();

        Boolean getTrial();
    }
}
