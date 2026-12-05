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
import java.time.LocalDate;
import java.util.UUID;

/**
 * One calendar day's attendance fact for one {@code vacancy_application} (worker assignment) - no
 * half-day concept exists anywhere in this system (one calendar day = one attendance record, per the
 * governing spec). A night shift spanning midnight belongs to the date it STARTS (see
 * {@code AttendanceService#resolveAttendanceDate}).
 *
 * <p>The single entity mapping the {@code attendance} table (created by {@code V53__attendance.sql},
 * ALTERed by {@code V54__attendance_manual_and_leave.sql} with {@link #checkOutPrefilled}/
 * {@link #bulkEntry}): the online check-in/check-out write path ({@link AttendanceService}) and the
 * admin-side manual-entry/forgotten-checkout/approval path ({@code ManualAttendanceService}) both mutate
 * the same rows through this one class - consolidated from two independently-written {@code @Entity}
 * classes two concurrently-built halves of this module originally produced over this same table (one
 * online-punch-shaped, one manual-entry-shaped); merging them was necessary because the two disagreed on
 * the Java type for the GPS/face-score columns (one used {@code BigDecimal}, the other the correct
 * {@code Double} matching the actual {@code DOUBLE PRECISION} columns) and because the mock-location
 * columns' wrapper-{@code Boolean} mapping left them unset (null) on a MANUAL row, violating the table's
 * own {@code NOT NULL DEFAULT FALSE} - both are fixed here by using primitive {@code boolean} fields
 * (Java's own zero-value default for an unset primitive {@code boolean} is {@code false}, so a MANUAL row
 * that never touches {@link #checkInMockLocation}/{@link #checkOutMockLocation} now correctly inserts
 * {@code false}, never an explicit {@code NULL}).</p>
 *
 * <p>{@code vacancyApplicationId} is a plain UUID into the {@code vacancy} module's own
 * {@code vacancy_application} table - never a JPA relationship, resolved via {@code
 * vacancy.application.lookup.VacancyAssignmentLookupService} (the one consolidated lookup covering both
 * the online-punch engine's own shift/trial/week-off needs and the manual-entry/leave/report side's needs)
 * - this codebase's standing cross-module-reference convention.</p>
 */
@Getter
@Entity
@Table(name = "attendance")
public class Attendance extends BaseEntity {

    @Column(name = "vacancy_application_id", nullable = false)
    private UUID vacancyApplicationId;

    @Column(name = "attendance_date", nullable = false)
    private LocalDate attendanceDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private AttendanceStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_method", nullable = false, length = 20)
    private EntryMethod entryMethod;

    @Column(name = "check_in_at")
    private Instant checkInAt;

    @Column(name = "check_in_latitude")
    private Double checkInLatitude;

    @Column(name = "check_in_longitude")
    private Double checkInLongitude;

    @Column(name = "check_in_mock_location", nullable = false)
    private boolean checkInMockLocation;

    @Column(name = "check_in_device_id")
    private String checkInDeviceId;

    @Column(name = "check_in_face_verified")
    private Boolean checkInFaceVerified;

    @Column(name = "check_in_face_score")
    private Double checkInFaceScore;

    @Column(name = "check_out_at")
    private Instant checkOutAt;

    @Column(name = "check_out_latitude")
    private Double checkOutLatitude;

    @Column(name = "check_out_longitude")
    private Double checkOutLongitude;

    @Column(name = "check_out_mock_location", nullable = false)
    private boolean checkOutMockLocation;

    @Column(name = "check_out_device_id")
    private String checkOutDeviceId;

    @Column(name = "check_out_face_verified")
    private Boolean checkOutFaceVerified;

    @Column(name = "check_out_face_score")
    private Double checkOutFaceScore;

    /** True once {@link #markForgottenCheckout} has stamped {@link #checkOutAt} with the vacancy's own scheduled shift-end, because the worker never actually checked out - see this class's own Javadoc. Reset to {@code false} by {@link #reapplyManualEntry} the moment a genuinely-supplied check-out time replaces it (see that method's own Javadoc). */
    @Column(name = "check_out_prefilled", nullable = false)
    private boolean checkOutPrefilled;

    /** Non-negative; only ever set by {@link #recordCheckOut} once the vacancy's overtime threshold is actually met - see {@code AttendanceService#computeCheckOut}. */
    @Column(name = "overtime_minutes")
    private Integer overtimeMinutes;

    @Enumerated(EnumType.STRING)
    @Column(name = "approval_status", nullable = false, length = 20)
    private ApprovalStatus approvalStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "approval_reason", length = 30)
    private ApprovalReason approvalReason;

    @Column(name = "approved_by_admin_id")
    private UUID approvedByAdminId;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "recorded_by_admin_id")
    private UUID recordedByAdminId;

    /** True for a MANUAL row created via the bulk-mark-several-workers action - see this class's own Javadoc. */
    @Column(name = "is_bulk_entry", nullable = false)
    private boolean bulkEntry;

    /** PIECE_RATE-only: the admin-recorded completed-units count for this day - see {@link #recordUnitsCompleted}'s own Javadoc. Null until recorded. */
    @Column(name = "units_completed", precision = 10, scale = 2)
    private BigDecimal unitsCompleted;

    @Column(name = "units_recorded_by_admin_id")
    private UUID unitsRecordedByAdminId;

    /**
     * {@link #unitsCompleted}'s OWN, SEPARATE maker-checker track - deliberately NOT the same column pair
     * {@link #approvalStatus}/{@link #approvalReason} use for this row's day-level approval (late-arrival/
     * forgotten-checkout/overtime/manual-entry): a single {@code approval_reason} column can only hold one
     * value, so the units figure needs its own independent lane that can be pending while the day-level
     * approval is already resolved, or vice versa.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "units_approval_status", length = 20)
    private ApprovalStatus unitsApprovalStatus;

    @Column(name = "units_approved_by_admin_id")
    private UUID unitsApprovedByAdminId;

    @Column(name = "units_approved_at")
    private Instant unitsApprovedAt;

    protected Attendance() {
        // required by JPA
    }

    /**
     * A fresh {@code ONLINE_PUNCH} check-in - always starts {@link AttendanceStatus#PRESENT} (the worker
     * punched in, so they are present; status never flips away from {@code PRESENT} at check-out either,
     * since nothing in the governing spec's worked checkout examples describes a mid-shift departure as
     * "absent" - see {@code AttendanceService}'s own Javadoc) and {@link ApprovalStatus#NOT_REQUIRED} (the
     * caller/service routes to {@link ApprovalStatus#PENDING_APPROVAL} afterward, via
     * {@link #routeToApproval}, only if this specific day's late-arrival/week-off-work condition applies
     * AND the company's matching setting is {@code MANUAL} - see {@code AttendanceSetting}).
     * {@code checkInFaceVerified}/{@code checkInFaceScore} are always supplied here because
     * {@code AttendanceService.checkIn} rejects (throws, nothing persisted) before ever reaching this
     * constructor if the face-verification result is not a match - see that method's own Javadoc.
     */
    public Attendance(UUID vacancyApplicationId, LocalDate attendanceDate, Instant checkInAt, Double checkInLatitude,
                      Double checkInLongitude, boolean checkInMockLocation, String checkInDeviceId,
                      boolean checkInFaceVerified, double checkInFaceScore) {
        this.vacancyApplicationId = vacancyApplicationId;
        this.attendanceDate = attendanceDate;
        this.status = AttendanceStatus.PRESENT;
        this.entryMethod = EntryMethod.ONLINE_PUNCH;
        this.checkInAt = checkInAt;
        this.checkInLatitude = checkInLatitude;
        this.checkInLongitude = checkInLongitude;
        this.checkInMockLocation = checkInMockLocation;
        this.checkInDeviceId = checkInDeviceId;
        this.checkInFaceVerified = checkInFaceVerified;
        this.checkInFaceScore = checkInFaceScore;
        this.approvalStatus = ApprovalStatus.NOT_REQUIRED;
    }

    /**
     * A {@code SYSTEM_DERIVED} absence-or-leave closure row - written only by
     * {@code AttendanceService.closeOutMissedDays} for a past expected working day nobody ever punched in
     * for. {@code status} is always one of {@link AttendanceStatus#ABSENT_EXCUSED}/
     * {@link AttendanceStatus#ABSENT_UNEXCUSED} from this constructor (never {@code PRESENT}/
     * {@code ON_LEAVE_PAID} - a day with no punch at all can never be {@code PRESENT}, and
     * {@code ON_LEAVE_PAID} requires EL-balance data this phase does not yet compute - see that method's
     * own Javadoc) - not itself validated here (dumb constructor, same "service owns the external rule"
     * convention as every other entity in this codebase); carries no check-in/check-out data at all.
     */
    public Attendance(UUID vacancyApplicationId, LocalDate attendanceDate, AttendanceStatus status) {
        this.vacancyApplicationId = vacancyApplicationId;
        this.attendanceDate = attendanceDate;
        this.status = status;
        this.entryMethod = EntryMethod.SYSTEM_DERIVED;
        this.approvalStatus = ApprovalStatus.NOT_REQUIRED;
    }

    /**
     * A fresh MANUAL attendance row - {@code ManualAttendanceService.recordManualAttendance}'s only
     * constructor path (an existing row for the same (vacancyApplicationId, attendanceDate) is instead
     * corrected via {@link #reapplyManualEntry}, never re-constructed). Always starts {@code status =
     * PRESENT} (a manual entry exists specifically because the worker WAS there and it simply couldn't be
     * punched online - there is no "manually record an absence" concept via this constructor; an absence
     * is a derived fact, never an asserted one) and {@code approvalStatus = PENDING_APPROVAL}/{@code
     * approvalReason = MANUAL_ENTRY} - the service calls {@link #markSelfApproved} immediately afterward
     * if it determines no other eligible approver exists (see that method's own Javadoc).
     * {@code checkOutAt} may be null (the worker's shift may still be ongoing at the moment this is
     * recorded).
     */
    public Attendance(UUID vacancyApplicationId, LocalDate attendanceDate, Instant checkInAt, Instant checkOutAt,
                      UUID recordedByAdminId, boolean bulkEntry) {
        this.vacancyApplicationId = vacancyApplicationId;
        this.attendanceDate = attendanceDate;
        this.status = AttendanceStatus.PRESENT;
        this.entryMethod = EntryMethod.MANUAL;
        this.checkInAt = checkInAt;
        this.checkOutAt = checkOutAt;
        this.recordedByAdminId = recordedByAdminId;
        this.bulkEntry = bulkEntry;
        this.approvalStatus = ApprovalStatus.PENDING_APPROVAL;
        this.approvalReason = ApprovalReason.MANUAL_ENTRY;
    }

    /**
     * Records the check-out side of an {@code ONLINE_PUNCH} day - a dumb setter; every rule (which
     * {@code paidToTime} would apply, whether overtime's threshold was actually met, the resulting
     * {@code overtimeMinutes}) is computed by {@code AttendanceService.computeCheckOut} BEFORE this is
     * called. {@code checkOutFaceVerified}/{@code checkOutFaceScore} are always supplied for the same
     * reason {@link #Attendance(UUID, LocalDate, Instant, Double, Double, boolean, String, boolean, double)
     * the check-in constructor}'s own are - a failed verification never reaches this method.
     */
    public void recordCheckOut(Instant checkOutAt, Double checkOutLatitude, Double checkOutLongitude,
                               boolean checkOutMockLocation, String checkOutDeviceId, boolean checkOutFaceVerified,
                               double checkOutFaceScore, Integer overtimeMinutes) {
        this.checkOutAt = checkOutAt;
        this.checkOutLatitude = checkOutLatitude;
        this.checkOutLongitude = checkOutLongitude;
        this.checkOutMockLocation = checkOutMockLocation;
        this.checkOutDeviceId = checkOutDeviceId;
        this.checkOutFaceVerified = checkOutFaceVerified;
        this.checkOutFaceScore = checkOutFaceScore;
        this.overtimeMinutes = overtimeMinutes;
    }

    /**
     * Routes this row to {@link ApprovalStatus#PENDING_APPROVAL} for the given reason - a dumb setter,
     * ALWAYS overwrites (never checks "is this already pending for a different reason") - see
     * {@code AttendanceService}'s own Javadoc for the precedence it applies before ever calling this
     * (the single {@code approval_reason} column can hold only one value, so when more than one
     * manual-mode condition applies to the same day, the service decides which one wins; this method has
     * no opinion of its own).
     */
    public void routeToApproval(ApprovalReason reason) {
        this.approvalStatus = ApprovalStatus.PENDING_APPROVAL;
        this.approvalReason = reason;
    }

    /**
     * Re-applies a manual entry's own check-in/out times onto an ALREADY-EXISTING row for this same
     * (vacancyApplicationId, attendanceDate) - e.g. correcting a previous manual entry, OR correcting a
     * {@code FORGOTTEN_CHECKOUT} row still awaiting approval (the caller enforces that specific row's
     * ceiling rule BEFORE calling this - see {@code ManualAttendanceService.recordOne}'s own Javadoc; this
     * method itself has no opinion on that external rule). {@code entryMethod} is unconditionally
     * re-stamped {@code MANUAL} here, deliberately ASYMMETRIC with {@link #markForgottenCheckout}'s
     * {@code ONLINE_PUNCH}-preserving rule - see {@link EntryMethod}'s own Javadoc for why: this method is
     * only ever called by {@code recordManualAttendance}, which by definition is correcting/creating a
     * MANUAL record. {@code checkInAt}/{@code checkOutAt} each only overwrite the existing value when
     * non-null - a caller correcting just one side does not need to also resupply (or accidentally blank
     * out) the other. Applying a non-null {@code checkOutAt} also clears {@link #checkOutPrefilled} - once
     * a genuinely-supplied value replaces whatever was there, it is no longer a system stand-in, regardless
     * of whether the row started as a forgotten-checkout placeholder. Resets approval back to {@code
     * PENDING_APPROVAL}/{@code MANUAL_ENTRY} (or {@code SELF_APPROVED}, via a follow-up
     * {@link #markSelfApproved} call) - re-recording is treated as a new approval-worthy event, same as a
     * fresh row.
     */
    public void reapplyManualEntry(Instant checkInAt, Instant checkOutAt, UUID recordedByAdminId, boolean bulkEntry) {
        this.entryMethod = EntryMethod.MANUAL;
        this.status = AttendanceStatus.PRESENT;
        if (checkInAt != null) {
            this.checkInAt = checkInAt;
        }
        if (checkOutAt != null) {
            this.checkOutAt = checkOutAt;
            this.checkOutPrefilled = false;
        }
        this.recordedByAdminId = recordedByAdminId;
        this.bulkEntry = bulkEntry;
        this.approvalStatus = ApprovalStatus.PENDING_APPROVAL;
        this.approvalReason = ApprovalReason.MANUAL_ENTRY;
        this.approvedByAdminId = null;
        this.approvedAt = null;
    }

    /**
     * Stamps this row as needing no further approval because, at creation/re-application time, no OTHER
     * admin eligible to approve it existed - see {@code ManualAttendanceService}'s own Javadoc for exactly
     * how that is detected. Called by the service immediately after {@link #Attendance(UUID, LocalDate,
     * Instant, Instant, UUID, boolean) the manual-entry constructor} or {@link #reapplyManualEntry}, never
     * on its own as a later transition.
     */
    public void markSelfApproved(UUID recordedByAdminId, Instant approvedAt) {
        this.approvalStatus = ApprovalStatus.SELF_APPROVED;
        this.approvedByAdminId = recordedByAdminId;
        this.approvedAt = approvedAt;
    }

    /**
     * Marks this row as a forgotten check-out: pre-fills {@link #checkOutAt} with the vacancy's own
     * scheduled shift-end instant (never an actual observed time - there is none, the worker never checked
     * out), sets {@link #checkOutPrefilled}, and requires approval. {@code entryMethod} is deliberately
     * left UNCHANGED - if the check-in itself was a real {@code ONLINE_PUNCH}, it stays that (see {@link
     * EntryMethod}'s own Javadoc); only the check-out side of this row is a system stand-in.
     */
    public void markForgottenCheckout(Instant scheduledShiftEndAt) {
        this.checkOutAt = scheduledShiftEndAt;
        this.checkOutPrefilled = true;
        this.approvalStatus = ApprovalStatus.PENDING_APPROVAL;
        this.approvalReason = ApprovalReason.FORGOTTEN_CHECKOUT;
    }

    /**
     * Resolves a {@code PENDING_APPROVAL} row as {@code APPROVED} - never reached for a row already
     * {@code SELF_APPROVED} at creation (the service rejects a second approval attempt on one of those
     * before ever calling this - see {@code ManualAttendanceService.approveAttendance}'s own Javadoc).
     */
    public void approve(UUID approvedByAdminId, Instant approvedAt) {
        this.approvalStatus = ApprovalStatus.APPROVED;
        this.approvedByAdminId = approvedByAdminId;
        this.approvedAt = approvedAt;
    }

    /**
     * Edits {@link #checkOutAt} as part of approval - a dumb setter: the service is responsible for the
     * forgotten-checkout "never move it LATER than the vacancy's scheduled shift-end" ceiling check, and
     * for writing the matching {@code AttendanceAdjustment} audit row, BEFORE calling this (same "service
     * owns the external rule" convention as every other entity in this codebase). Deliberately does NOT
     * clear {@link #checkOutPrefilled} - that flag is this row's permanent provenance fact ("this
     * check-out time originated as a system stand-in"), not a live "is this currently still a guess"
     * indicator, so it stays true even once a human has reviewed/edited the value.
     */
    public void editCheckOutAt(Instant newCheckOutAt) {
        this.checkOutAt = newCheckOutAt;
    }

    /**
     * Records (or corrects) a PIECE_RATE day's completed-units count - always routes {@link #unitsApprovalStatus}
     * to {@link ApprovalStatus#PENDING_APPROVAL} first; the service calls {@link #markUnitsSelfApproved}
     * immediately afterward if no other eligible approver exists, the identical maker-checker pattern
     * {@link #markSelfApproved} already follows for the day itself. Overwrites any previous figure for this
     * same day unconditionally (a correction, same "dumb setter, service owns the external rule" convention
     * as every other mutator here) - clears any prior approval decision back to pending.
     */
    public void recordUnitsCompleted(BigDecimal unitsCompleted, UUID recordedByAdminId) {
        this.unitsCompleted = unitsCompleted;
        this.unitsRecordedByAdminId = recordedByAdminId;
        this.unitsApprovalStatus = ApprovalStatus.PENDING_APPROVAL;
        this.unitsApprovedByAdminId = null;
        this.unitsApprovedAt = null;
    }

    /** Units counterpart of {@link #markSelfApproved} - see that method's own Javadoc. */
    public void markUnitsSelfApproved(UUID recordedByAdminId, Instant approvedAt) {
        this.unitsApprovalStatus = ApprovalStatus.SELF_APPROVED;
        this.unitsApprovedByAdminId = recordedByAdminId;
        this.unitsApprovedAt = approvedAt;
    }

    /** Units counterpart of {@link #approve} - see that method's own Javadoc. */
    public void approveUnits(UUID approvedByAdminId, Instant approvedAt) {
        this.unitsApprovalStatus = ApprovalStatus.APPROVED;
        this.unitsApprovedByAdminId = approvedByAdminId;
        this.unitsApprovedAt = approvedAt;
    }
}
