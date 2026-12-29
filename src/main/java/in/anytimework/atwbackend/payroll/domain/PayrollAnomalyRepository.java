package in.anytimework.atwbackend.payroll.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PayrollAnomalyRepository extends JpaRepository<PayrollAnomaly, UUID>, JpaSpecificationExecutor<PayrollAnomaly> {

    /**
     * Raises a worker-level anomaly (no credit: MISSING_UAN, MISSING_ESIC, MISSING_DOB) unless the same one is already
     * open for the worker; the partial unique index {@code uq_payroll_anomaly_open_worker_level} makes this safe when
     * two credits raise it at the same moment. 1 when it was added, 0 when it was already open.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "INSERT INTO payroll_anomaly (id, worker_id, company_id, payroll_credit_id, anomaly_type, detected_at, "
            + "details, resolved, created_at, updated_at, created_by, version) "
            + "VALUES (gen_random_uuid(), :workerId, :companyId, NULL, :anomalyType, :detectedAt, :details, FALSE, "
            + "now(), now(), 'system', 0) "
            + "ON CONFLICT (worker_id, anomaly_type) WHERE resolved = FALSE AND payroll_credit_id IS NULL DO NOTHING",
            nativeQuery = true)
    int raiseWorkerLevelOnce(@Param("workerId") UUID workerId, @Param("companyId") UUID companyId,
                             @Param("anomalyType") String anomalyType, @Param("detectedAt") Instant detectedAt,
                             @Param("details") String details);

    /** Locked read-then-write for {@code PayrollAnomalyService.resolve} - same reasoning as every other {@code findByIdForUpdate} in this codebase. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from PayrollAnomaly a where a.id = :id")
    Optional<PayrollAnomaly> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Whether the late notice already flagged this credit {@code ARREARS_NOT_AUTOMATIC}, resolved or not (plan §18
     * AT-2): a notice raises it once per credit, so its later passes (the nightly one that looks at its days once more,
     * or a re-run after a failed day) never raise again what staff already settled. Served by the partial unique index
     * {@code uq_payroll_anomaly_late_notice_credit} (V85).
     */
    boolean existsByStatutoryCategoryVersionIdAndPayrollCreditId(UUID statutoryCategoryVersionId, UUID payrollCreditId);

    /**
     * Whether this credit already has an anomaly of this kind, resolved or not: a credit-level anomaly that a day can
     * raise again each time it is sent (FESTIVAL_OUTSIDE_LIMITS, step 2f) is raised once.
     */
    boolean existsByPayrollCreditIdAndAnomalyType(UUID payrollCreditId, PayrollAnomalyType anomalyType);

    // ======================================================================== MONTH_NET_NEGATIVE (plan §18 AS-62)

    /**
     * The worker's payable net for one payroll month (plan §18 AS-62): the exact sum of {@code net_amount} over their
     * PENDING and RELEASED credits of that month, at every company (TR-PAY-30). HELD and FORFEITED credits are left
     * out, and nothing is rounded; 0 when there is no such credit. Read by
     * {@code idx_payroll_credit_worker_payroll_month} (V79). A native query reads only what is in the database: the
     * caller flushes its pending credits first.
     *
     * @param payrollMonth the month, as its 1st day
     */
    @Query(value = "SELECT COALESCE(SUM(net_amount), 0) FROM payroll_credit "
            + "WHERE worker_id = :workerId AND payroll_month = :payrollMonth AND status IN ('PENDING', 'RELEASED')",
            nativeQuery = true)
    BigDecimal sumPayableNet(@Param("workerId") UUID workerId, @Param("payrollMonth") LocalDate payrollMonth);

    /**
     * Raises a MONTH_NET_NEGATIVE for one worker's payroll month unless one is already open for it; the partial unique
     * index {@code uq_payroll_anomaly_open_month_net} (V84) makes this safe when two postings raise it at the same
     * moment. The row names the credit whose posting took the month below zero and that credit's company. 1 when it
     * was added, 0 when one was already open (which keeps the credit it named).
     *
     * @param periodMonth the month, as its 1st day
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "INSERT INTO payroll_anomaly (id, worker_id, company_id, payroll_credit_id, anomaly_type, "
            + "detected_at, details, resolved, period_month, created_at, updated_at, created_by, version) "
            + "VALUES (gen_random_uuid(), :workerId, :companyId, :payrollCreditId, 'MONTH_NET_NEGATIVE', :detectedAt, "
            + ":details, FALSE, :periodMonth, now(), now(), 'system', 0) "
            + "ON CONFLICT (worker_id, period_month) WHERE resolved = FALSE AND anomaly_type = 'MONTH_NET_NEGATIVE' "
            + "DO NOTHING",
            nativeQuery = true)
    int raiseMonthNetOnce(@Param("workerId") UUID workerId, @Param("companyId") UUID companyId,
                          @Param("payrollCreditId") UUID payrollCreditId, @Param("periodMonth") LocalDate periodMonth,
                          @Param("detectedAt") Instant detectedAt, @Param("details") String details);

    /**
     * Resolves the open MONTH_NET_NEGATIVE of one worker's payroll month by itself (plan §18 AS-62): no admin, the note
     * says why. One UPDATE that also moves the row's version on, so two postings resolving it at once never fail on the
     * version (the second finds nothing open); the same transition as {@link PayrollAnomaly#resolveAutomatically}. A
     * row already loaded in this persistence context keeps its old state in memory: don't change it afterwards. 1 when
     * one was resolved, 0 when none was open.
     *
     * @param periodMonth the month, as its 1st day
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "UPDATE payroll_anomaly SET resolved = TRUE, resolved_at = :resolvedAt, resolution_note = :note, "
            + "updated_at = :resolvedAt, updated_by = 'system', version = version + 1 "
            + "WHERE worker_id = :workerId AND period_month = :periodMonth AND anomaly_type = 'MONTH_NET_NEGATIVE' "
            + "AND resolved = FALSE",
            nativeQuery = true)
    int resolveOpenMonthNet(@Param("workerId") UUID workerId, @Param("periodMonth") LocalDate periodMonth,
                            @Param("resolvedAt") Instant resolvedAt, @Param("note") String note);

    /** The open MONTH_NET_NEGATIVE of one worker's payroll month ({@code periodMonth} = its 1st day), if any. */
    @Query("select a from PayrollAnomaly a where a.workerId = :workerId and a.periodMonth = :periodMonth "
            + "and a.anomalyType = in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType.MONTH_NET_NEGATIVE "
            + "and a.resolved = false")
    Optional<PayrollAnomaly> findOpenMonthNet(@Param("workerId") UUID workerId,
                                              @Param("periodMonth") LocalDate periodMonth);

    /**
     * The worker-months the nightly month-net step re-checks (plan §18 AS-62), each once, oldest month first: every
     * month with an open MONTH_NET_NEGATIVE, and every (worker, payroll month) with a credit created or changed at or
     * after {@code touchedSince}. Each row carries the month's payable net (summed as {@link #sumPayableNet} does), its
     * newest PENDING or RELEASED credit with that credit's company, and whether a MONTH_NET_NEGATIVE is open, so the
     * step needs no read per month. The credits are picked by {@code updated_at}, which every insert and update stamps,
     * not {@code created_at}: a trial's release makes HELD credits payable, changing a month's net without creating a
     * credit (the 2a-2 review). They are found through {@code idx_payroll_credit_updated_at}; the open anomalies
     * through {@code uq_payroll_anomaly_open_month_net}. A month release also moves {@code updated_at}, which only adds
     * months whose net it didn't change.
     */
    @Query(value = """
            SELECT m.worker_id AS workerId, m.payroll_month AS payrollMonth,
                   COALESCE(net.amount, 0) AS payableNet,
                   newest.id AS newestCreditId, newest.company_id AS newestCompanyId,
                   EXISTS (SELECT 1 FROM payroll_anomaly a
                           WHERE a.worker_id = m.worker_id AND a.period_month = m.payroll_month
                             AND a.anomaly_type = 'MONTH_NET_NEGATIVE' AND a.resolved = FALSE) AS openAnomaly
            FROM (
                SELECT c.worker_id, c.payroll_month
                FROM payroll_credit c
                WHERE c.updated_at >= :touchedSince
                UNION
                SELECT a.worker_id, a.period_month
                FROM payroll_anomaly a
                WHERE a.anomaly_type = 'MONTH_NET_NEGATIVE' AND a.resolved = FALSE
            ) m
            LEFT JOIN LATERAL (
                SELECT SUM(c.net_amount) AS amount
                FROM payroll_credit c
                WHERE c.worker_id = m.worker_id AND c.payroll_month = m.payroll_month
                  AND c.status IN ('PENDING', 'RELEASED')
            ) net ON TRUE
            LEFT JOIN LATERAL (
                SELECT c.id, c.company_id
                FROM payroll_credit c
                WHERE c.worker_id = m.worker_id AND c.payroll_month = m.payroll_month
                  AND c.status IN ('PENDING', 'RELEASED')
                ORDER BY c.created_at DESC, c.id DESC
                LIMIT 1
            ) newest ON TRUE
            ORDER BY m.payroll_month, m.worker_id
            """, nativeQuery = true)
    List<MonthNetCandidate> findMonthNetCandidates(@Param("touchedSince") Instant touchedSince);

    /** One worker-month the nightly month-net step re-checks ({@link #findMonthNetCandidates}). */
    interface MonthNetCandidate {

        UUID getWorkerId();

        /** The payroll month, as its 1st day. */
        LocalDate getPayrollMonth();

        /** The month's payable net, exact; 0 when it has no PENDING or RELEASED credit. */
        BigDecimal getPayableNet();

        /** The month's newest PENDING or RELEASED credit; null when it has none. */
        UUID getNewestCreditId();

        /** That credit's company; null when it has none. */
        UUID getNewestCompanyId();

        /** Whether the month has an open MONTH_NET_NEGATIVE. */
        Boolean getOpenAnomaly();
    }
}
