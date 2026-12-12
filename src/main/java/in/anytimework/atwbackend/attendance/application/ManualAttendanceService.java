package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceAdjustment;
import in.anytimework.atwbackend.attendance.domain.AttendanceAdjustmentRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalReason;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Manual attendance entry (single + bulk), the forgotten-check-out flow, and the admin approval both
 * share - the three admin-side interventions on an {@link Attendance} row that this task builds (the
 * ordinary ONLINE_PUNCH write path and the daily-fact derivation engine belong to the concurrently-built
 * other half of this module - see {@link Attendance}'s own class Javadoc). Authorization ({@code
 * attendance.manual_entry}/{@code .approve}/{@code .mark_forgotten_checkout}) is left entirely to the
 * admin controller, this codebase's standing "service layer has zero permission checks" convention.
 *
 * <p><strong>Self-approval detection (recordManualAttendance/recordManualAttendanceBulk).</strong> A
 * manual entry ordinarily needs a DIFFERENT admin's approval - but if the recorder is the only admin who
 * could ever plausibly approve it, demanding a second approval would simply deadlock the record forever.
 * This class detects that by asking {@link AdminActorLookupService#existsOtherAdminWithPermission}
 * whether any OTHER admin currently holds {@value #ATTENDANCE_APPROVE_PERMISSION} (directly, or via
 * super-admin, which implicitly holds every permission) - if none does, the row is stamped {@code
 * SELF_APPROVED} immediately (by the recorder, at creation time) instead of {@code PENDING_APPROVAL}; an
 * already-{@code SELF_APPROVED} row never needs a second {@link #approveAttendance} call at all (see that
 * method's own Javadoc).</p>
 *
 * <p><strong>Forgotten check-out - a distinct, stricter flow from ordinary manual entry.</strong> {@link
 * #markForgottenCheckout} is a deliberately TRIGGER-AGNOSTIC admin action (callable directly by an admin
 * clicking "flag as forgotten", or later by a scheduled sweep - this task does not build that scheduler,
 * since a correct automatic cutoff policy depends on the concurrently-built daily-fact engine's own
 * scheduling infrastructure; a reasonable cutoff for that future sweep would be "scheduled shift-end plus
 * a few hours' buffer", left as a recommendation, not built here). It pre-fills {@link Attendance#getCheckOutAt()}
 * with the vacancy's own SCHEDULED shift-end instant (never an observed time), and the resulting row can
 * only ever be approved with an edited check-out time AT OR BEFORE that same scheduled shift-end - see
 * {@link #approveAttendance}'s own ceiling check. The governing spec additionally requires the COMPANY
 * OWNER specifically (not just any {@code attendance.approve} holder) to approve a forgotten check-out -
 * this codebase has no company-portal auth or "owner" concept distinct from an admin permission yet (no
 * company-facing login exists at all), so that specific requirement is a KNOWN, DOCUMENTED LIMITATION
 * this admin-side-only round cannot enforce: {@link #approveAttendance} treats a forgotten-checkout
 * approval the same as an ordinary manual one (any {@code attendance.approve} holder) until company-portal
 * roles exist.</p>
 */
@Service
public class ManualAttendanceService {

    /** Must stay in sync with {@code AdminAttendanceController}'s {@code @PreAuthorize} value and the {@code attendance.approve} row {@code V54} inserts. */
    static final String ATTENDANCE_APPROVE_PERMISSION = "attendance.approve";

    private final AttendanceRepository attendances;
    private final AttendanceAdjustmentRepository adjustments;
    private final VacancyAssignmentLookupService vacancyApplicationLookup;
    private final WorkerLookupService workerLookup;
    private final AdminActorLookupService adminActorLookup;
    private final Clock clock;
    private final TransactionTemplate requiresNewTransaction;

    public ManualAttendanceService(AttendanceRepository attendances, AttendanceAdjustmentRepository adjustments,
                                   VacancyAssignmentLookupService vacancyApplicationLookup, WorkerLookupService workerLookup,
                                   AdminActorLookupService adminActorLookup, Clock clock, PlatformTransactionManager transactionManager) {
        this.attendances = attendances;
        this.adjustments = adjustments;
        this.vacancyApplicationLookup = vacancyApplicationLookup;
        this.workerLookup = workerLookup;
        this.adminActorLookup = adminActorLookup;
        this.clock = clock;
        this.requiresNewTransaction = new TransactionTemplate(transactionManager);
        this.requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Records (or corrects an existing row for the same assignment/date - see {@link
     * Attendance#reapplyManualEntry}) one worker's attendance for a day that could not be punched online.
     * {@code checkInAt} is required (a manual entry asserts the worker WAS present; there is no "manually
     * record an absence" concept here - absence is a derived fact the daily-fact engine computes, never
     * something this method asserts); {@code checkOutAt} may be omitted (the shift may still be ongoing).
     * Rejects a future {@code attendanceDate} and a {@code checkOutAt} before {@code checkInAt}.
     */
    @Transactional
    public AttendanceDetailView recordManualAttendance(UUID vacancyApplicationId, LocalDate attendanceDate,
                                                       Instant checkInAt, Instant checkOutAt, UUID recordedByAdminId) {
        return recordOne(vacancyApplicationId, attendanceDate, checkInAt, checkOutAt, recordedByAdminId, false);
    }

    /**
     * The bulk sibling of {@link #recordManualAttendance} - one shared date/check-in/check-out applied
     * across several workers' assignments in one admin action (each resulting row is stamped {@code
     * isBulkEntry = true} - see {@link Attendance}'s own class Javadoc). Partial success is the expected
     * outcome, not an all-or-nothing failure - each item's {@link #recordOne} attempt therefore runs in its
     * OWN {@code REQUIRES_NEW} transaction ({@link #requiresNewTransaction}), not inside one shared
     * transaction spanning the whole loop. This method is deliberately NOT itself {@code @Transactional}:
     * {@code recordOne} calls {@code vacancyApplicationLookup.get(...)}, itself a separately-proxied
     * {@code @Transactional(readOnly = true)} bean - when that throws for an unknown id, Spring marks the
     * CURRENT physical transaction rollback-only the moment the exception crosses THAT bean's own proxy
     * boundary, regardless of whether an outer caller goes on to catch it. A single shared transaction
     * across the whole loop would therefore silently fail EVERY item (not just the bad one) with an opaque
     * {@code UnexpectedRollbackException} at the very end, contradicting this method's own partial-success
     * contract - confirmed by an actual failing id surfacing exactly that exception before this fix. Mirrors
     * {@code IndustryService.bulkDelete}'s identical {@code TransactionTemplate}/{@code REQUIRES_NEW} fix
     * for the same underlying issue.
     */
    public BulkActionResult recordManualAttendanceBulk(List<UUID> vacancyApplicationIds, LocalDate attendanceDate,
                                                        Instant checkInAt, Instant checkOutAt, UUID recordedByAdminId) {
        int successCount = 0;
        List<BulkActionFailure> failures = new ArrayList<>();
        for (UUID vacancyApplicationId : vacancyApplicationIds) {
            try {
                requiresNewTransaction.executeWithoutResult(status ->
                        recordOne(vacancyApplicationId, attendanceDate, checkInAt, checkOutAt, recordedByAdminId, true));
                successCount++;
            } catch (ApplicationException e) {
                failures.add(new BulkActionFailure(vacancyApplicationId, e.getMessage()));
            }
        }
        return new BulkActionResult(successCount, failures);
    }

    private AttendanceDetailView recordOne(UUID vacancyApplicationId, LocalDate attendanceDate, Instant checkInAt,
                                           Instant checkOutAt, UUID recordedByAdminId, boolean bulkEntry) {
        if (checkInAt == null) {
            throw new ValidationException("checkInAt is required.");
        }
        if (attendanceDate == null) {
            throw new ValidationException("attendanceDate is required.");
        }
        if (attendanceDate.isAfter(LocalDate.now(clock))) {
            throw new ValidationException("Cannot record attendance for a future date.");
        }
        if (checkOutAt != null && checkOutAt.isBefore(checkInAt)) {
            throw new ValidationException("checkOutAt cannot be before checkInAt.");
        }
        // Also the existence check for vacancyApplicationId (throws ResourceNotFoundException) - its
        // result is unused here but reused by toDetailView below, so this is not a wasted lookup.
        VacancyAssignmentSummary summary = vacancyApplicationLookup.get(vacancyApplicationId);

        Attendance attendance = attendances
                .findByVacancyApplicationIdAndAttendanceDateForUpdate(vacancyApplicationId, attendanceDate)
                .orElse(null);
        if (attendance == null) {
            attendance = new Attendance(vacancyApplicationId, attendanceDate, checkInAt, checkOutAt, recordedByAdminId, bulkEntry);
        } else {
            // The SAME "never move a forgotten check-out later than the vacancy's scheduled shift-end"
            // ceiling approveAttendance enforces (see that method's own Javadoc) - without this check here,
            // re-entering the same day through this method would silently bypass it: reapplyManualEntry
            // unconditionally relabels approvalReason to MANUAL_ENTRY, so a SUBSEQUENT approveAttendance
            // call on this same row would no longer even recognise it as a forgotten check-out to re-check.
            if (attendance.getApprovalReason() == ApprovalReason.FORGOTTEN_CHECKOUT && checkOutAt != null) {
                Instant ceiling = scheduledShiftEndInstant(attendanceDate, summary);
                if (checkOutAt.isAfter(ceiling)) {
                    throw new BusinessRuleException("A forgotten check-out's time can never be edited to later than the "
                            + "vacancy's scheduled shift-end (" + ceiling + "); approve it instead to make a smaller correction.");
                }
            }
            attendance.reapplyManualEntry(checkInAt, checkOutAt, recordedByAdminId, bulkEntry);
        }
        if (!adminActorLookup.existsOtherAdminWithPermission(recordedByAdminId, ATTENDANCE_APPROVE_PERMISSION)) {
            attendance.markSelfApproved(recordedByAdminId, clock.instant());
        }
        attendance = attendances.save(attendance);
        return toDetailView(attendance, summary);
    }

    /**
     * Explicit, trigger-agnostic action flagging {@code attendanceId} as a forgotten check-out - see this
     * class's own Javadoc for why no automatic scheduled sweep is built this round. Rejects a row with no
     * check-in at all (nothing to approve a "forgotten checkout" against) or one that already carries a
     * REAL (non-prefilled) check-out time. Pre-fills {@link Attendance#getCheckOutAt()} with the vacancy's
     * own scheduled shift-end INSTANT, correctly resolved against the night-shift "belongs to the date it
     * starts" rule (see {@code VacancyAssignmentSummary}'s own Javadoc) - never the worker's actual
     * departure time, since by definition there is none recorded.
     */
    @Transactional
    public AttendanceDetailView markForgottenCheckout(UUID attendanceId) {
        Attendance attendance = attendances.findByIdForUpdate(attendanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Attendance record not found"));
        if (attendance.getCheckInAt() == null) {
            throw new BusinessRuleException("Cannot mark a forgotten check-out for a row with no check-in recorded at all.");
        }
        if (attendance.getCheckOutAt() != null && !attendance.isCheckOutPrefilled()) {
            throw new BusinessRuleException("This row already has a real check-out time recorded.");
        }
        VacancyAssignmentSummary summary = vacancyApplicationLookup.get(attendance.getVacancyApplicationId());
        attendance.markForgottenCheckout(scheduledShiftEndInstant(attendance.getAttendanceDate(), summary));
        attendance = attendances.save(attendance);
        return toDetailView(attendance, summary);
    }

    /**
     * Approves a {@code PENDING_APPROVAL} row. Rejected if the row is {@code SELF_APPROVED} (it was
     * already resolved at creation - see this class's own Javadoc on self-approval detection; calling this
     * again would be a redundant, confusing second "approval" of something nobody is actually waiting on),
     * if it is not currently pending at all, or if {@code approvingAdminId} is the SAME admin who recorded
     * it (a different admin must approve - the entire point of requiring approval).
     *
     * <p>{@code editedCheckOutAt}, when supplied and different from the row's current value, is applied
     * via {@link Attendance#editCheckOutAt} and logged as an {@link AttendanceAdjustment} (old/new/who) -
     * but for a row whose {@code approvalReason} is {@code FORGOTTEN_CHECKOUT} specifically, the edited
     * time may NEVER be later than the vacancy's own scheduled shift-end (it may only move DOWN toward the
     * actual, earlier departure time if known) - rejected with {@link BusinessRuleException} otherwise. An
     * ordinary {@code MANUAL_ENTRY} row carries no such ceiling.</p>
     */
    @Transactional
    public AttendanceDetailView approveAttendance(UUID attendanceId, UUID approvingAdminId, Instant editedCheckOutAt) {
        Attendance attendance = attendances.findByIdForUpdate(attendanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Attendance record not found"));
        if (attendance.getApprovalStatus() == ApprovalStatus.SELF_APPROVED) {
            throw new BusinessRuleException(
                    "This row was already self-approved at creation (no other eligible admin existed) and needs no further approval.");
        }
        if (attendance.getApprovalStatus() != ApprovalStatus.PENDING_APPROVAL) {
            throw new BusinessRuleException("This row is not pending approval (current approvalStatus: "
                    + attendance.getApprovalStatus() + ").");
        }
        if (Objects.equals(attendance.getRecordedByAdminId(), approvingAdminId)) {
            throw new BusinessRuleException("The admin who recorded this entry cannot also approve it; a different admin must approve.");
        }

        VacancyAssignmentSummary summary = null;
        if (editedCheckOutAt != null && !editedCheckOutAt.equals(attendance.getCheckOutAt())) {
            if (attendance.getApprovalReason() == ApprovalReason.FORGOTTEN_CHECKOUT) {
                summary = vacancyApplicationLookup.get(attendance.getVacancyApplicationId());
                Instant ceiling = scheduledShiftEndInstant(attendance.getAttendanceDate(), summary);
                if (editedCheckOutAt.isAfter(ceiling)) {
                    throw new BusinessRuleException("A forgotten check-out's time can never be edited to later than the "
                            + "vacancy's scheduled shift-end (" + ceiling + ").");
                }
            }
            String oldValue = attendance.getCheckOutAt() == null ? null : attendance.getCheckOutAt().toString();
            adjustments.save(new AttendanceAdjustment(attendance.getId(), "check_out_at", oldValue,
                    editedCheckOutAt.toString(), approvingAdminId, null));
            attendance.editCheckOutAt(editedCheckOutAt);
        }
        attendance.approve(approvingAdminId, clock.instant());
        attendance = attendances.save(attendance);
        return summary != null ? toDetailView(attendance, summary) : toDetailView(attendance);
    }

    /**
     * Records a PIECE_RATE day's completed-units count - same admin-proxy/maker-checker shape as
     * {@link #recordManualAttendance} (see this class's own Javadoc on self-approval detection), applied to
     * the row's SEPARATE units-approval track (see {@link Attendance#recordUnitsCompleted}'s own Javadoc for
     * why this is not the same column pair the day-level approval already uses). Rejects a non-PIECE_RATE
     * assignment, a non-{@code PRESENT} day (units only make sense for a day actually worked), and a
     * negative units count.
     */
    @Transactional
    public AttendanceDetailView recordUnitsCompleted(UUID attendanceId, BigDecimal unitsCompleted, UUID recordedByAdminId) {
        if (unitsCompleted == null || unitsCompleted.signum() < 0) {
            throw new ValidationException("unitsCompleted is required and cannot be negative.");
        }
        Attendance attendance = attendances.findByIdForUpdate(attendanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Attendance record not found"));
        if (attendance.getStatus() != AttendanceStatus.PRESENT) {
            throw new BusinessRuleException(
                    "Units-completed can only be recorded for a PRESENT day (current status: " + attendance.getStatus() + ").");
        }
        VacancyAssignmentSummary summary = vacancyApplicationLookup.get(attendance.getVacancyApplicationId());
        if (summary.vacancyType() != VacancyType.PIECE_RATE) {
            throw new BusinessRuleException("Units-completed can only be recorded for a PIECE_RATE assignment.");
        }
        attendance.recordUnitsCompleted(unitsCompleted, recordedByAdminId);
        if (!adminActorLookup.existsOtherAdminWithPermission(recordedByAdminId, ATTENDANCE_APPROVE_PERMISSION)) {
            attendance.markUnitsSelfApproved(recordedByAdminId, clock.instant());
        }
        attendance = attendances.save(attendance);
        return toDetailView(attendance, summary);
    }

    /**
     * Approves a {@code PENDING_APPROVAL} units-completed figure - the units counterpart of
     * {@link #approveAttendance}, with the identical self-approval/same-admin/not-pending rejections (see
     * that method's own Javadoc), operating on {@link Attendance#getUnitsApprovalStatus()} instead.
     */
    @Transactional
    public AttendanceDetailView approveUnits(UUID attendanceId, UUID approvingAdminId) {
        Attendance attendance = attendances.findByIdForUpdate(attendanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Attendance record not found"));
        if (attendance.getUnitsApprovalStatus() == ApprovalStatus.SELF_APPROVED) {
            throw new BusinessRuleException("This row's units were already self-approved at creation (no other "
                    + "eligible admin existed) and need no further approval.");
        }
        if (attendance.getUnitsApprovalStatus() != ApprovalStatus.PENDING_APPROVAL) {
            throw new BusinessRuleException("This row's units are not pending approval (current unitsApprovalStatus: "
                    + attendance.getUnitsApprovalStatus() + ").");
        }
        if (Objects.equals(attendance.getUnitsRecordedByAdminId(), approvingAdminId)) {
            throw new BusinessRuleException("The admin who recorded the units cannot also approve them; a different admin must approve.");
        }
        attendance.approveUnits(approvingAdminId, clock.instant());
        attendance = attendances.save(attendance);
        return toDetailView(attendance);
    }

    /** The scheduled shift-end INSTANT for {@code attendanceDate}, honoring "a night shift belongs to the date it starts" - the end time falls on the NEXT calendar day whenever it is earlier-in-the-day than the start time. */
    private Instant scheduledShiftEndInstant(LocalDate attendanceDate, VacancyAssignmentSummary summary) {
        LocalDate shiftEndDate = summary.shiftEndTime().isBefore(summary.shiftStartTime())
                ? attendanceDate.plusDays(1) : attendanceDate;
        return LocalDateTime.of(shiftEndDate, summary.shiftEndTime()).atZone(clock.getZone()).toInstant();
    }

    private AttendanceDetailView toDetailView(Attendance attendance) {
        return toDetailView(attendance, vacancyApplicationLookup.get(attendance.getVacancyApplicationId()));
    }

    private AttendanceDetailView toDetailView(Attendance attendance, VacancyAssignmentSummary appSummary) {
        WorkerSummary worker = resolveWorkerOrNull(appSummary.workerId());
        List<AttendanceAdjustment> adjustmentRows = adjustments.findByAttendanceIdOrderByCreatedAtAsc(attendance.getId());

        Set<UUID> adminIds = new HashSet<>();
        if (attendance.getRecordedByAdminId() != null) {
            adminIds.add(attendance.getRecordedByAdminId());
        }
        if (attendance.getApprovedByAdminId() != null) {
            adminIds.add(attendance.getApprovedByAdminId());
        }
        adjustmentRows.forEach(a -> adminIds.add(a.getChangedByAdminId()));
        Map<UUID, String> adminNames = adminActorLookup.findNames(adminIds);

        AttendanceView row = new AttendanceView(attendance.getId(), attendance.getVacancyApplicationId(), appSummary.workerId(),
                worker != null ? worker.workerCode() : "Unknown worker", worker != null ? worker.fullName() : "Unknown worker",
                attendance.getAttendanceDate(), attendance.getStatus(), attendance.getEntryMethod(), attendance.getCheckInAt(),
                attendance.getCheckOutAt(), attendance.isCheckOutPrefilled(), attendance.getOvertimeMinutes(),
                attendance.getApprovalStatus(), attendance.getApprovalReason(), attendance.isBulkEntry(),
                attendance.getUnitsCompleted(), attendance.getUnitsApprovalStatus());

        // Unlike ActorRefs.fromAdminId's own "null means SYSTEM" convention (right for an automatic
        // transition), a null recordedBy/approvedBy here genuinely means "nobody yet" (not yet approved) -
        // so this stays a plain null, never ActorRef.SYSTEM, for the frontend to render as "pending".
        ActorRef recordedBy = attendance.getRecordedByAdminId() == null ? null
                : ActorRefs.fromAdminId(attendance.getRecordedByAdminId(), adminNames);
        ActorRef approvedBy = attendance.getApprovedByAdminId() == null ? null
                : ActorRefs.fromAdminId(attendance.getApprovedByAdminId(), adminNames);
        List<AttendanceAdjustmentView> adjustmentViews = adjustmentRows.stream()
                .map(a -> new AttendanceAdjustmentView(a.getId(), a.getFieldName(), a.getOldValue(), a.getNewValue(),
                        ActorRefs.fromAdminId(a.getChangedByAdminId(), adminNames), a.getReason(), a.getCreatedAt()))
                .toList();
        return new AttendanceDetailView(row, recordedBy, approvedBy, adjustmentViews);
    }

    /**
     * Deliberately NOT {@code workerLookup.get(workerId)} wrapped in try/catch: {@code get}'s
     * {@code ResourceNotFoundException}, thrown from {@code WorkerLookupServiceImpl}'s own
     * {@code @Transactional} boundary, marks THIS method's ambient transaction rollback-only the instant
     * it propagates out of that bean, poisoning the caller even though the exception looked fully
     * handled here - the exact class of bug this class's own {@link #recordManualAttendanceBulk}
     * Javadoc already describes for a different call ({@code vacancyApplicationLookup.get}), just not
     * yet applied here. {@link WorkerLookupService#getAll} simply omits an id that doesn't resolve,
     * never throwing in the first place - same tolerant contract as
     * {@code VacancyApplicationService.resolveWorkers}.
     */
    private WorkerSummary resolveWorkerOrNull(UUID workerId) {
        return workerLookup.getAll(List.of(workerId)).get(workerId);
    }
}
