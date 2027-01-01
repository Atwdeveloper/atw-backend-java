package in.anytimework.atwbackend.attendance.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.LocalDate;
import java.util.UUID;

/**
 * One company's check-in grace window and per-condition (late-arrival/overtime/week-off-work)
 * approval-routing mode - effective-dated, but DELIBERATELY NOT a full {@code ACTIVE}/{@code INACTIVE}
 * versioned history like {@code payroll.settings.domain.PayrollSetting} (see this class's own
 * Javadoc below for the judgment call and why).
 *
 * <p><strong>Judgment call - why this is a LIGHTER effective-dated shape than the payroll settings (the old
 * PayrollRate, dropped by V70, and today's Payroll Settings),
 * not a full copy of them.</strong> The governing spec requires exactly one thing: a change a company makes
 * to its own grace/approval-mode setting must take effect "from the next day only" - today's (and every
 * already-elapsed day's) attendance computations must keep using whatever was in force when that day
 * happened, even after the company saves a change. That alone requires SOME notion of "effective as of
 * date X", which a single mutable row with no history could not express. But the payroll settings'
 * fuller shape exists to support a DIFFERENT, ADDITIONAL need this table never has: an admin picking an
 * ARBITRARY historical/future {@code effectiveFrom} date, and a separate {@code ACTIVE}/{@code INACTIVE}
 * toggle so a past correction can be deactivated without deleting it. Here, {@code effectiveFrom} is NEVER
 * admin-supplied - {@code AttendanceSettingService.update} always computes it internally as "tomorrow,
 * relative to the clock" (see that method's own Javadoc), so there is no arbitrary-date entry workflow to
 * support, and therefore no "this past entry was a mistake, deactivate it" workflow either (the only way
 * to change anything is to schedule a new value for tomorrow - never a backdated correction). A plain
 * {@code UNIQUE(company_id, effective_from)} with no status column is therefore the simplest shape that is
 * still fully correct for the one real workflow this table serves; adding {@code ACTIVE}/{@code INACTIVE}
 * on top would be unused ceremony copied from a different table's different problem. {@code
 * AttendanceSettingRepository}'s own "latest row at or before this date" resolution is the exact same
 * query shape {@code PayrollRateRepository} uses, minus the status filter.</p>
 *
 * <p>{@code gracePeriodMinutes} is bounded, at write time, by the admin-configured
 * {@code PayrollSettingKey.GRACE_PERIOD_MIN_MINUTES}/{@code GRACE_PERIOD_MAX_MINUTES} platform-wide range
 * (see {@code AttendanceSettingService}) - NOT a column-level CHECK here, since that range is itself
 * effective-dated admin data, not a fixed constant this table's own DDL could express. A company with no
 * row at all yet (never customized its setting) falls back to
 * {@code PayrollSettingKey.GRACE_PERIOD_DEFAULT_MINUTES}, {@link ApprovalMode#MANUAL} for overtime (plan §18
 * AJ-11) and {@link ApprovalMode#AUTO} for the other three modes - see {@code AttendanceSettingService#getEffective}.</p>
 */
@Getter
@Entity
@Table(name = "attendance_setting")
public class AttendanceSetting extends BaseEntity {

    @Column(name = "company_id", nullable = false)
    private UUID companyId;

    @Column(name = "grace_minutes", nullable = false)
    private int graceMinutes;

    @Enumerated(EnumType.STRING)
    @Column(name = "late_arrival_approval_mode", nullable = false, length = 10)
    private ApprovalMode lateArrivalApprovalMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "overtime_approval_mode", nullable = false, length = 10)
    private ApprovalMode overtimeApprovalMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "week_off_work_approval_mode", nullable = false, length = 10)
    private ApprovalMode weekOffWorkApprovalMode;

    /** Normal days (plan §18 AJ-12): AUTO credits a punched day at check-out; MANUAL makes each one wait for approval. */
    @Enumerated(EnumType.STRING)
    @Column(name = "normal_day_approval_mode", nullable = false, length = 10)
    private ApprovalMode normalDayApprovalMode;

    /** Never admin-supplied directly - always "tomorrow" relative to the clock at write time. See class Javadoc. */
    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    protected AttendanceSetting() {
        // required by JPA
    }

    public AttendanceSetting(UUID companyId, int graceMinutes, ApprovalMode lateArrivalApprovalMode,
                             ApprovalMode overtimeApprovalMode, ApprovalMode weekOffWorkApprovalMode,
                             ApprovalMode normalDayApprovalMode, LocalDate effectiveFrom) {
        this.companyId = companyId;
        this.graceMinutes = graceMinutes;
        this.lateArrivalApprovalMode = lateArrivalApprovalMode;
        this.overtimeApprovalMode = overtimeApprovalMode;
        this.weekOffWorkApprovalMode = weekOffWorkApprovalMode;
        this.normalDayApprovalMode = normalDayApprovalMode;
        this.effectiveFrom = effectiveFrom;
    }

    /**
     * In-place correction of an existing "pending for tomorrow" row - see
     * {@code AttendanceSettingService.update}'s own Javadoc for why a second update on the same day edits
     * this row rather than inserting a duplicate (both would otherwise collide on
     * {@code uq_attendance_setting_company_effective}, since both compute the identical {@code
     * effectiveFrom}). Never changes {@code companyId}/{@code effectiveFrom} - only the five substantive
     * fields.
     */
    public void applyScheduledChange(int graceMinutes, ApprovalMode lateArrivalApprovalMode,
                                     ApprovalMode overtimeApprovalMode, ApprovalMode weekOffWorkApprovalMode,
                                     ApprovalMode normalDayApprovalMode) {
        this.graceMinutes = graceMinutes;
        this.lateArrivalApprovalMode = lateArrivalApprovalMode;
        this.overtimeApprovalMode = overtimeApprovalMode;
        this.weekOffWorkApprovalMode = weekOffWorkApprovalMode;
        this.normalDayApprovalMode = normalDayApprovalMode;
    }
}
