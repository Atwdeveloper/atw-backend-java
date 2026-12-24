package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollRateNotConfiguredException;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.scheduling.ScheduledJobRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The attendance background jobs (payroll redesign step 1h-4; plan §18 AJ-13, AJ-15, AJ-18, AL-7): what each job
 * does. {@code AttendanceJobTimers} fires them on their schedule, through {@link ScheduledJobRunner} so only one app
 * copy runs each; tests call these methods directly. Neither method has a transaction: each item has its own (a day,
 * a request, an assignment), so one failure never undoes the others' work.
 *
 * <ul>
 *   <li><b>Hourly</b> ({@link #flagClosedCheckOuts}): flags every open day whose check-out has closed as a forgotten
 *       check-out, pre-filled for an approver (AJ-13, AO-Q1), and every open day of an ended assignment (AO-Q3).</li>
 *   <li><b>Nightly</b> ({@link #runNightly}), in this order: the leave applications nobody answered become silently
 *       approved (spec §7.6); on billing day, the attendance requests still pending from earlier months are approved
 *       by the system (AL-7); then the payroll walk ({@link PayrollCreditSweepService#runSweep}): the close-out
 *       (absences, day-1 no-show, auto-exit), Salary week-offs, trial release and forfeit, crediting what the events
 *       left behind, settling. That is everything "retry now" did by hand.</li>
 * </ul>
 *
 * <p>The nightly job never closes a month: the system's release on billing day (AJ-20) is step 1i, and a full close
 * can't be undone.</p>
 */
@Service
public class AttendanceJobs {

    private static final Logger log = LoggerFactory.getLogger(AttendanceJobs.class);

    /** The hourly job's name on {@code scheduled_job}. */
    static final String FORGOTTEN_CHECKOUTS_JOB = "attendance.forgotten-checkouts";

    /** The nightly job's name on {@code scheduled_job}. */
    static final String NIGHTLY_JOB = "attendance.nightly";

    /**
     * The billing-day approvals' own name on {@code scheduled_job}: they run once per month (the period is the month),
     * on the first night on or after billing day. So a missed night is caught up the next night, and a request entered
     * after billing day for an earlier month waits for the next billing day instead of being approved the same night.
     */
    static final String BILLING_DAY_APPROVALS_JOB = "attendance.billing-day-approvals";

    /** How long the billing-day approvals' lease lasts when the copy running them is killed. */
    static final Duration BILLING_DAY_APPROVALS_LEASE = Duration.ofHours(2);

    private final AttendanceRepository attendances;
    private final AttendanceService attendanceService;
    private final LeaveApplicationService leaveService;
    private final AttendanceApprovalService approvalService;
    private final PayrollCreditSweepService sweepService;
    private final PayrollSettingLookup payrollSettingLookup;
    private final ScheduledJobRunner runner;
    private final Clock clock;

    public AttendanceJobs(AttendanceRepository attendances, AttendanceService attendanceService,
                          LeaveApplicationService leaveService, AttendanceApprovalService approvalService,
                          PayrollCreditSweepService sweepService, PayrollSettingLookup payrollSettingLookup,
                          ScheduledJobRunner runner, Clock clock) {
        this.attendances = attendances;
        this.attendanceService = attendanceService;
        this.leaveService = leaveService;
        this.approvalService = approvalService;
        this.sweepService = sweepService;
        this.payrollSettingLookup = payrollSettingLookup;
        this.runner = runner;
        this.clock = clock;
    }

    /**
     * The hourly job: every assignment with an open day ({@link AttendanceRepository#findAssignmentIdsWithOpenDay}) is
     * checked in its own transaction ({@link AttendanceService#flagForgottenCheckouts}): an ended assignment's open
     * days are flagged at once, a running one's once their check-out has closed. One that fails (a missing Payroll
     * Setting, say) is logged and the others go on.
     *
     * @return the summary line saved on the job's row
     */
    public String flagClosedCheckOuts() {
        List<UUID> assignmentIds = attendances.findAssignmentIdsWithOpenDay();
        int flagged = 0;
        int failed = 0;
        for (UUID assignmentId : assignmentIds) {
            try {
                flagged += attendanceService.flagForgottenCheckouts(assignmentId);
            } catch (ApplicationException e) {
                failed++;
                log.warn("Forgotten check-out job could not check assignment {}: {}", assignmentId, e.getMessage());
            } catch (RuntimeException e) {
                failed++;
                log.error("Forgotten check-out job failed for assignment {}", assignmentId, e);
            }
        }
        return "Forgotten check-outs: " + flagged + " day(s) flagged; " + assignmentIds.size()
                + " assignment(s) with an open day checked, " + failed + " failed.";
    }

    /**
     * The nightly job: silent leave approvals for the days that have passed, the billing-day approvals when they are
     * due, then the payroll walk. Each step is safe to repeat, so a run that fails is simply run again by the next
     * timer.
     *
     * @return the summary line saved on the job's row
     */
    public String runNightly() {
        LocalDate today = LocalDate.now(clock);
        int leaves = leaveService.resolveSilentApprovals(today.minusDays(1));
        String billing = billingDayApprovals(today);
        PayrollSweepResult sweep = sweepService.runSweep();
        return "Leave: " + leaves + " silently approved. Billing day: " + billing + " Walk: "
                + sweep.absencesRecorded() + " absence(s) recorded, " + sweep.assignmentsVisited()
                + " assignment(s) visited, " + sweep.creditsCreated() + " credit(s) created, "
                + sweep.assignmentsSettled() + " settled, " + sweep.problemCount() + " with a problem, "
                + sweep.waitingCount() + " waiting.";
    }

    /**
     * On the first night on or after billing day (a Payroll Setting in force today, default the 5th; plan §18 AJ-20),
     * once per month: every request still pending on a day before this month's 1st is approved by the system
     * ({@link AttendanceApprovalService#systemApprovePending}). No Billing day value in force: logged and skipped.
     * When some requests fail, the month isn't marked done: the next night approves the ones still pending (the
     * approved ones no longer are), until none fails.
     */
    String billingDayApprovals(LocalDate today) {
        int billingDay;
        try {
            billingDay = payrollSettingLookup.getNumber(PayrollSettingKey.BILLING_DAY, today).intValue();
        } catch (PayrollRateNotConfiguredException e) {
            log.warn("Billing-day approvals skipped: {}", e.getMessage());
            return "skipped, no Billing day setting in force.";
        }
        if (today.getDayOfMonth() < billingDay) {
            return "not yet (day " + billingDay + ").";
        }
        YearMonth month = YearMonth.from(today);
        LocalDate before = month.atDay(1);
        AtomicReference<AttendanceApprovalService.SystemApprovals> result = new AtomicReference<>();
        ScheduledJobRunner.Outcome outcome = runner.runOnce(BILLING_DAY_APPROVALS_JOB, month.toString(),
                BILLING_DAY_APPROVALS_LEASE, () -> {
                    AttendanceApprovalService.SystemApprovals run = approvalService.systemApprovePending(before);
                    result.set(run);
                    String summary = "Approved " + run.approved() + " of " + run.pending()
                            + " request(s) pending before " + before + "; " + run.skipped() + " skipped, "
                            + run.failed() + " failed.";
                    if (run.failed() > 0) {
                        throw new IllegalStateException(summary + " The month stays open for the next run.");
                    }
                    return summary;
                });
        AttendanceApprovalService.SystemApprovals run = result.get();
        return switch (outcome) {
            case SUCCEEDED -> "approved " + run.approved() + " of " + run.pending() + " request(s) pending before "
                    + before + " (" + run.skipped() + " skipped).";
            case SKIPPED -> "already done for " + month + ".";
            case FAILED -> run == null ? "failed, see the log; retried at the next run."
                    : "approved " + run.approved() + " of " + run.pending() + " request(s) pending before " + before
                    + ", " + run.failed() + " failed, see the log; the rest is retried at the next run.";
        };
    }
}
