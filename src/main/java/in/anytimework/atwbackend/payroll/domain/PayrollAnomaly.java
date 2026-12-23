package in.anytimework.atwbackend.payroll.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;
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
 */
@Getter
@Entity
@Table(name = "payroll_anomaly")
public class PayrollAnomaly extends BaseEntity {

    @Column(name = "worker_id", nullable = false)
    private UUID workerId;

    @Column(name = "company_id", nullable = false)
    private UUID companyId;

    @Column(name = "payroll_credit_id")
    private UUID payrollCreditId;

    @Enumerated(EnumType.STRING)
    @Column(name = "anomaly_type", nullable = false, length = 20)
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

    /** @throws IllegalStateException if already resolved - {@code PayrollAnomalyService} checks this itself first; a defensive backstop, same convention as {@code PayrollMonthClose}'s own state-transition guards. */
    public void resolve(UUID resolvedByAdminId, Instant resolvedAt, String resolutionNote) {
        if (resolved) {
            throw new IllegalStateException("This anomaly is already resolved.");
        }
        this.resolved = true;
        this.resolvedByAdminId = resolvedByAdminId;
        this.resolvedAt = resolvedAt;
        this.resolutionNote = resolutionNote;
    }
}
