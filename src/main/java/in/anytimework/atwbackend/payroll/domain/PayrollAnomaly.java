package in.anytimework.atwbackend.payroll.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Objects;
import java.util.UUID;

/**
 * One Sec 9.5 anomaly-worklist entry: "payroll never stops" - a condition the credit writer
 * ({@code payroll.credit.application.PayrollCreditService}) noticed while computing a credit, surfaced here
 * for an admin to review/fix on their own time, never a reason to reject or delay the credit itself (the
 * credit is always created in full regardless of what gets flagged here).
 *
 * <p>{@link #payrollCreditId} is NULLABLE: {@link PayrollAnomalyType#MISSING_UAN}, {@code MISSING_ESIC} and
 * {@code MISSING_DOB} are WORKER-level facts (true or false regardless of which credit happened to notice
 * them first), so they carry no credit and are raised with
 * {@link PayrollAnomalyRepository#raiseWorkerLevelOnce}: at most one open entry per worker and type, kept so
 * by a partial unique index even when two credits raise it at the same moment - re-flagging the same missing
 * number every single day would make the worklist noise, not signal. {@link PayrollAnomalyType#NEGATIVE_NET}/
 * {@code DEDUCTION_CAPPED} are genuinely per-credit events and always carry it.</p>
 *
 * <p>{@link PayrollAnomalyType#MONTH_NET_NEGATIVE} (plan §18 AS-62) is about one worker's payroll month, named by
 * {@link #periodMonth} (the 1st of the month; null on every other kind). It names the credit whose posting took the
 * month below zero, and it is raised with {@link PayrollAnomalyRepository#raiseMonthNetOnce}: at most one open per
 * worker and month, by a partial unique index. It resolves by itself, with no admin, once the month's net is back at
 * zero or more ({@link #resolveAutomatically}); an admin never resolves it by hand ({@link #resolve} refuses).</p>
 *
 * <p>{@link PayrollAnomalyType#ARREARS_NOT_AUTOMATIC} (plan §18 AT-2) names the credit whose late-notice arrears payroll
 * couldn't work out and the late notice, by {@link #statutoryCategoryVersionId} (null on every other kind). A notice
 * raises it once per credit, resolved or not ({@link #arrearsNotAutomatic}; the partial unique index
 * {@code uq_payroll_anomaly_late_notice_credit}); an admin resolves it once the credit's arrears are settled by hand.</p>
 */
@Getter
@Entity
@Table(name = "payroll_anomaly")
public class PayrollAnomaly extends BaseEntity {

    /** The longest {@code details} and {@code resolution_note} the table keeps (VARCHAR(500)). */
    public static final int TEXT_MAX_LENGTH = 500;

    @Column(name = "worker_id", nullable = false)
    private UUID workerId;

    @Column(name = "company_id", nullable = false)
    private UUID companyId;

    @Column(name = "payroll_credit_id")
    private UUID payrollCreditId;

    @Enumerated(EnumType.STRING)
    @Column(name = "anomaly_type", nullable = false, length = 30)
    private PayrollAnomalyType anomalyType;

    @Column(name = "detected_at", nullable = false)
    private Instant detectedAt;

    @Column(name = "details", length = 500)
    private String details;

    @Column(name = "resolved", nullable = false)
    private boolean resolved;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolved_by_admin_id")
    private UUID resolvedByAdminId;

    @Column(name = "resolution_note", length = 500)
    private String resolutionNote;

    /**
     * The payroll month a {@link PayrollAnomalyType#MONTH_NET_NEGATIVE} is about, as its 1st day; null on every other
     * kind (the table's {@code chk_payroll_anomaly_period_month} holds both, plan §18 AS-62).
     */
    @Column(name = "period_month", updatable = false)
    private LocalDate periodMonth;

    /**
     * The late government notice an {@link PayrollAnomalyType#ARREARS_NOT_AUTOMATIC} is about (its statutory category
     * version id); null on every other kind (the table's {@code chk_payroll_anomaly_late_notice} holds both, plan §18
     * AT-2).
     */
    @Column(name = "statutory_category_version_id", updatable = false)
    private UUID statutoryCategoryVersionId;

    protected PayrollAnomaly() {
        // required by JPA
    }

    public PayrollAnomaly(UUID workerId, UUID companyId, UUID payrollCreditId, PayrollAnomalyType anomalyType,
                          Instant detectedAt, String details) {
        this.workerId = workerId;
        this.companyId = companyId;
        this.payrollCreditId = payrollCreditId;
        this.anomalyType = anomalyType;
        this.detectedAt = detectedAt;
        this.details = details;
        this.resolved = false;
    }

    /**
     * A {@link PayrollAnomalyType#MONTH_NET_NEGATIVE} for one worker's payroll month (plan §18 AS-62), naming the
     * credit whose posting took the month below zero and that credit's company. The month-net check raises it with
     * {@link PayrollAnomalyRepository#raiseMonthNetOnce} instead (one open per worker and month even when two postings
     * raise it at once); this builds the same row for code that saves it directly, such as tests.
     */
    public static PayrollAnomaly monthNetNegative(UUID workerId, UUID companyId, UUID triggeringCreditId,
                                                  YearMonth month, Instant detectedAt, String details) {
        PayrollAnomaly anomaly = new PayrollAnomaly(workerId, companyId, triggeringCreditId,
                PayrollAnomalyType.MONTH_NET_NEGATIVE, detectedAt, details);
        anomaly.periodMonth = month.atDay(1);
        return anomaly;
    }

    /**
     * An {@link PayrollAnomalyType#ARREARS_NOT_AUTOMATIC} (plan §18 AT-2): the credit's arrears for the late notice
     * weren't worked out automatically (no row of the credit gets them), so staff settle them by hand. The poster checks first that
     * the notice hasn't flagged the credit already ({@link PayrollAnomalyRepository#existsByStatutoryCategoryVersionIdAndPayrollCreditId}),
     * under the assignment's lock.
     *
     * @param lateNoticeVersionId the late notice (its statutory category version id)
     */
    public static PayrollAnomaly arrearsNotAutomatic(UUID workerId, UUID companyId, UUID creditId,
                                                     UUID lateNoticeVersionId, Instant detectedAt, String details) {
        PayrollAnomaly anomaly = new PayrollAnomaly(workerId, companyId, Objects.requireNonNull(creditId, "creditId"),
                PayrollAnomalyType.ARREARS_NOT_AUTOMATIC, detectedAt, details);
        anomaly.statutoryCategoryVersionId = Objects.requireNonNull(lateNoticeVersionId, "lateNoticeVersionId");
        return anomaly;
    }

    /**
     * {@code text} as {@code details} and {@code resolution_note} keep it: whole when it fits, else cut to
     * {@value #TEXT_MAX_LENGTH} characters, the last one "…". Null stays null.
     */
    public static String fitText(String text) {
        if (text == null || text.length() <= TEXT_MAX_LENGTH) {
            return text;
        }
        return text.substring(0, TEXT_MAX_LENGTH - 1) + "…";
    }

    /** {@link #periodMonth} as a month; null on every kind but {@link PayrollAnomalyType#MONTH_NET_NEGATIVE}. */
    public YearMonth getPeriodYearMonth() {
        return periodMonth == null ? null : YearMonth.from(periodMonth);
    }

    /**
     * An admin resolves the anomaly by hand.
     *
     * @throws IllegalStateException if already resolved, or for a {@link PayrollAnomalyType#MONTH_NET_NEGATIVE},
     *                               which resolves only by itself (plan §18 AS-62) - {@code PayrollAnomalyService}
     *                               checks both itself first and answers 422; a defensive backstop, same convention as
     *                               {@code PayrollMonthClose}'s own state-transition guards
     */
    public void resolve(UUID resolvedByAdminId, Instant resolvedAt, String resolutionNote) {
        if (resolved) {
            throw new IllegalStateException("This anomaly is already resolved.");
        }
        if (anomalyType == PayrollAnomalyType.MONTH_NET_NEGATIVE) {
            throw new IllegalStateException("A MONTH_NET_NEGATIVE anomaly resolves by itself, never by hand.");
        }
        this.resolved = true;
        this.resolvedByAdminId = resolvedByAdminId;
        this.resolvedAt = resolvedAt;
        this.resolutionNote = resolutionNote;
    }

    /**
     * Resolves a {@link PayrollAnomalyType#MONTH_NET_NEGATIVE} by itself, once the month's net is back at zero or more
     * (plan §18 AS-62): no admin is recorded, and the note says why. The month-net check makes the same change with one
     * UPDATE ({@link PayrollAnomalyRepository#resolveOpenMonthNet}), so that two postings resolving the same row at
     * once never fail on its version; this is that transition on a loaded row.
     *
     * @throws IllegalStateException for any other kind (an admin resolves those), or if already resolved
     */
    public void resolveAutomatically(Instant now, String note) {
        if (anomalyType != PayrollAnomalyType.MONTH_NET_NEGATIVE) {
            throw new IllegalStateException("Only a MONTH_NET_NEGATIVE anomaly resolves by itself.");
        }
        if (resolved) {
            throw new IllegalStateException("This anomaly is already resolved.");
        }
        this.resolved = true;
        this.resolvedByAdminId = null;
        this.resolvedAt = now;
        this.resolutionNote = fitText(note);
    }
}
