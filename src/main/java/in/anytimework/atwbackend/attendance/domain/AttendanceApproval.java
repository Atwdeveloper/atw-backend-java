package in.anytimework.atwbackend.attendance.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One decision about one {@link Attendance} day (payroll redesign step 1h-2, plan §18 AL-2): the day itself (a manual
 * entry, a forgotten check-out, a late arrival, a normal day in Manual mode), its overtime, its week-off extra pay or
 * its Piece Rate units. See {@link ApprovalSubject} for what each one gates and what Reject does.
 *
 * <p><b>History is kept.</b> A decided row is never changed. A row is retired ({@link #supersede}) when a newer
 * request for the same subject replaces it (the day entered again, the units entered again) or when it no longer
 * applies (a manual entry replaced the day's forgotten check-out, late arrival or normal day; a rejected manual entry
 * retires the day's other requests): a still-pending one becomes {@link ApprovalStatus#CANCELLED}, a decided one keeps
 * its decision; both get {@code supersededAt}. "Current" means {@code supersededAt == null};
 * {@code uq_attendance_approval_current} allows one per (day, subject).</p>
 *
 * <p>Plain setters with no outside lookups, like every entity here; the service checks who may decide, and how much
 * may be approved, before calling them. The database CHECKs in {@code V78__attendance_approval.sql} hold the shape
 * (a reason on every rejection, approved minutes and units never above the requested ones, and so on).</p>
 */
@Getter
@Entity
@Table(name = "attendance_approval")
public class AttendanceApproval extends BaseEntity {

    @Column(name = "attendance_id", nullable = false, updatable = false)
    private UUID attendanceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "subject", nullable = false, updatable = false, length = 30)
    private ApprovalSubject subject;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ApprovalStatus status;

    /** The maker (the admin who entered the day or units, or flagged the forgotten check-out); null for a worker's punch or the system. */
    @Column(name = "requested_by_admin_id", updatable = false)
    private UUID requestedByAdminId;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    /** {@link ApprovalSubject#OVERTIME}: the overtime minutes recorded when the decision was asked for. */
    @Column(name = "requested_minutes", updatable = false)
    private Integer requestedMinutes;

    /** {@link ApprovalSubject#OVERTIME}, once approved: the minutes approved (1 to {@link #requestedMinutes}). */
    @Column(name = "approved_minutes")
    private Integer approvedMinutes;

    /** {@link ApprovalSubject#UNITS}: the units recorded. */
    @Column(name = "requested_units", precision = 10, scale = 2, updatable = false)
    private BigDecimal requestedUnits;

    /** {@link ApprovalSubject#UNITS}, once approved: the units approved (0 to {@link #requestedUnits}). */
    @Column(name = "approved_units", precision = 10, scale = 2)
    private BigDecimal approvedUnits;

    /** {@link ApprovalSubject#MANUAL_ENTRY}: the check-in the admin entered, kept after a Reject clears it from the day. */
    @Column(name = "entered_check_in_at", updatable = false)
    private Instant enteredCheckInAt;

    /**
     * {@link ApprovalSubject#MANUAL_ENTRY}: the check-out the entry gave the day - the one entered, or the one already on
     * file when a re-entry left it out (null when the day had none).
     */
    @Column(name = "entered_check_out_at", updatable = false)
    private Instant enteredCheckOutAt;

    /** Who decided; null while pending, and for a system decision or a cancelled request. */
    @Column(name = "decided_by_admin_id")
    private UUID decidedByAdminId;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "reject_reason", length = 500)
    private String rejectReason;

    /** When a newer request for the same subject replaced this one (or the request stopped applying); null = current. */
    @Column(name = "superseded_at")
    private Instant supersededAt;

    protected AttendanceApproval() {
        // required by JPA
    }

    private AttendanceApproval(UUID attendanceId, ApprovalSubject subject, UUID requestedByAdminId, Instant requestedAt) {
        this.attendanceId = Objects.requireNonNull(attendanceId, "attendanceId");
        this.subject = Objects.requireNonNull(subject, "subject");
        this.requestedByAdminId = requestedByAdminId;
        this.requestedAt = Objects.requireNonNull(requestedAt, "requestedAt");
        this.status = ApprovalStatus.PENDING;
    }

    /** A pending decision about the day itself, or about its week-off extra pay (subjects with no figure to approve). */
    public static AttendanceApproval request(UUID attendanceId, ApprovalSubject subject, UUID requestedByAdminId,
                                             Instant requestedAt) {
        if (subject == ApprovalSubject.OVERTIME || subject == ApprovalSubject.UNITS
                || subject == ApprovalSubject.MANUAL_ENTRY) {
            throw new IllegalArgumentException(subject + " has its own factory");
        }
        return new AttendanceApproval(attendanceId, subject, requestedByAdminId, requestedAt);
    }

    /** A pending manual entry, with the times the admin entered. */
    public static AttendanceApproval manualEntry(UUID attendanceId, UUID requestedByAdminId, Instant enteredCheckInAt,
                                                 Instant enteredCheckOutAt, Instant requestedAt) {
        AttendanceApproval approval = new AttendanceApproval(attendanceId, ApprovalSubject.MANUAL_ENTRY,
                requestedByAdminId, requestedAt);
        approval.enteredCheckInAt = Objects.requireNonNull(enteredCheckInAt, "enteredCheckInAt");
        approval.enteredCheckOutAt = enteredCheckOutAt;
        return approval;
    }

    /** A pending overtime decision for {@code minutes} recorded minutes (more than 0). */
    public static AttendanceApproval overtime(UUID attendanceId, int minutes, UUID requestedByAdminId, Instant requestedAt) {
        if (minutes <= 0) {
            throw new IllegalArgumentException("Overtime to approve must be more than 0 minutes, not " + minutes);
        }
        AttendanceApproval approval = new AttendanceApproval(attendanceId, ApprovalSubject.OVERTIME, requestedByAdminId,
                requestedAt);
        approval.requestedMinutes = minutes;
        return approval;
    }

    /** A pending Piece Rate units decision for {@code units} recorded units (0 or more). */
    public static AttendanceApproval units(UUID attendanceId, BigDecimal units, UUID requestedByAdminId,
                                           Instant requestedAt) {
        if (units == null || units.signum() < 0) {
            throw new IllegalArgumentException("Units to approve must be 0 or more, not " + units);
        }
        AttendanceApproval approval = new AttendanceApproval(attendanceId, ApprovalSubject.UNITS, requestedByAdminId,
                requestedAt);
        approval.requestedUnits = units;
        return approval;
    }

    public boolean isPending() {
        return status == ApprovalStatus.PENDING;
    }

    public boolean isCurrent() {
        return supersededAt == null;
    }

    /**
     * Approved by its maker at entry, because no other admin could approve it (MS §7.4): the full recorded figure. Never
     * for a forgotten check-out, which a person must approve (MS §0.4).
     */
    public void selfApprove(Instant at) {
        requirePending();
        if (subject == ApprovalSubject.FORGOTTEN_CHECKOUT) {
            throw new IllegalStateException("A forgotten check-out is never self-approved");
        }
        decide(ApprovalStatus.SELF_APPROVED, requestedByAdminId, at);
        approvedMinutes = requestedMinutes;
        approvedUnits = requestedUnits;
    }

    /**
     * Approved by {@code adminId}. {@code minutes} (overtime) and {@code units} are the approved figures; the service
     * has checked them against the requested ones (they default to those).
     */
    public void approve(UUID adminId, Instant at, Integer minutes, BigDecimal units) {
        requirePending();
        Objects.requireNonNull(adminId, "adminId");
        // Every input is checked before any field changes, so a refused call leaves the decision as it was.
        Integer approvedMinutesValue = subject == ApprovalSubject.OVERTIME ? Objects.requireNonNull(minutes, "minutes") : null;
        BigDecimal approvedUnitsValue = subject == ApprovalSubject.UNITS ? Objects.requireNonNull(units, "units") : null;
        decide(ApprovalStatus.APPROVED, adminId, at);
        approvedMinutes = approvedMinutesValue;
        approvedUnits = approvedUnitsValue;
    }

    /**
     * Approved by the system on billing day (plan §18 AL-7, AJ-15; payroll redesign step 1h-4): a request still pending
     * from an earlier month, approved as it was recorded - overtime and units in full, a forgotten check-out as
     * pre-filled (AO-Q3) - with no admin as the decider. Any subject.
     */
    public void systemApprove(Instant at) {
        requirePending();
        decide(ApprovalStatus.SYSTEM_APPROVED, null, at);
        approvedMinutes = requestedMinutes;
        approvedUnits = requestedUnits;
    }

    /** Rejected by {@code adminId} with its reason (always given, plan §18 AJ-14). */
    public void reject(UUID adminId, Instant at, String reason) {
        requirePending();
        if (!subject.rejectable()) {
            throw new IllegalStateException(subject + " can't be rejected");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("A rejection needs its reason");
        }
        decide(ApprovalStatus.REJECTED, Objects.requireNonNull(adminId, "adminId"), at);
        rejectReason = reason.strip();
    }

    /**
     * Replaced by a newer request for the same subject, or no longer applying (the day was rejected, its overtime is
     * gone). A pending request is cancelled; a decided one keeps its decision as history.
     */
    public void supersede(Instant at) {
        if (supersededAt != null) {
            return;
        }
        if (status == ApprovalStatus.PENDING) {
            status = ApprovalStatus.CANCELLED;
            decidedAt = at;
        }
        supersededAt = at;
    }

    private void decide(ApprovalStatus newStatus, UUID adminId, Instant at) {
        Objects.requireNonNull(at, "at");
        status = newStatus;
        decidedByAdminId = adminId;
        decidedAt = at;
    }

    private void requirePending() {
        if (status != ApprovalStatus.PENDING || supersededAt != null) {
            throw new IllegalStateException("Only a current, pending decision can be decided (this one is " + status + ")");
        }
    }
}
