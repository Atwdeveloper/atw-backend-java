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
 * {@code ShiftWindow#shiftDateFor}).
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

    /**
     * True once this day was flagged as a forgotten check-out ({@link #markForgottenCheckout}): {@link #checkOutAt} was
     * pre-filled with the day's limit because the worker never checked out - the shift end, or the moment the
     * assignment ended when that came earlier (plan §18 AO-Q3; an extension clash keeps the shift end). A permanent
     * fact about the day (payroll redesign step 1h-2): it stays true after an approver moves the time earlier or an
     * admin enters the day again, so the check-out of a flagged day can never move later than that limit by any path
     * (plan §18 AJ-13; plan answer 3: a forgotten check-out stays capped at the shift end).
     */
    @Column(name = "check_out_prefilled", nullable = false)
    private boolean checkOutPrefilled;

    /**
     * The overtime minutes recorded for the day (non-negative; null for none): worked out at check-out, or from a manual
     * entry's times (plan answer 3). What is paid also depends on the day's {@code OVERTIME} decision when the company's
     * overtime mode is Manual (the approver may cut the minutes) - see {@code AttendanceApproval}.
     */
    @Column(name = "overtime_minutes")
    private Integer overtimeMinutes;

    /** The admin who entered the day by hand (a MANUAL row); null for an online punch or a close-out row. */
    @Column(name = "recorded_by_admin_id")
    private UUID recordedByAdminId;

    /** True for a MANUAL row created via the bulk-mark-several-workers action - see this class's own Javadoc. */
    @Column(name = "is_bulk_entry", nullable = false)
    private boolean bulkEntry;

    /**
     * PIECE_RATE-only: the units an admin recorded for this day - see {@link #recordUnitsCompleted}. Null until recorded.
     * Their maker-checker decision is a {@code UNITS} {@code AttendanceApproval} (step 1h-2).
     */
    @Column(name = "units_completed", precision = 10, scale = 2)
    private BigDecimal unitsCompleted;

    @Column(name = "units_recorded_by_admin_id")
    private UUID unitsRecordedByAdminId;

    protected Attendance() {
        // required by JPA
    }

    /**
     * A fresh {@code ONLINE_PUNCH} check-in - always starts {@link AttendanceStatus#PRESENT} (the worker
     * punched in, so they are present; status never flips away from {@code PRESENT} at check-out either,
     * since nothing in the governing spec's worked checkout examples describes a mid-shift departure as
     * "absent" - see {@code AttendanceService}'s own Javadoc). The decisions the day needs (a late arrival or a normal
     * day in Manual mode, week-off work) are {@code AttendanceApproval} rows the service opens afterward.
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
    }

    /**
     * A fresh MANUAL attendance row - {@code ManualAttendanceService.recordManualAttendance}'s only constructor path (an
     * existing row for the same (vacancyApplicationId, attendanceDate) is instead corrected via
     * {@link #reapplyManualEntry}). Always starts {@code status = PRESENT}: a manual entry exists because the worker WAS
     * there and it couldn't be punched online (an absence is a derived fact, never an asserted one). Its
     * {@code MANUAL_ENTRY} decision (and any overtime or week-off decision) is an {@code AttendanceApproval} the service
     * opens. {@code checkOutAt} may be null (the shift may still be going on); {@code overtimeMinutes} is what the
     * entered times record (plan answer 3: a manual entry may carry overtime).
     */
    public Attendance(UUID vacancyApplicationId, LocalDate attendanceDate, Instant checkInAt, Instant checkOutAt,
                      Integer overtimeMinutes, UUID recordedByAdminId, boolean bulkEntry) {
        this.vacancyApplicationId = vacancyApplicationId;
        this.attendanceDate = attendanceDate;
        this.status = AttendanceStatus.PRESENT;
        this.entryMethod = EntryMethod.MANUAL;
        this.checkInAt = checkInAt;
        this.checkOutAt = checkOutAt;
        this.overtimeMinutes = overtimeMinutes;
        this.recordedByAdminId = recordedByAdminId;
        this.bulkEntry = bulkEntry;
    }

    /**
     * Records the check-out side of an {@code ONLINE_PUNCH} day - a dumb setter; every rule (which
     * {@code paidToTime} would apply, whether overtime's threshold was actually met, the resulting
     * {@code overtimeMinutes}) is computed by {@code AttendanceService.recordedOvertimeMinutes} BEFORE this is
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
     * Re-applies a manual entry onto an ALREADY-EXISTING row for this same (vacancyApplicationId, attendanceDate): a
     * close-out absence the worker did come for after all, an earlier manual entry being corrected, or a rejected entry
     * entered again (plan §18 AN-2). The service refuses a row with a face-verified check-in, and checks a flagged
     * forgotten check-out's cap (the shift end, or the moment the assignment ended when that came earlier), before
     * calling this. {@code checkInAt}/{@code checkOutAt} each overwrite the
     * existing value only when non-null (a caller correcting one side need not resupply the other);
     * {@code overtimeMinutes} is worked out by the service from the resulting times. {@link #checkOutPrefilled} is NOT
     * cleared: a flagged day stays capped at its limit (see that field).
     */
    public void reapplyManualEntry(Instant checkInAt, Instant checkOutAt, Integer overtimeMinutes, UUID recordedByAdminId,
                                   boolean bulkEntry) {
        this.entryMethod = EntryMethod.MANUAL;
        this.status = AttendanceStatus.PRESENT;
        if (checkInAt != null) {
            this.checkInAt = checkInAt;
        }
        if (checkOutAt != null) {
            this.checkOutAt = checkOutAt;
        }
        this.overtimeMinutes = overtimeMinutes;
        this.recordedByAdminId = recordedByAdminId;
        this.bulkEntry = bulkEntry;
    }

    /**
     * Marks this day as a forgotten check-out: pre-fills {@link #checkOutAt} with {@code prefilledCheckOutAt} (the day's
     * limit: the shift end, or the moment the assignment ended when that came earlier, never before the check-in - never
     * an observed time, there is none), sets {@link #checkOutPrefilled}, and records no overtime (a forgotten check-out
     * stays capped at that limit). Its {@code FORGOTTEN_CHECKOUT} decision is an
     * {@code AttendanceApproval} the service opens. {@code entryMethod} is deliberately left UNCHANGED - if the
     * check-in was a real {@code ONLINE_PUNCH}, it stays that (see {@link EntryMethod}'s own Javadoc).
     */
    public void markForgottenCheckout(Instant prefilledCheckOutAt) {
        this.checkOutAt = prefilledCheckOutAt;
        this.checkOutPrefilled = true;
        this.overtimeMinutes = null;
    }

    /**
     * Moves a forgotten check-out's pre-filled time as part of its approval - a dumb setter: the service checks the
     * "between the check-in and the day's limit" rule (TR-ATT-31; the limit is the shift end, or the moment the
     * assignment ended when that came earlier, plan §18 AO-Q3) and writes the {@code AttendanceAdjustment} audit row
     * first. {@link #checkOutPrefilled} stays true: it records that the time originated as a system stand-in.
     */
    public void editCheckOutAt(Instant newCheckOutAt) {
        this.checkOutAt = newCheckOutAt;
    }

    /**
     * Records (or corrects) a PIECE_RATE day's completed units - overwrites any previous figure (the service supersedes
     * the old {@code UNITS} decision and opens a new one).
     */
    public void recordUnitsCompleted(BigDecimal unitsCompleted, UUID recordedByAdminId) {
        this.unitsCompleted = unitsCompleted;
        this.unitsRecordedByAdminId = recordedByAdminId;
    }

    /**
     * A rejected manual entry (plan §18 AN-2): the day doesn't count, so it becomes {@code outcome} and loses the entered
     * times, its overtime and its units. {@code outcome} is an absence (excused when leave covers it, else unexcused), or
     * {@link AttendanceStatus#WEEK_OFF} when the date is one of the assignment's week-off days: an unworked week-off,
     * never an absence (plan §18 AP-3; the service picks the outcome). The entered times stay on the rejected
     * {@code MANUAL_ENTRY} decision. {@code entryMethod} stays {@code MANUAL} (where the row came from); an admin may
     * enter a corrected manual entry for the day ({@link #reapplyManualEntry}). {@link #checkOutPrefilled} stays as it is:
     * a day that had a forgotten check-out keeps that mark, so a corrected entry stays capped at the day's limit (plan
     * §18 AO-5, AO-Q3). Never for a day whose check-out was face-verified: that punch proves the worker was there and
     * would be lost (the service refuses such a rejection first, plan §18 AO-17).
     */
    public void rejectManualEntry(AttendanceStatus outcome) {
        if (outcome != AttendanceStatus.ABSENT_EXCUSED && outcome != AttendanceStatus.ABSENT_UNEXCUSED
                && outcome != AttendanceStatus.WEEK_OFF) {
            throw new IllegalArgumentException("A rejected manual entry becomes an absence or a week-off, not " + outcome);
        }
        if (Boolean.TRUE.equals(checkOutFaceVerified)) {
            throw new IllegalStateException("A day with a face-verified check-out can't lose it to a rejected manual entry");
        }
        this.status = outcome;
        this.checkInAt = null;
        this.checkOutAt = null;
        this.overtimeMinutes = null;
        this.unitsCompleted = null;
        this.unitsRecordedByAdminId = null;
    }
}
