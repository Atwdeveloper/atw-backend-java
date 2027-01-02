package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The trial clock (plan §18 AL-8): whether an assignment's trial is passed, by cumulative paid worked time. Split out
 * of {@link AttendanceService} as a pure move (plan {@code docs/payroll-redesign-plan.md} §18 BC-10): the service
 * builds one in its constructor, and {@link AttendanceService#isTrialPassed} delegates here and keeps the transaction
 * (one {@code REPEATABLE_READ} snapshot of the days and their decisions).
 *
 * <p>Not a bean. A day's minutes inside its shift ({@link AttendanceService#minutesInShift}) are read from the raw
 * service instance that built it, never through the Spring proxy, so they stay a plain call.</p>
 */
final class TrialCheck {

    /** How many present days the trial clock reads at a time; it stops at the page where the trial is passed. */
    private static final int TRIAL_CLOCK_PAGE_SIZE = 31;

    private final AttendanceService attendanceService;
    private final VacancyAssignmentLookupService scheduleLookup;
    private final AttendanceRepository attendances;
    private final AttendanceApprovals approvals;

    TrialCheck(AttendanceService attendanceService, VacancyAssignmentLookupService scheduleLookup,
               AttendanceRepository attendances, AttendanceApprovals approvals) {
        this.attendanceService = attendanceService;
        this.scheduleLookup = scheduleLookup;
        this.attendances = attendances;
        this.approvals = approvals;
    }

    /**
     * Trial-period pass/fail, determined purely by cumulative PAID WORKED TIME (never wall-clock
     * calendar time) - see this method's own threshold derivation in {@link #trialThresholdMinutes}.
     * {@code true} when no trial is configured at all (trivially satisfied - there is nothing to pass).
     *
     * <p>Plan §18 AL-8 (fixes a 22 Dec bug): each final day ({@link AttendanceService#isFinalWorkedDay}) counts its
     * share of the shift's paid minutes (the paid minutes × the minutes present inside the shift ÷ the shift's
     * minutes: time before the shift, after it and an unpaid lunch never count), the same measure payroll pays by and
     * the publish fit check uses. A day still waiting for a decision about the day itself counts nothing yet; overtime
     * never counts (and a pending overtime or week-off decision doesn't hold the day back). Each paid-leave day counts
     * one shift's paid minutes. Both sides are compared multiplied by the shift's minutes, in whole numbers, so a part
     * day's share is never rounded and an exact tie is never pushed over the line. The present days are read in date
     * order, a page at a time with each page's decisions in one more query, and the reading stops as soon as the trial
     * is passed.</p>
     * A query, not an action: this never pays anyone or mutates anything (the actual financial
     * consequence is explicitly a later payroll phase's job) - callers re-evaluate it whenever they need
     * the current answer (e.g. at the same point the 3-consecutive-absence auto-exit fires, per the
     * governing spec's "trial outcome is only ever finally settled at that point" rule - this method
     * itself does not special-case that moment, it simply always reports the true current state).
     */
    boolean isTrialPassed(UUID vacancyApplicationId) {
        VacancyAssignmentSummary assignment = scheduleLookup.get(vacancyApplicationId);
        PayrollIngestionRequest.Shift shift = AttendanceService.shiftOf(assignment);
        Long thresholdMinutes = trialThresholdMinutes(assignment, shift);
        if (thresholdMinutes == null) {
            return true;
        }
        boolean pieceRate = assignment.vacancyType() == VacancyType.PIECE_RATE;
        long span = shift.spanMinutes();
        long paidMinutes = shift.paidMinutes();
        // Everything below is in paid minutes × span (whole numbers): a day present m minutes inside the shift counts
        // paidMinutes × m ÷ span paid minutes, so × span it is paidMinutes × m, exact.
        long target = Math.multiplyExact(thresholdMinutes, span);
        long onLeavePaidDays = attendances.countByVacancyApplicationIdAndStatus(vacancyApplicationId,
                AttendanceStatus.ON_LEAVE_PAID);
        long counted = Math.multiplyExact(onLeavePaidDays, paidMinutes * span);
        // Strictly GREATER than the threshold, not >= - the governing spec's own worked example is explicit:
        // for a 4-hour trial, 4h00m of worked time is "not yet passed", only 4h01m (and beyond) "is passed".
        if (counted > target) {
            return true;
        }
        for (int page = 0; ; page++) {
            List<Attendance> rows = attendances.findByVacancyApplicationIdAndStatusOrderByAttendanceDateAsc(
                    vacancyApplicationId, AttendanceStatus.PRESENT, PageRequest.of(page, TRIAL_CLOCK_PAGE_SIZE));
            Map<UUID, List<AttendanceApproval>> decisions = approvals.currentByDay(
                    rows.stream().map(Attendance::getId).toList());
            for (Attendance row : rows) {
                if (AttendanceService.isFinalWorkedDay(row, decisions.getOrDefault(row.getId(), List.of()),
                        pieceRate)) {
                    counted += paidMinutes * Math.min(attendanceService.minutesInShift(assignment, row), span);
                    if (counted > target) {
                        return true;
                    }
                }
            }
            if (rows.size() < TRIAL_CLOCK_PAGE_SIZE) {
                return false;
            }
        }
    }

    /**
     * The trial's length in paid minutes (plan §18 AL-8, the measure the publish fit check uses). {@code SALARY}
     * vacancies express their trial in DAYS - that many of the shift's paid minutes (start to end less an unpaid lunch,
     * AJ-7), the reading that keeps "elapsed WORKED time, not calendar time" self-consistent across both variants.
     * Every other type expresses its trial directly in HOURS. {@code null} when this vacancy has no trial configured at
     * all for its own type.
     */
    private static Long trialThresholdMinutes(VacancyAssignmentSummary assignment,
                                              PayrollIngestionRequest.Shift shift) {
        if (assignment.vacancyType() == VacancyType.SALARY) {
            if (assignment.trialPeriodDays() == null) {
                return null;
            }
            return assignment.trialPeriodDays() * shift.paidMinutes();
        }
        if (assignment.trialPeriodHours() == null) {
            return null;
        }
        return assignment.trialPeriodHours() * 60L;
    }
}
