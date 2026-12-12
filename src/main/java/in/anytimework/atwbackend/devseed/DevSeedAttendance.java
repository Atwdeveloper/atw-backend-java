package in.anytimework.atwbackend.devseed;

import in.anytimework.atwbackend.attendance.application.AttendanceDetailView;
import in.anytimework.atwbackend.attendance.application.AttendanceService;
import in.anytimework.atwbackend.attendance.application.LeaveApplicationService;
import in.anytimework.atwbackend.attendance.application.ManualAttendanceService;
import in.anytimework.atwbackend.attendance.application.WorkerElBalanceService;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Dev-seed phase 4: backdated attendance history for every assignment, then one
 * {@code closeOutMissedDays()} sweep (derives the deliberate gaps into ABSENT_UNEXCUSED/EXCUSED, which
 * fires the DAY1_NO_SHOW and AUTO_EXIT_ABSENCE edge cases seeded in {@link DevSeedVacancies}), then
 * future-dated leave applications and EL balances.
 *
 * <p><strong>Why a SECOND admin matters here.</strong> {@code ManualAttendanceService.recordOne}/
 * {@code recordUnitsCompleted} immediately self-approve whenever no admin OTHER than the recorder holds
 * the approve permission (by design, not a bug - see that method's own Javadoc). With only one admin in
 * the database, EVERY row created here would instantly show {@code SELF_APPROVED} and the UI's
 * pending-approval worklist could never have anything genuinely pending to demo. Recording as one admin
 * and approving as the other (both super-admins - see {@link SeedContext#secondAdminId}) keeps most rows
 * cleanly {@code APPROVED}, and a deliberate few are left un-approved on purpose instead.</p>
 *
 * <p><strong>Why no OVERTIME credit is seeded anywhere.</strong> {@code Attendance}'s manual-entry
 * constructor never sets {@code overtimeMinutes} at all (confirmed directly in {@code Attendance.java} -
 * only the LIVE check-in/check-out path computes and stores it). Producing a real overtime credit would
 * need an actual face-auth-verified live punch, which needs real image bytes this seeder cannot
 * fabricate - a disclosed, deliberate gap, not an oversight.</p>
 */
@Component
public class DevSeedAttendance {

    private static final Logger log = LoggerFactory.getLogger(DevSeedAttendance.class);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final ManualAttendanceService manualAttendanceService;
    private final AttendanceService attendanceService;
    private final AttendanceRepository attendanceRepository;
    private final LeaveApplicationService leaveApplicationService;
    private final WorkerElBalanceService workerElBalanceService;

    public DevSeedAttendance(ManualAttendanceService manualAttendanceService, AttendanceService attendanceService,
                             AttendanceRepository attendanceRepository, LeaveApplicationService leaveApplicationService,
                             WorkerElBalanceService workerElBalanceService) {
        this.manualAttendanceService = manualAttendanceService;
        this.attendanceService = attendanceService;
        this.attendanceRepository = attendanceRepository;
        this.leaveApplicationService = leaveApplicationService;
        this.workerElBalanceService = workerElBalanceService;
    }

    public void seedMostAttendance(SeedContext ctx) {
        seedSecurityGuardAttendance(ctx);
        seedHousekeepingAttendance(ctx);
        seedMasonAttendance(ctx);
        seedSiteSupervisorAttendance(ctx);
        seedMachineOperatorBOnly(ctx);
        // machine_operator_a (Ajay) is deliberately NOT seeded here - see seedMachineOperatorAFirstDay/
        // seedMachineOperatorARemainder's own Javadoc on why his history must be interleaved with sweeps.
        // warehouse_packer: deliberately zero rows - see DevSeedVacancies for the day-1-no-show story.
        seedLoaderAttendance(ctx);

        seedElBalances(ctx);
        seedLeaveApplications(ctx);
    }

    /**
     * Separated from {@link #seedMostAttendance} so the orchestrator can run it strictly AFTER a payroll
     * sweep has credited {@code loader_a}'s 6 present days while still active - this derives his
     * AUTO_EXIT_ABSENCE ending (and {@code warehouse_packer}'s DAY1_NO_SHOW), and an ended assignment's
     * unswept backlog can never be recovered afterward (see {@code DevDataSeeder}'s class Javadoc).
     */
    public void closeOutMissedDays() {
        int derived = attendanceService.closeOutMissedDays();
        log.info("[dev-seed] closeOutMissedDays derived {} rows (absences, including any auto-exit/day-1-no-show)", derived);
    }

    // --- Security Guard (night shift, 22:00-06:00+1) ------------------------------------------------

    private void seedSecurityGuardAttendance(SeedContext ctx) {
        UUID a = ctx.assignments.get("security_guard_a");
        for (LocalDate date : workingDays(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 10))) {
            recordAndApproveNightShift(ctx, a, date, 22, 3, 6, 2);
        }

        UUID b = ctx.assignments.get("security_guard_b");
        LocalDate strayAbsence = LocalDate.of(2026, 11, 20);
        LocalDate forgottenCheckoutDay = LocalDate.of(2026, 12, 8);
        for (LocalDate date : workingDays(LocalDate.of(2026, 10, 15), LocalDate.of(2026, 12, 10))) {
            if (date.equals(strayAbsence) || date.equals(forgottenCheckoutDay)) {
                continue;
            }
            recordAndApproveNightShift(ctx, b, date, 22, 10, 6, 5);
        }
        // An isolated, non-consecutive unexcused absence - same constructor closeOutMissedDays itself
        // uses for a derived absence (AttendanceServiceTest exercises this exact constructor directly),
        // so this is a faithful, side-effect-free direct write, not a service-layer bypass of real logic.
        attendanceRepository.save(new Attendance(b, strayAbsence, AttendanceStatus.ABSENT_UNEXCUSED));
        // Forgotten-checkout demo, deliberately left un-approved (pending worklist item #1).
        AttendanceDetailView forgotten = manualAttendanceService.recordManualAttendance(
                b, forgottenCheckoutDay, atIst(forgottenCheckoutDay, 22, 10), null, ctx.superAdminId);
        manualAttendanceService.markForgottenCheckout(forgotten.row().id());

        UUID c = ctx.assignments.get("security_guard_c");
        for (LocalDate date : workingDays(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 10))) {
            recordAndApproveNightShift(ctx, c, date, 22, 0, 6, 0);
        }
        // security_guard_d: fresh hire today, deliberately zero attendance rows.
    }

    private void recordAndApproveNightShift(SeedContext ctx, UUID assignmentId, LocalDate date, int checkInHour,
                                             int checkInMinute, int checkOutHour, int checkOutMinute) {
        Instant checkIn = atIst(date, checkInHour, checkInMinute);
        Instant checkOut = atIst(date.plusDays(1), checkOutHour, checkOutMinute);
        recordAndApproveDay(ctx, assignmentId, date, checkIn, checkOut);
    }

    // --- Housekeeping (day shift, 09:00-18:00) -------------------------------------------------------

    private void seedHousekeepingAttendance(SeedContext ctx) {
        UUID a = ctx.assignments.get("housekeeping_a");
        for (LocalDate date : workingDays(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 10))) {
            recordAndApproveDay(ctx, a, date, atIst(date, 9, 3), atIst(date, 18, 5));
        }

        UUID b = ctx.assignments.get("housekeeping_b");
        LocalDate pendingDay = LocalDate.of(2026, 12, 10);
        for (LocalDate date : workingDays(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 9))) {
            recordAndApproveDay(ctx, b, date, atIst(date, 9, 4), atIst(date, 18, 2));
        }
        // Yesterday's entry left genuinely PENDING_APPROVAL (pending worklist item #2 - plain MANUAL_ENTRY).
        manualAttendanceService.recordManualAttendance(b, pendingDay, atIst(pendingDay, 9, 6), atIst(pendingDay, 18, 1), ctx.secondAdminId);
    }

    // --- Mason Labourer (PIECE_RATE, 08:00-17:00) ----------------------------------------------------

    private void seedMasonAttendance(SeedContext ctx) {
        UUID a = ctx.assignments.get("mason_a");
        LocalDate lowEarningDay = LocalDate.of(2026, 11, 5);
        for (LocalDate date : workingDays(LocalDate.of(2026, 10, 15), LocalDate.of(2026, 12, 10))) {
            UUID attendanceId = recordAndApproveDay(ctx, a, date, atIst(date, 8, 5), atIst(date, 17, 5));
            BigDecimal units = date.equals(lowEarningDay) ? new BigDecimal("8") : new BigDecimal("35");
            recordAndApproveUnits(ctx, attendanceId, units);
        }

        UUID b = ctx.assignments.get("mason_b");
        LocalDate pendingUnitsDay = LocalDate.of(2026, 12, 10);
        for (LocalDate date : workingDays(LocalDate.of(2026, 10, 15), LocalDate.of(2026, 12, 9))) {
            UUID attendanceId = recordAndApproveDay(ctx, b, date, atIst(date, 8, 2), atIst(date, 17, 3));
            recordAndApproveUnits(ctx, attendanceId, new BigDecimal("32"));
        }
        // Day-level approved normally, but units left PENDING_APPROVAL (pending worklist item #3 - units track).
        UUID pendingAttendanceId = recordAndApproveDay(ctx, b, pendingUnitsDay, atIst(pendingUnitsDay, 8, 2), atIst(pendingUnitsDay, 17, 3));
        manualAttendanceService.recordUnitsCompleted(pendingAttendanceId, new BigDecimal("30"), ctx.secondAdminId);
    }

    // --- Site Supervisor (SALARY, 09:00-18:00, longest history for month-close) -----------------------

    private void seedSiteSupervisorAttendance(SeedContext ctx) {
        UUID assignmentId = ctx.assignments.get("site_supervisor");
        for (LocalDate date : workingDays(LocalDate.of(2026, 9, 15), LocalDate.of(2026, 12, 10))) {
            recordAndApproveDay(ctx, assignmentId, date, atIst(date, 9, 2), atIst(date, 18, 3));
        }
    }

    // --- Machine Operator (SALARY, unpaid 2-day trial) ------------------------------------------------

    /**
     * Worker B only: exactly ONE day on record, nowhere near the 2-day trial threshold, then removed (see
     * {@code DevSeedVacancies.endMachineOperatorBTrialFail}) - a sweep while still active creates this as
     * a single HELD trial credit, which a direct {@code forfeitHeldCredits} call then resolves (see
     * {@code DevDataSeeder}'s class Javadoc for why {@code runSweep()} itself can never reach it again
     * once the assignment has ended).
     */
    private void seedMachineOperatorBOnly(SeedContext ctx) {
        UUID b = ctx.assignments.get("machine_operator_b");
        LocalDate onlyDay = LocalDate.of(2026, 11, 20);
        recordAndApproveDay(ctx, b, onlyDay, atIst(onlyDay, 9, 0), atIst(onlyDay, 18, 0));
    }

    /**
     * Worker A (Ajay), day one ONLY - deliberately kept to a single PRESENT day so a sweep run against it
     * lands strictly below the 2-day trial threshold and creates a genuine HELD credit (see
     * {@code AttendanceService.isTrialPassed}'s "strictly greater than the threshold" rule: one shift's
     * worth of worked time can never exceed a two-shift threshold). See
     * {@link #seedMachineOperatorARemainder} for the rest of his history, and {@code DevDataSeeder}'s
     * class Javadoc for why the two halves must be seeded on either side of a sweep.
     */
    public void seedMachineOperatorAFirstDay(SeedContext ctx) {
        UUID a = ctx.assignments.get("machine_operator_a");
        LocalDate day1 = LocalDate.of(2026, 11, 16);
        recordAndApproveDay(ctx, a, day1, atIst(day1, 9, 1), atIst(day1, 18, 1));
    }

    /** The rest of Ajay's history, seeded only after a sweep has already captured his day-1 HELD credit. */
    public void seedMachineOperatorARemainder(SeedContext ctx) {
        UUID a = ctx.assignments.get("machine_operator_a");
        for (LocalDate date : workingDays(LocalDate.of(2026, 11, 17), LocalDate.of(2026, 12, 10))) {
            recordAndApproveDay(ctx, a, date, atIst(date, 9, 1), atIst(date, 18, 1));
        }
    }

    // --- Loader (DAILY, 3-consecutive-absence auto-exit vs. a healthy contrast worker) -----------------

    private void seedLoaderAttendance(SeedContext ctx) {
        UUID a = ctx.assignments.get("loader_a");
        for (LocalDate date : workingDays(LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 28))) {
            recordAndApproveDay(ctx, a, date, atIst(date, 8, 4), atIst(date, 17, 4));
        }
        // Deliberately nothing from 2026-11-30 onward - closeOutMissedDays derives 3 consecutive
        // ABSENT_UNEXCUSED days (Nov 30, Dec 1, Dec 2 - none of these are Sundays) and auto-exits on the 3rd.

        UUID b = ctx.assignments.get("loader_b");
        for (LocalDate date : workingDays(LocalDate.of(2026, 11, 23), LocalDate.of(2026, 12, 10))) {
            recordAndApproveDay(ctx, b, date, atIst(date, 8, 1), atIst(date, 17, 2));
        }
    }

    // --- Leave applications (must be strictly future-dated - LeaveApplicationService.apply's own rule) ---

    private void seedLeaveApplications(SeedContext ctx) {
        UUID approved = leaveApplicationService.apply(ctx.assignments.get("security_guard_a"), LocalDate.of(2026, 12, 14)).id();
        leaveApplicationService.decide(approved, true, ctx.secondAdminId);

        UUID approvedWithEl = leaveApplicationService.apply(ctx.assignments.get("site_supervisor"), LocalDate.of(2026, 12, 18)).id();
        leaveApplicationService.decide(approvedWithEl, true, ctx.secondAdminId);

        UUID rejected = leaveApplicationService.apply(ctx.assignments.get("machine_operator_a"), LocalDate.of(2026, 12, 21)).id();
        leaveApplicationService.decide(rejected, false, ctx.secondAdminId);

        // Left PENDING on purpose - a live "awaiting decision" example in the UI.
        leaveApplicationService.apply(ctx.assignments.get("mason_a"), LocalDate.of(2026, 12, 28));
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

    /** Records as the primary admin, approves as the second admin - see this class's own Javadoc. */
    private UUID recordAndApproveDay(SeedContext ctx, UUID assignmentId, LocalDate date, Instant checkIn, Instant checkOut) {
        AttendanceDetailView view = manualAttendanceService.recordManualAttendance(assignmentId, date, checkIn, checkOut, ctx.superAdminId);
        view = manualAttendanceService.approveAttendance(view.row().id(), ctx.secondAdminId, null);
        return view.row().id();
    }

    private void recordAndApproveUnits(SeedContext ctx, UUID attendanceId, BigDecimal units) {
        AttendanceDetailView view = manualAttendanceService.recordUnitsCompleted(attendanceId, units, ctx.superAdminId);
        manualAttendanceService.approveUnits(view.row().id(), ctx.secondAdminId);
    }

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

    private static Instant atIst(LocalDate date, int hour, int minute) {
        return date.atTime(hour, minute).atZone(IST).toInstant();
    }
}
