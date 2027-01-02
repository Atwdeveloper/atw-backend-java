package in.anytimework.atwbackend.devseed;

import in.anytimework.atwbackend.attendance.application.AttendanceApprovalService;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalView;
import in.anytimework.atwbackend.attendance.application.AttendanceDetailView;
import in.anytimework.atwbackend.attendance.leave.application.LeaveApplicationService;
import in.anytimework.atwbackend.attendance.application.ManualAttendanceService;
import in.anytimework.atwbackend.attendance.leave.application.WorkerElBalanceService;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Dev-seed phase 4: backdated attendance history for every assignment, from its start up to yesterday
 * ({@link SeedContext#yesterday()} - never a fixed date, so the payroll sweep and the missed-day close-out, which both
 * look at every day up to yesterday, find a complete history and don't mark the seeded workers absent), plus
 * future-dated leave applications and EL balances. The deliberate gaps (warehouse_packer's no-show, loader_a's three
 * missing days) are turned into absences later by the close-out that {@code runSweep()} runs first - see
 * {@link DevDataSeeder}.
 *
 * <p><strong>Why a SECOND admin matters here.</strong> A manual entry and recorded units are requests decided by a
 * different admin, and they are self-approved at once whenever no admin OTHER than the recorder holds the approve
 * permission (by design, not a bug - see {@code ManualAttendanceService}). With only one admin in the database, EVERY
 * request created here would instantly show {@code SELF_APPROVED} and the approvals queue could never have anything
 * genuinely pending to demo. Recording as one admin and approving as the other through the approvals queue's own
 * service (both super-admins - see {@link SeedContext#secondAdminId}) keeps most days cleanly {@code APPROVED}, and a
 * deliberate few requests are left pending on purpose instead. Those few sit at the end of the history
 * ({@link SeedContext#lastWorkday()}), where the sweep reports them as the first unfinished day of their assignment
 * (since step 1h-3 it carries on past them, and the settled mark stops before them).</p>
 *
 * <p><strong>Why no OVERTIME credit is seeded anywhere.</strong> A manual entry records overtime from its times (payroll
 * redesign step 1h-2), but every seeded check-out is within the grace after the shift end, so none is recorded. Nobody
 * works a Sunday either, so there is no week-off-work credit.</p>
 */
@Component
public class DevSeedAttendance {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final ManualAttendanceService manualAttendanceService;
    private final AttendanceApprovalService approvalService;
    private final AttendanceRepository attendanceRepository;
    private final LeaveApplicationService leaveApplicationService;
    private final WorkerElBalanceService workerElBalanceService;
    private final Clock clock;

    public DevSeedAttendance(ManualAttendanceService manualAttendanceService, AttendanceApprovalService approvalService,
                             AttendanceRepository attendanceRepository, LeaveApplicationService leaveApplicationService,
                             WorkerElBalanceService workerElBalanceService, Clock clock) {
        this.manualAttendanceService = manualAttendanceService;
        this.approvalService = approvalService;
        this.attendanceRepository = attendanceRepository;
        this.leaveApplicationService = leaveApplicationService;
        this.workerElBalanceService = workerElBalanceService;
        this.clock = clock;
    }

    /** Step 1: every worker's attendance up to yesterday, except Ajay's (see the two machine_operator_a methods). */
    public void seedMostAttendance(SeedContext ctx) {
        seedSecurityGuardAttendance(ctx);
        seedHousekeepingAttendance(ctx);
        seedMasonAttendance(ctx);
        seedSiteSupervisorAttendance(ctx);
        seedMachineOperatorBOnly(ctx);
        // machine_operator_a (Ajay) is deliberately NOT seeded here - see seedMachineOperatorAFirstDay/
        // seedMachineOperatorARemainder's own Javadoc on why his history must be split around the first sweep.
        // warehouse_packer: deliberately zero rows - see DevSeedVacancies for the day-1-no-show story.
        seedLoaderAttendance(ctx);

        seedElBalances(ctx);
        seedLeaveApplications(ctx);
    }

    // --- Security Guard (night shift, 22:00-06:00+1) ------------------------------------------------

    private void seedSecurityGuardAttendance(SeedContext ctx) {
        UUID a = ctx.assignments.get("security_guard_a");
        for (LocalDate date : workingDays(LocalDate.of(2026, 10, 1), ctx.yesterday())) {
            recordAndApproveNightShift(ctx, a, date, 22, 3, 6, 2);
        }

        UUID b = ctx.assignments.get("security_guard_b");
        LocalDate strayAbsence = LocalDate.of(2026, 11, 20);
        // Two working days before the end, so the two approved days after it show the sweep waiting on it.
        LocalDate forgottenCheckoutDay = previousWorkday(previousWorkday(ctx.lastWorkday()));
        for (LocalDate date : workingDays(LocalDate.of(2026, 10, 15), ctx.yesterday())) {
            if (date.equals(strayAbsence) || date.equals(forgottenCheckoutDay)) {
                continue;
            }
            recordAndApproveNightShift(ctx, b, date, 22, 10, 6, 5);
        }
        // An isolated, non-consecutive unexcused absence - same constructor closeOutMissedDays itself
        // uses for a derived absence (AttendanceServiceTest exercises this exact constructor directly),
        // so this is a faithful, side-effect-free direct write, not a service-layer bypass of real logic.
        attendanceRepository.save(new Attendance(b, strayAbsence, AttendanceStatus.ABSENT_UNEXCUSED));
        // Forgotten-checkout demo, deliberately left pending (pending worklist item #1): the worker checked in by face
        // and never checked out. A punch can't be made for a past shift, so the open day is written directly, as that
        // face check-in left it (no location, a passing score), then flagged through the real service.
        Attendance open = attendanceRepository.save(new Attendance(b, forgottenCheckoutDay,
                atIst(forgottenCheckoutDay, 22, 10), null, null, false, "devseed-kiosk", true, 0.97));
        manualAttendanceService.markForgottenCheckout(open.getId(), ctx.superAdminId);

        UUID c = ctx.assignments.get("security_guard_c");
        for (LocalDate date : workingDays(LocalDate.of(2026, 10, 1), ctx.yesterday())) {
            recordAndApproveNightShift(ctx, c, date, 22, 0, 6, 0);
        }
        // security_guard_d: fresh hire today, deliberately zero attendance rows.
    }

    /**
     * A night shift's day, checked out the next morning. Skipped when that morning hasn't come yet (the seeder run
     * between midnight and the shift end): a manual entry can't record a time still to come, and the shift is still
     * going on, so the close-out doesn't count it as missed either.
     */
    private void recordAndApproveNightShift(SeedContext ctx, UUID assignmentId, LocalDate date, int checkInHour,
                                             int checkInMinute, int checkOutHour, int checkOutMinute) {
        Instant checkIn = atIst(date, checkInHour, checkInMinute);
        Instant checkOut = atIst(date.plusDays(1), checkOutHour, checkOutMinute);
        if (checkOut.isAfter(clock.instant())) {
            return;
        }
        recordAndApproveDay(ctx, assignmentId, date, checkIn, checkOut);
    }

    // --- Housekeeping (day shift, 09:00-18:00) -------------------------------------------------------

    private void seedHousekeepingAttendance(SeedContext ctx) {
        UUID a = ctx.assignments.get("housekeeping_a");
        for (LocalDate date : workingDays(LocalDate.of(2026, 11, 1), ctx.yesterday())) {
            recordAndApproveDay(ctx, a, date, atIst(date, 9, 3), atIst(date, 18, 5));
        }

        UUID b = ctx.assignments.get("housekeeping_b");
        LocalDate pendingDay = ctx.lastWorkday();
        for (LocalDate date : workingDays(LocalDate.of(2026, 11, 1), ctx.yesterday())) {
            if (!date.equals(pendingDay)) {
                recordAndApproveDay(ctx, b, date, atIst(date, 9, 4), atIst(date, 18, 2));
            }
        }
        // The last working day's entry left genuinely pending (pending worklist item #2 - a MANUAL_ENTRY request).
        manualAttendanceService.recordManualAttendance(b, pendingDay, atIst(pendingDay, 9, 6), atIst(pendingDay, 18, 1), ctx.secondAdminId);
    }

    // --- Mason Labourer (PIECE_RATE, 08:00-17:00) ----------------------------------------------------

    private void seedMasonAttendance(SeedContext ctx) {
        UUID a = ctx.assignments.get("mason_a");
        LocalDate lowEarningDay = LocalDate.of(2026, 11, 5);
        for (LocalDate date : workingDays(LocalDate.of(2026, 10, 15), ctx.yesterday())) {
            UUID attendanceId = recordAndApproveDay(ctx, a, date, atIst(date, 8, 5), atIst(date, 17, 5));
            BigDecimal units = date.equals(lowEarningDay) ? new BigDecimal("8") : new BigDecimal("35");
            recordAndApproveUnits(ctx, attendanceId, units);
        }

        UUID b = ctx.assignments.get("mason_b");
        LocalDate pendingUnitsDay = ctx.lastWorkday();
        for (LocalDate date : workingDays(LocalDate.of(2026, 10, 15), ctx.yesterday())) {
            if (!date.equals(pendingUnitsDay)) {
                UUID attendanceId = recordAndApproveDay(ctx, b, date, atIst(date, 8, 2), atIst(date, 17, 3));
                recordAndApproveUnits(ctx, attendanceId, new BigDecimal("32"));
            }
        }
        // The day approved normally, but its units left pending (pending worklist item #3 - a UNITS request).
        UUID pendingAttendanceId = recordAndApproveDay(ctx, b, pendingUnitsDay, atIst(pendingUnitsDay, 8, 2), atIst(pendingUnitsDay, 17, 3));
        manualAttendanceService.recordUnitsCompleted(pendingAttendanceId, new BigDecimal("30"), ctx.secondAdminId);
    }

    // --- Site Supervisor (SALARY, 09:00-18:00, longest history for month-close) -----------------------

    private void seedSiteSupervisorAttendance(SeedContext ctx) {
        UUID assignmentId = ctx.assignments.get("site_supervisor");
        for (LocalDate date : workingDays(LocalDate.of(2026, 9, 15), ctx.yesterday())) {
            recordAndApproveDay(ctx, assignmentId, date, atIst(date, 9, 2), atIst(date, 18, 3));
        }
    }

    // --- Machine Operator (SALARY, unpaid 2-day trial) ------------------------------------------------

    /**
     * Worker B (Sanjay) only: exactly ONE day on record - the last working day, the day he joined (see
     * {@code DevSeedVacancies}) - nowhere near the 2-day trial threshold. The first sweep saves it HELD; he is let go
     * today ({@code DevSeedVacancies.endMachineOperatorBTrialFail}), and the full sweep then forfeits his HELD credits
     * and settles the assignment.
     */
    private void seedMachineOperatorBOnly(SeedContext ctx) {
        UUID b = ctx.assignments.get("machine_operator_b");
        LocalDate onlyDay = ctx.lastWorkday();
        recordAndApproveDay(ctx, b, onlyDay, atIst(onlyDay, 9, 0), atIst(onlyDay, 18, 0));
    }

    /**
     * Worker A (Ajay), day one ONLY - deliberately kept to a single PRESENT day so the first sweep lands strictly
     * below the 2-day trial threshold and saves a genuine HELD credit (see {@code AttendanceService.isTrialPassed}'s
     * "strictly greater than the threshold" rule: one shift's worth of worked time can never exceed a two-shift
     * threshold). See {@link #seedMachineOperatorARemainder} for the rest of his history, and {@code DevDataSeeder}'s
     * class Javadoc for why the two halves must be seeded on either side of the first sweep.
     */
    public void seedMachineOperatorAFirstDay(SeedContext ctx) {
        UUID a = ctx.assignments.get("machine_operator_a");
        LocalDate day1 = LocalDate.of(2026, 11, 16);
        recordAndApproveDay(ctx, a, day1, atIst(day1, 9, 1), atIst(day1, 18, 1));
    }

    /**
     * Step 4: the rest of Ajay's history, up to yesterday, seeded only after the first sweep has saved his day-1 HELD
     * credit. With it his trial is passed, so the full sweep releases that credit.
     */
    public void seedMachineOperatorARemainder(SeedContext ctx) {
        UUID a = ctx.assignments.get("machine_operator_a");
        for (LocalDate date : workingDays(LocalDate.of(2026, 11, 17), ctx.yesterday())) {
            recordAndApproveDay(ctx, a, date, atIst(date, 9, 1), atIst(date, 18, 1));
        }
    }

    // --- Loader (DAILY, 3-consecutive-absence auto-exit vs. a healthy contrast worker) -----------------

    private void seedLoaderAttendance(SeedContext ctx) {
        UUID a = ctx.assignments.get("loader_a");
        for (LocalDate date : workingDays(LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 28))) {
            recordAndApproveDay(ctx, a, date, atIst(date, 8, 4), atIst(date, 17, 4));
        }
        // Deliberately nothing from 2026-11-30 onward - the close-out derives 3 consecutive
        // ABSENT_UNEXCUSED days (Nov 30, Dec 1, Dec 2 - none of these are Sundays) and auto-exits on the 3rd.

        UUID b = ctx.assignments.get("loader_b");
        for (LocalDate date : workingDays(LocalDate.of(2026, 11, 23), ctx.yesterday())) {
            recordAndApproveDay(ctx, b, date, atIst(date, 8, 1), atIst(date, 17, 2));
        }
    }

    // --- Leave applications (must be strictly future-dated - LeaveApplicationService.apply's own rule) ---

    /** Dated a few working days after today, never a fixed date: the leave service refuses a date that isn't in the future. */
    private void seedLeaveApplications(SeedContext ctx) {
        UUID approved = leaveApplicationService.apply(ctx.assignments.get("security_guard_a"), workdayAfter(ctx, 2)).id();
        leaveApplicationService.decide(approved, true, ctx.secondAdminId);

        UUID approvedWithEl = leaveApplicationService.apply(ctx.assignments.get("site_supervisor"), workdayAfter(ctx, 6)).id();
        leaveApplicationService.decide(approvedWithEl, true, ctx.secondAdminId);

        UUID rejected = leaveApplicationService.apply(ctx.assignments.get("machine_operator_a"), workdayAfter(ctx, 9)).id();
        leaveApplicationService.decide(rejected, false, ctx.secondAdminId);

        // Left PENDING on purpose - a live "awaiting decision" example in the UI.
        leaveApplicationService.apply(ctx.assignments.get("mason_a"), workdayAfter(ctx, 16));
    }

    private void seedElBalances(SeedContext ctx) {
        setElBalance(ctx, "security_guard_a", "blueoak");
        setElBalance(ctx, "security_guard_b", "blueoak");
        setElBalance(ctx, "housekeeping_a", "blueoak");
        setElBalance(ctx, "housekeeping_b", "blueoak");
        setElBalance(ctx, "mason_a", "shreeram");
        setElBalance(ctx, "mason_b", "shreeram");
        setElBalance(ctx, "site_supervisor", "shreeram");
        setElBalance(ctx, "machine_operator_a", "apex");
        setElBalance(ctx, "loader_a", "metro");
        setElBalance(ctx, "loader_b", "metro");
    }

    private void setElBalance(SeedContext ctx, String workerKey, String companyKey) {
        workerElBalanceService.setAccruedDays(ctx.workers.get(workerKey), ctx.companies.get(companyKey), new BigDecimal("6"));
    }

    // --- shared helpers --------------------------------------------------------------------------

    /** Records as the primary admin, approves its requests as the second admin - see this class's own Javadoc. */
    private UUID recordAndApproveDay(SeedContext ctx, UUID assignmentId, LocalDate date, Instant checkIn, Instant checkOut) {
        AttendanceDetailView view = manualAttendanceService.recordManualAttendance(assignmentId, date, checkIn, checkOut, ctx.superAdminId);
        approvePending(ctx, view);
        return view.row().id();
    }

    private void recordAndApproveUnits(SeedContext ctx, UUID attendanceId, BigDecimal units) {
        approvePending(ctx, manualAttendanceService.recordUnitsCompleted(attendanceId, units, ctx.superAdminId));
    }

    /** Approves, as the second admin, every request still pending on the day (as they stand). */
    private void approvePending(SeedContext ctx, AttendanceDetailView view) {
        for (AttendanceApprovalView approval : view.row().approvals()) {
            if (approval.status() == ApprovalStatus.PENDING) {
                approvalService.approve(approval.id(), ctx.secondAdminId, null, null, null);
            }
        }
    }

    /** Every day from {@code start} to {@code endInclusive} except Sundays (every seeded vacancy's week-off). */
    private static List<LocalDate> workingDays(LocalDate start, LocalDate endInclusive) {
        List<LocalDate> days = new ArrayList<>();
        LocalDate cursor = start;
        while (!cursor.isAfter(endInclusive)) {
            if (cursor.getDayOfWeek() != DayOfWeek.SUNDAY) {
                days.add(cursor);
            }
            cursor = cursor.plusDays(1);
        }
        return days;
    }

    /** The working day just before {@code day} (skips back over a Sunday). */
    private static LocalDate previousWorkday(LocalDate day) {
        return SeedContext.workdayOnOrBefore(day.minusDays(1));
    }

    /** The first working day on or after {@code days} days from today. */
    private static LocalDate workdayAfter(SeedContext ctx, int days) {
        return SeedContext.workdayOnOrAfter(ctx.today.plusDays(days));
    }

    private static Instant atIst(LocalDate date, int hour, int minute) {
        return date.atTime(hour, minute).atZone(IST).toInstant();
    }
}
