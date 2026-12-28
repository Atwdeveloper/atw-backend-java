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
import java.util.regex.Pattern;

/**
 * One decision about one {@link Attendance} day (payroll redesign step 1h-2, plan §18 AL-2): the day itself (a manual
 * entry, a forgotten check-out, a late arrival, a normal day in Manual mode), its overtime, its week-off extra pay, its
 * Piece Rate units, or a correction of the day once payroll has credited it (step 2a-2, AS-44). See
 * {@link ApprovalSubject} for what each one gates and what Reject does.
 *
 * <p><b>A correction request</b> ({@link #correction}) keeps everything the checker needs in its own columns (V84): the
 * maker's reason, the corrected facts, the day's prior facts (the audit, AS-59), and the fingerprint and money change
 * of the preview the maker reviewed (AS-56). They are written once, when it is opened. It never uses the figure columns
 * ({@code requested_*}, {@code approved_*}, {@code entered_*}), so approving it records only who decided and when; the
 * facts themselves are written to the day by {@code AttendanceCorrectionService} when it is approved.</p>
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

    /** A preview fingerprint: 64 lower-case hexadecimal characters, as payroll writes it (V83, V84). */
    public static final String FINGERPRINT_PATTERN = "^[0-9a-f]{64}$";

    private static final Pattern FINGERPRINT = Pattern.compile(FINGERPRINT_PATTERN);

    /** The longest reason a correction request keeps (the column's size, and payroll's limit). */
    private static final int MAX_REASON_LENGTH = 500;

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

    /**
     * {@link ApprovalSubject#CORRECTION}: why the maker asked for it (AS-11); payroll keeps it as the correction's
     * reason.
     */
    @Column(name = "request_reason", length = 500, updatable = false)
    private String requestReason;

    /** {@link ApprovalSubject#CORRECTION}: the corrected check-in; null for a correction to absent. */
    @Column(name = "corrected_check_in_at", updatable = false)
    private Instant correctedCheckInAt;

    /** {@link ApprovalSubject#CORRECTION}: the corrected check-out; null for a correction to absent. */
    @Column(name = "corrected_check_out_at", updatable = false)
    private Instant correctedCheckOutAt;

    /**
     * {@link ApprovalSubject#CORRECTION}: the corrected Piece Rate units; null keeps the day's approved units (AS-45).
     */
    @Column(name = "corrected_units", precision = 10, scale = 2, updatable = false)
    private BigDecimal correctedUnits;

    /**
     * {@link ApprovalSubject#CORRECTION}, Manual overtime mode: the approved overtime minutes of the corrected day (0
     * for none); null in Auto mode, where the corrected times decide them (AS-50).
     */
    @Column(name = "corrected_overtime_minutes", updatable = false)
    private Integer correctedOvertimeMinutes;

    /**
     * {@link ApprovalSubject#CORRECTION}: whether the day is corrected to "absent" (no times, units or minutes, AS-52).
     */
    @Column(name = "marks_absent", nullable = false, updatable = false)
    private boolean marksAbsent;

    /** {@link ApprovalSubject#CORRECTION}: the day's status before the correction (AS-59). */
    @Enumerated(EnumType.STRING)
    @Column(name = "prior_status", length = 30, updatable = false)
    private AttendanceStatus priorStatus;

    /** {@link ApprovalSubject#CORRECTION}: the day's check-in before the correction. */
    @Column(name = "prior_check_in_at", updatable = false)
    private Instant priorCheckInAt;

    /** {@link ApprovalSubject#CORRECTION}: the day's check-out before the correction. */
    @Column(name = "prior_check_out_at", updatable = false)
    private Instant priorCheckOutAt;

    /** {@link ApprovalSubject#CORRECTION}: the day's recorded units before the correction. */
    @Column(name = "prior_units", precision = 10, scale = 2, updatable = false)
    private BigDecimal priorUnits;

    /** {@link ApprovalSubject#CORRECTION}: the overtime minutes the day paid before the correction (AS-59). */
    @Column(name = "prior_overtime_minutes", updatable = false)
    private Integer priorOvertimeMinutes;

    /** {@link ApprovalSubject#CORRECTION}: the fingerprint of the preview the maker reviewed and submitted (AS-56). */
    @Column(name = "preview_fingerprint", length = 64, updatable = false)
    private String previewFingerprint;

    /** {@link ApprovalSubject#CORRECTION}: that preview's gross change (scale 6, as payroll stores money; AS-56). */
    @Column(name = "preview_gross_change", precision = 14, scale = 6, updatable = false)
    private BigDecimal previewGrossChange;

    /** {@link ApprovalSubject#CORRECTION}: that preview's net change (scale 6, as payroll stores money; AS-56). */
    @Column(name = "preview_net_change", precision = 14, scale = 6, updatable = false)
    private BigDecimal previewNetChange;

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
                || subject == ApprovalSubject.MANUAL_ENTRY || subject == ApprovalSubject.CORRECTION) {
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

    /**
     * A pending correction of a credited day (payroll redesign step 2a-2, plan §18 AS-44, AS-56, AS-59), opened now by
     * the JVM clock. Prefer {@link #correction(UUID, UUID, CorrectionFacts, CorrectionFacts, String, String, BigDecimal,
     * BigDecimal, Instant)} with the service's clock, as every other factory takes its time from the caller.
     */
    public static AttendanceApproval correction(UUID attendanceId, UUID requestedByAdminId, CorrectionFacts corrected,
                                                CorrectionFacts prior, String reason, String previewFingerprint,
                                                BigDecimal previewGrossChange, BigDecimal previewNetChange) {
        return correction(attendanceId, requestedByAdminId, corrected, prior, reason, previewFingerprint,
                previewGrossChange, previewNetChange, Instant.now());
    }

    /**
     * A pending correction of a credited day (payroll redesign step 2a-2, plan §18 AS-44, AS-56, AS-59): the corrected
     * facts ({@code corrected.status()} is ignored: the service works the status out at approval), the day's prior
     * facts ({@code prior.absent()} is ignored: it follows from {@code prior.status()}), the maker's reason (kept
     * without the spaces at either end), and the fingerprint, gross change and net change of the preview the maker
     * reviewed. The service has checked the facts with its own messages before calling this; these checks only keep
     * the shape V84's CHECKs demand.
     *
     * @throws IllegalArgumentException for a blank reason or one over 500 characters, a malformed fingerprint, a
     *                                  correction to absent that carries a time, units or minutes, a worked day without
     *                                  both times or with the check-out not after the check-in, or negative units or
     *                                  minutes
     */
    public static AttendanceApproval correction(UUID attendanceId, UUID requestedByAdminId, CorrectionFacts corrected,
                                                CorrectionFacts prior, String reason, String previewFingerprint,
                                                BigDecimal previewGrossChange, BigDecimal previewNetChange,
                                                Instant requestedAt) {
        Objects.requireNonNull(corrected, "corrected");
        Objects.requireNonNull(prior, "prior");
        Objects.requireNonNull(prior.status(), "prior.status");
        Objects.requireNonNull(previewGrossChange, "previewGrossChange");
        Objects.requireNonNull(previewNetChange, "previewNetChange");
        String strippedReason = reason == null ? "" : reason.strip();
        if (strippedReason.isEmpty() || strippedReason.length() > MAX_REASON_LENGTH) {
            throw new IllegalArgumentException("A correction needs its reason, at most " + MAX_REASON_LENGTH
                    + " characters");
        }
        if (previewFingerprint == null || !FINGERPRINT.matcher(previewFingerprint).matches()) {
            throw new IllegalArgumentException("A correction needs the fingerprint of the preview its maker reviewed "
                    + "(64 lower-case hexadecimal characters), not " + previewFingerprint);
        }
        if (corrected.absent()) {
            if (corrected.checkInAt() != null || corrected.checkOutAt() != null || corrected.units() != null
                    || corrected.overtimeMinutes() != null) {
                throw new IllegalArgumentException("A day corrected to absent carries no times, units or overtime "
                        + "minutes");
            }
        } else if (corrected.checkInAt() == null || corrected.checkOutAt() == null
                || !corrected.checkOutAt().isAfter(corrected.checkInAt())) {
            throw new IllegalArgumentException("A worked day's correction needs a check-in and a later check-out");
        }
        requireNotNegative(corrected.units(), corrected.overtimeMinutes(), "corrected");
        requireNotNegative(prior.units(), prior.overtimeMinutes(), "prior");
        AttendanceApproval approval = new AttendanceApproval(attendanceId, ApprovalSubject.CORRECTION,
                requestedByAdminId, requestedAt);
        approval.requestReason = strippedReason;
        approval.correctedCheckInAt = corrected.checkInAt();
        approval.correctedCheckOutAt = corrected.checkOutAt();
        approval.correctedUnits = corrected.units();
        approval.correctedOvertimeMinutes = corrected.overtimeMinutes();
        approval.marksAbsent = corrected.absent();
        approval.priorStatus = prior.status();
        approval.priorCheckInAt = prior.checkInAt();
        approval.priorCheckOutAt = prior.checkOutAt();
        approval.priorUnits = prior.units();
        approval.priorOvertimeMinutes = prior.overtimeMinutes();
        approval.previewFingerprint = previewFingerprint;
        approval.previewGrossChange = previewGrossChange;
        approval.previewNetChange = previewNetChange;
        return approval;
    }

    private static void requireNotNegative(BigDecimal units, Integer minutes, String which) {
        if (units != null && units.signum() < 0) {
            throw new IllegalArgumentException("The " + which + " units must be 0 or more, not " + units);
        }
        if (minutes != null && minutes < 0) {
            throw new IllegalArgumentException("The " + which + " overtime minutes must be 0 or more, not " + minutes);
        }
    }

    /** Whether this is a correction request of a credited day (payroll redesign step 2a-2). */
    public boolean isCorrection() {
        return subject == ApprovalSubject.CORRECTION;
    }

    /**
     * A correction request's corrected facts, with no status (the service works it out, AS-52); null for any other
     * subject.
     */
    public CorrectionFacts correctedFacts() {
        if (!isCorrection()) {
            return null;
        }
        return new CorrectionFacts(null, correctedCheckInAt, correctedCheckOutAt, correctedUnits,
                correctedOvertimeMinutes, marksAbsent);
    }

    /** A correction request's prior facts, the day as it was before (AS-59); null for any other subject. */
    public CorrectionFacts priorFacts() {
        if (!isCorrection()) {
            return null;
        }
        return CorrectionFacts.prior(priorStatus, priorCheckInAt, priorCheckOutAt, priorUnits, priorOvertimeMinutes);
    }

    public boolean isPending() {
        return status == ApprovalStatus.PENDING;
    }

    public boolean isCurrent() {
        return supersededAt == null;
    }

    /**
     * Approved by its maker at entry, because no other admin could approve it (MS §7.4): the full recorded figure. Never
     * for a forgotten check-out, which a person must approve (MS §0.4). A correction request copies nothing: it has no
     * recorded figure, and its facts stay in its own columns (AS-55).
     */
    public void selfApprove(Instant at) {
        requirePending();
        if (subject == ApprovalSubject.FORGOTTEN_CHECKOUT) {
            throw new IllegalStateException("A forgotten check-out is never self-approved");
        }
        decide(ApprovalStatus.SELF_APPROVED, requestedByAdminId, at);
        // Only overtime and units have a recorded figure; every other subject's requested_* are null.
        approvedMinutes = requestedMinutes;
        approvedUnits = requestedUnits;
    }

    /**
     * Self-approved by its maker for the figure given: the decided OVERTIME or UNITS row an approved correction of a
     * credited day writes when the correction itself was self-approved (payroll redesign step 2a-2, plan §18 AS-55: a
     * self-approved correction's rows are SELF_APPROVED, also when they allow fewer overtime minutes than recorded).
     * {@code minutes} (overtime) must be 1 to the recorded minutes and {@code units} 0 to the recorded units, as V78's
     * CHECKs demand; {@code null} keeps the recorded figure, like {@link #selfApprove(Instant)}. Every other subject
     * ignores both.
     *
     * @throws IllegalArgumentException when a figure is outside those limits (nothing changes then)
     */
    public void selfApprove(Instant at, Integer minutes, BigDecimal units) {
        requirePending();
        if (subject == ApprovalSubject.FORGOTTEN_CHECKOUT) {
            throw new IllegalStateException("A forgotten check-out is never self-approved");
        }
        // Every input is checked before any field changes, so a refused call leaves the decision as it was.
        Integer approvedMinutesValue = requestedMinutes;
        if (subject == ApprovalSubject.OVERTIME && minutes != null) {
            if (minutes < 1 || minutes > requestedMinutes) {
                throw new IllegalArgumentException("Overtime can be self-approved for 1 to " + requestedMinutes
                        + " minutes, not " + minutes);
            }
            approvedMinutesValue = minutes;
        }
        BigDecimal approvedUnitsValue = requestedUnits;
        if (subject == ApprovalSubject.UNITS && units != null) {
            if (units.signum() < 0 || units.compareTo(requestedUnits) > 0) {
                throw new IllegalArgumentException("Units can be self-approved for 0 to "
                        + requestedUnits.toPlainString() + ", not " + units.toPlainString());
            }
            approvedUnitsValue = units;
        }
        decide(ApprovalStatus.SELF_APPROVED, requestedByAdminId, at);
        approvedMinutes = approvedMinutesValue;
        approvedUnits = approvedUnitsValue;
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
     * pre-filled (AO-Q3) - with no admin as the decider. Any subject but a correction request, which a person approves
     * after reviewing its amounts (AS-17; {@link ApprovalSubject#systemApprovable()}; V84 refuses it too).
     */
    public void systemApprove(Instant at) {
        requirePending();
        if (!subject.systemApprovable()) {
            throw new IllegalStateException("A " + subject + " request is never approved by the system");
        }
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
