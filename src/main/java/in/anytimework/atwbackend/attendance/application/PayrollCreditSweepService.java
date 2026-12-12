package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The attendance-to-payroll-credit SWEEP ORCHESTRATOR - lives HERE, in the attendance module, rather than
 * in {@code payroll.application} where the actual credit computation lives
 * ({@code payroll.application.PayrollCreditService}). This placement is a deliberate, load-bearing
 * architectural decision, not an arbitrary one:
 *
 * <p><strong>Why this class is not in the payroll module.</strong> {@code vacancy.application.VacancyService}
 * and this module's own {@code AttendanceService}/{@code AttendanceSettingService} already depend on the
 * payroll module (for {@code PayrollRateLookupService}/{@code PayComponentLookupService} - admin-configurable
 * rate lookups). If the payroll module's own code depended back on {@code vacancy.application.lookup}/
 * {@code attendance.application.lookup} to resolve "which assignment, what did it earn today", Spring
 * Modulith would detect a forbidden CYCLE both ways - confirmed by actually trying it during this phase's
 * own development and watching {@code ModularityTests} fail with exactly that cycle, not guessed. THIS
 * module, uniquely, already legally depends on BOTH the vacancy module (assignment schedule/pay-structure,
 * via {@link VacancyAssignmentLookupService}) AND the payroll module (via the new, narrow
 * {@link PayrollCreditIngestionService} this phase adds) - so it is the one acyclic place in this codebase
 * that can orchestrate "for every active assignment, feed its settled attendance days to the payroll
 * engine" at all. All of the actual MONEY computation (the Sec 2 split, statutory caps, deduction walls,
 * anomaly detection) still lives entirely in {@code PayrollCreditService} - this class only resolves WHICH
 * day to process and WHAT its raw facts are, then hands both across via a plain {@link
 * PayrollIngestionRequest} (see that record's own Javadoc for why it duplicates rather than reuses {@link
 * VacancyAssignmentSummary}/this module's own {@link Attendance} fields).</p>
 *
 * <p>Walks forward day-by-day from the day after the assignment's latest recorded payroll credit (or its
 * own start date, if none yet) through yesterday (today may still be ongoing) or the vacancy's own end
 * date, whichever is earlier - mirrors {@link AttendanceService#closeOutMissedDays}'s identical resume-
 * from-the-gap walk. A day in {@code assignment.weekOffDays()} with no attendance fact at all is a
 * genuine, expected day off (mirrors {@code AttendanceService#closeOutMissedDaysForAssignment}'s identical
 * week-off skip) - settled, no credit due, the walk advances straight past it without stopping; a fact
 * recorded on a week-off day (the worker actually worked it) falls through to the normal checks below
 * instead, and is classified {@code CreditType.WEEK_OFF_WORK} by {@code PayrollCreditService} itself from
 * the same {@code weekOffDays} field. For every OTHER day, the walk STOPS (never advances past, so the
 * next run retries from the same point) the moment it meets a day with no attendance fact recorded at
 * all, a fact still {@link ApprovalStatus#PENDING_APPROVAL}, or a {@code PRESENT} day whose check-out time
 * is not yet known - all three mean "not final yet". An
 * {@code ABSENT_EXCUSED}/{@code ABSENT_UNEXCUSED} day earns nothing (never calls the payroll engine at
 * all) but IS a settled, terminal fact, so the walk advances past it. {@code ON_LEAVE_PAID} needs no
 * check-out at all (see {@link PayrollIngestionRequest#onLeavePaid}'s own Javadoc).</p>
 *
 * <p>Each assignment is processed in its own {@code REQUIRES_NEW} transaction (mirrors {@code
 * payroll.application.DeductionService.createBulk}'s identical per-item isolation reasoning) so one
 * assignment's failure never rolls back another's already-computed credits - a financial sweep across many
 * independent assignments, partial progress must survive.</p>
 *
 * <p><strong>{@link VacancyType#PIECE_RATE} days</strong> additionally gate on their own units-completed
 * approval (see {@link ApprovalStatus}) before being ingested - a {@code PRESENT} PIECE_RATE day with no
 * approved units figure yet is treated the same as "not final yet" (the walk stops there, retried on the
 * next run), exactly like a still-{@code PENDING_APPROVAL} day-level fact or a missing check-out.</p>
 *
 * <p><strong>Trial hold/release/forfeit</strong> - before anything else, every assignment with a trial
 * configured at all is checked against {@link AttendanceService#isTrialPassed}: if passed, any credit
 * currently {@code HELD} for it is released; if not passed AND the assignment has ended, every held credit
 * is forfeited instead (see {@code payroll.domain.PayrollCreditStatus#HELD}'s own Javadoc for the full
 * state machine). This is evaluated ONCE per {@link #sweepAssignment} call and reused for every day's own
 * {@link PayrollIngestionRequest#trialPassed}, including days about to be ingested in the SAME call - safe,
 * since {@code isTrialPassed} already reflects every attendance fact on file up to today, including the
 * very days this call is about to sweep.</p>
 */
@Service
public class PayrollCreditSweepService {

    private final AttendanceRepository attendances;
    private final AttendanceService attendanceService;
    private final VacancyAssignmentLookupService assignmentLookup;
    private final PayrollCreditIngestionService payrollCreditIngestion;
    private final Clock clock;
    private final TransactionTemplate requiresNewTransaction;

    public PayrollCreditSweepService(AttendanceRepository attendances, AttendanceService attendanceService,
                                     VacancyAssignmentLookupService assignmentLookup,
                                     PayrollCreditIngestionService payrollCreditIngestion, Clock clock,
                                     PlatformTransactionManager transactionManager) {
        this.attendances = attendances;
        this.attendanceService = attendanceService;
        this.assignmentLookup = assignmentLookup;
        this.payrollCreditIngestion = payrollCreditIngestion;
        this.clock = clock;
        this.requiresNewTransaction = new TransactionTemplate(transactionManager);
        this.requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Runs the sweep across every active assignment platform-wide - callable on demand (no
     * {@code @Scheduled} trigger this round, same "a developer/ops decision" precedent as
     * {@link AttendanceService#closeOutMissedDays}). See class Javadoc for the full walk/stop/resume
     * semantics and the per-assignment transaction isolation.
     *
     * @return how many working days were ingested (payroll credits computed for) across every assignment processed
     */
    public int runSweep() {
        int totalProcessed = 0;
        for (UUID vacancyApplicationId : assignmentLookup.findActiveAssignmentIds()) {
            try {
                Integer processed = requiresNewTransaction.execute(status -> sweepAssignment(vacancyApplicationId));
                totalProcessed += processed != null ? processed : 0;
            } catch (ApplicationException e) {
                // The active-id snapshot and this per-id processing are not transactionally consistent with
                // each other (same tolerant-of-a-stale-id/unresolvable-config reasoning as this codebase's
                // other batch loops, e.g. AttendanceService.closeOutMissedDays) - skip and continue.
            }
        }
        return totalProcessed;
    }

    private int sweepAssignment(UUID vacancyApplicationId) {
        VacancyAssignmentSummary assignment = assignmentLookup.get(vacancyApplicationId);

        boolean hasTrialConfigured = assignment.trialPeriodDays() != null || assignment.trialPeriodHours() != null;
        boolean trialPassed = !hasTrialConfigured || attendanceService.isTrialPassed(vacancyApplicationId);
        if (hasTrialConfigured) {
            if (trialPassed) {
                payrollCreditIngestion.releaseHeldCredits(vacancyApplicationId);
            } else if (!assignment.active()) {
                payrollCreditIngestion.forfeitHeldCredits(vacancyApplicationId);
            }
        }

        if (!assignment.active()) {
            return 0;
        }

        LocalDate today = LocalDate.now(clock);
        LocalDate assignmentStartDate = assignment.assignmentStartedAt().atZone(clock.getZone()).toLocalDate();
        LocalDate resumeFrom = payrollCreditIngestion.latestCreditDate(vacancyApplicationId)
                .map(d -> d.plusDays(1)).orElse(assignmentStartDate);
        LocalDate boundary = today.minusDays(1);
        if (assignment.vacancyEndDate() != null && assignment.vacancyEndDate().isBefore(boundary)) {
            boundary = assignment.vacancyEndDate();
        }
        if (resumeFrom.isAfter(boundary)) {
            return 0;
        }

        List<Attendance> facts = attendances.findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(vacancyApplicationId), resumeFrom, boundary);
        Map<LocalDate, Attendance> factsByDate = facts.stream()
                .collect(Collectors.toMap(Attendance::getAttendanceDate, Function.identity()));

        int processed = 0;
        LocalDate cursor = resumeFrom;
        while (!cursor.isAfter(boundary)) {
            Attendance fact = factsByDate.get(cursor);
            if (fact == null && assignment.weekOffDays().contains(cursor.getDayOfWeek())) {
                // A genuine scheduled day off: no attendance row is ever expected here (mirrors
                // AttendanceService#closeOutMissedDaysForAssignment's identical week-off skip) - settled,
                // terminal, no credit due, advance past it. A fact DOES exist here if the worker actually
                // worked their nominal day off - that falls through to the normal checks below, and
                // PayrollCreditService itself classifies it as CreditType.WEEK_OFF_WORK from weekOffDays().
                cursor = cursor.plusDays(1);
                continue;
            }
            if (fact == null || fact.getApprovalStatus() == ApprovalStatus.PENDING_APPROVAL) {
                break; // not recorded yet / not final yet - retry this same day on the next sweep run.
            }
            boolean present = fact.getStatus() == AttendanceStatus.PRESENT;
            boolean onLeavePaid = fact.getStatus() == AttendanceStatus.ON_LEAVE_PAID;
            if (present && fact.getCheckOutAt() == null) {
                break; // shift not yet completed (or a forgotten checkout not yet resolved) - retry later.
            }
            if (present && assignment.vacancyType() == VacancyType.PIECE_RATE
                    && (fact.getUnitsApprovalStatus() == null || fact.getUnitsApprovalStatus() == ApprovalStatus.PENDING_APPROVAL)) {
                break; // units not yet recorded/approved for this day - retry on the next sweep run.
            }
            if (present || onLeavePaid) {
                payrollCreditIngestion.ingestWorkingDay(toRequest(assignment, fact, cursor, onLeavePaid, trialPassed));
                processed++;
            }
            // ABSENT_EXCUSED/ABSENT_UNEXCUSED: never calls the payroll engine, but a settled, terminal fact - advance past it.
            cursor = cursor.plusDays(1);
        }
        return processed;
    }

    private static PayrollIngestionRequest toRequest(VacancyAssignmentSummary assignment, Attendance fact, LocalDate creditDate,
                                                     boolean onLeavePaid, boolean trialPassed) {
        return new PayrollIngestionRequest(
                assignment.vacancyApplicationId(), assignment.workerId(), assignment.companyId(), assignment.designationId(),
                assignment.companyAddressId(), fact.getId(), creditDate, assignment.vacancyType().name(),
                assignment.shiftStartTime(), assignment.shiftEndTime(), assignment.weekOffDays(), assignment.payRate(),
                assignment.bonusPercent(), assignment.elAmount(), assignment.overtimeAllowed(), assignment.overtimeRateMultiplier(),
                assignment.overtimeBase() != null ? assignment.overtimeBase().name() : null,
                assignment.trialPeriodDays(), assignment.trialPeriodHours(), assignment.trialPeriodPaid(), trialPassed,
                assignment.assignmentStartedAt(), onLeavePaid,
                fact.getCheckInAt(), fact.getCheckOutAt(), fact.getOvertimeMinutes(), fact.getUnitsCompleted());
    }
}
