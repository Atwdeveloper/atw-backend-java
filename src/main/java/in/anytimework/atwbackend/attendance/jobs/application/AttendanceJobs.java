package in.anytimework.atwbackend.attendance.jobs.application;

import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollLateNoticeArrearsService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollMonthNetCheckService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollMonthNetCheckService.MonthNetRecheck;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollRateNotConfiguredException;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSalaryReleaseService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.application.lookup.SalaryReleaseRun;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.scheduling.ScheduledJobRunner;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyExpiryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalService;
import in.anytimework.atwbackend.attendance.application.AttendanceService;
import in.anytimework.atwbackend.attendance.leave.application.LeaveApplicationService;

/**
 * The attendance background jobs (payroll redesign steps 1h-4 and 2a-3; plan §18 AJ-13, AJ-15, AJ-18, AL-7, AT-5):
 * what each job does. {@code AttendanceJobTimers} fires them on their schedule, through {@link ScheduledJobRunner} so
 * only one app copy runs each; tests call these methods directly. Neither method has a transaction: each item has its
 * own (a day, a request, an assignment), so one failure never undoes the others' work.
 *
 * <ul>
 *   <li><b>Hourly</b> ({@link #flagClosedCheckOuts}): flags every open day whose check-out has closed as a forgotten
 *       check-out, pre-filled for an approver (AJ-13, AO-Q1), and every open day of an ended assignment (AO-Q3).</li>
 *   <li><b>Nightly</b> ({@link #runNightly}), in this order: the leave applications nobody answered become silently
 *       approved (spec §7.6); on billing day, the attendance requests still pending from earlier months are approved
 *       by the system (AL-7); then the payroll walk ({@link PayrollCreditSweepService#runSweep}): the close-out
 *       (absences, day-1 no-show, auto-exit), Salary week-offs, trial release and forfeit, the release of a departed
 *       Salary worker's pay, crediting what the events left behind, settling. That is everything "retry now" did by
 *       hand. Then the expiry (2 Jan 2027 hardening, plan §18 BC-5; {@link VacancyExpiryService#expireDue}): every
 *       vacancy past its end date whose last check-out has closed, and whose bookings the walk just settled, becomes
 *       EXPIRED and its bookings end (a cancelled
 *       one's bookings end once its kept day is over). Then the Salary release (payroll redesign step 1i, plan §18 AJ-20, AR-8;
 *       {@link PayrollSalaryReleaseService#releaseDue}): from billing day on, last month is released for every
 *       company whose month nobody has released yet, and any older month still holding Pending pay too. Then the
 *       month-net re-check (payroll redesign step 2a-2, plan §18 AS-62; {@link PayrollMonthNetCheckService#recheck}):
 *       every open MONTH_NET_NEGATIVE anomaly and every worker-month credited or changed in the last two days is
 *       checked again,
 *       so an anomaly two postings at the same moment left out of date is raised or resolved. Last, the late-notice
 *       arrears (payroll redesign step 2a-3, plan §18 AT-5; {@link PayrollLateNoticeArrearsService#runPending}):
 *       every late government notice payroll hasn't finished with gets a pass, so the arrears of a notice saved before
 *       2a-3, or of a day that failed, are posted; last, so a long arrears run never delays the Salary release.</li>
 * </ul>
 *
 * <p>The nightly job never fully closes a month: a full close can't be undone, so it stays an admin action. It
 * releases last month on billing day when nobody did (plan §18 AR-8).</p>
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

    /**
     * The longest step failure message kept in the night's summary; the log has all of it. With seven steps all
     * failing, the summary stays under the job row's 2,000 characters.
     */
    static final int MAX_FAILURE_MESSAGE = 250;

    /** A month as the summaries name it, for example {@code November 2026}. */
    private static final DateTimeFormatter MONTH_NAME = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);

    /**
     * How far back the month-net re-check looks for credited worker-months (plan §18 AS-62: "every worker-month that got
     * a credit in the last two days"): two nights, so one missed night is still covered.
     */
    static final Duration MONTH_NET_LOOKBACK = Duration.ofDays(2);

    private final AttendanceRepository attendances;
    private final AttendanceService attendanceService;
    private final LeaveApplicationService leaveService;
    private final AttendanceApprovalService approvalService;
    private final PayrollCreditSweepService sweepService;
    private final PayrollSalaryReleaseService salaryReleaseService;
    private final PayrollMonthNetCheckService monthNetCheckService;
    private final PayrollLateNoticeArrearsService lateNoticeArrears;
    private final VacancyExpiryService vacancyExpiry;
    private final PayrollSettingLookup payrollSettingLookup;
    private final ScheduledJobRunner runner;
    private final Clock clock;

    public AttendanceJobs(AttendanceRepository attendances, AttendanceService attendanceService,
                          LeaveApplicationService leaveService, AttendanceApprovalService approvalService,
                          PayrollCreditSweepService sweepService, PayrollSalaryReleaseService salaryReleaseService,
                          PayrollMonthNetCheckService monthNetCheckService,
                          PayrollLateNoticeArrearsService lateNoticeArrears, VacancyExpiryService vacancyExpiry,
                          PayrollSettingLookup payrollSettingLookup, ScheduledJobRunner runner, Clock clock) {
        this.attendances = attendances;
        this.attendanceService = attendanceService;
        this.leaveService = leaveService;
        this.approvalService = approvalService;
        this.sweepService = sweepService;
        this.salaryReleaseService = salaryReleaseService;
        this.monthNetCheckService = monthNetCheckService;
        this.lateNoticeArrears = lateNoticeArrears;
        this.vacancyExpiry = vacancyExpiry;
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
     * The nightly job, six steps in this order: silent leave approvals for the days that have passed, the billing-day
     * approvals when they are due, the payroll walk, the Salary release, the month-net re-check, and the late-notice
     * arrears (see the class Javadoc). It never fully closes a month; it releases last month on billing day when nobody
     * did (plan §18 AR-8).
     *
     * <p>The steps are isolated (plan §18 AR-9): a step that throws is logged at ERROR and shown in the summary as
     * {@code <step>: failed (<message>)}, and the steps after it still run, so a broken walk never stops the Salary
     * release. When any step threw, the night throws at the end (an {@link IllegalStateException} carrying the summary,
     * with each step's exception attached as suppressed): the runner saves the run as FAILED and the next timer runs
     * the whole night again. Every step is safe to repeat.</p>
     *
     * @return the summary line saved on the job's row, for example
     *         {@code Leave: 2 silently approved. Billing day: not yet (day 5). Walk: ... Expire: ... Salary release: ...
     *         Month net: ... Arrears: no late notice waiting}
     * @throws IllegalStateException when a step failed; the other steps have run
     */
    public String runNightly() {
        LocalDate today = LocalDate.now(clock);
        List<RuntimeException> failures = new ArrayList<>();
        String leave = runStep("Leave", failures,
                () -> leaveService.resolveSilentApprovals(today.minusDays(1)) + " silently approved.");
        String billing = runStep("Billing day", failures, () -> billingDayApprovals(today));
        String walk = runStep("Walk", failures, () -> walkSummary(sweepService.runSweep()));
        // Right after the walk (plan §18 BC-5): the walk has closed out and settled the last days as running bookings.
        String expire = runStep("Expire", failures, () -> expirySummary(vacancyExpiry.expireDue()));
        String release = runStep("Salary release", failures, () -> salaryRelease(today));
        String monthNet = runStep("Month net", failures, () -> monthNet(clock.instant()));
        // Last (plan §18 AT-5): a long arrears run never delays the Salary release.
        String arrears = runStep("Arrears", failures, lateNoticeArrears::runPending);
        String summary = leave + " " + billing + " " + walk + " " + expire + " " + release + " " + monthNet + " "
                + arrears;
        if (!failures.isEmpty()) {
            IllegalStateException failure = new IllegalStateException(summary);
            failures.forEach(failure::addSuppressed);
            throw failure;
        }
        return summary;
    }

    /**
     * Runs one step of the night: {@code "<name>: <its text>"}, or, when it throws, {@code "<name>: failed (<message>)"}
     * with the exception logged at ERROR and added to {@code failures}. The message is cut at
     * {@value #MAX_FAILURE_MESSAGE} characters, so the night's summary stays within the job row's
     * {@code last_summary} and {@code last_error} (2,000 characters) even when every step fails.
     */
    private static String runStep(String name, List<RuntimeException> failures, Supplier<String> step) {
        try {
            return name + ": " + step.get();
        } catch (RuntimeException e) {
            log.error("Nightly step {} failed; the other steps still run", name, e);
            failures.add(e);
            return name + ": failed (" + failureMessage(e) + ")";
        }
    }

    private static String failureMessage(RuntimeException e) {
        String message = e.getMessage();
        String text = message == null || message.isBlank() ? e.getClass().getSimpleName() : message.strip();
        return text.length() <= MAX_FAILURE_MESSAGE ? text : text.substring(0, MAX_FAILURE_MESSAGE - 1) + "…";
    }

    private static String expirySummary(VacancyExpiryService.ExpiryRun run) {
        return run.expired() + " vacancy(ies) expired, " + run.bookingsEnded() + " booking(s) ended, " + run.waiting()
                + " waiting for the last check-out or for payroll.";
    }

    private static String walkSummary(PayrollSweepResult sweep) {
        return sweep.absencesRecorded() + " absence(s) recorded, " + sweep.assignmentsVisited()
                + " assignment(s) visited, " + sweep.creditsCreated() + " credit(s) created, "
                + sweep.assignmentsSettled() + " settled, " + sweep.problemCount() + " with a problem, "
                + sweep.waitingCount() + " waiting.";
    }

    /**
     * The Salary release step (payroll redesign step 1i, plan §18 AJ-20, AR-8): every company-month that is due on
     * {@code today} is released by the System ({@link PayrollSalaryReleaseService#releaseDue}), each in its own
     * transaction. The step's text, after its {@code "Salary release: "} label: {@code skipped, no Billing day setting
     * in force.}, {@code nothing to release (months up to November 2026 are released).}, or
     * {@code released 3 company-month(s) up to November 2026 (42 credit(s)), 0 failed.} - ending
     * {@code 1 failed, see the log; retried at the next run.} when a company-month failed. A failed company-month
     * doesn't fail the night: it is still due, so the next night releases it. The step has no job row of its own; it
     * works out what is due from the data every night.
     */
    String salaryRelease(LocalDate today) {
        SalaryReleaseRun run = salaryReleaseService.releaseDue(today);
        if (run.skipped()) {
            return "skipped, no Billing day setting in force.";
        }
        String through = run.releasedThrough().format(MONTH_NAME);
        if (run.monthsReleased() == 0 && run.failed() == 0) {
            return "nothing to release (months up to " + through + " are released).";
        }
        String released = "released " + run.monthsReleased() + " company-month(s) up to " + through + " ("
                + run.creditsReleased() + " credit(s)), " + run.failed() + " failed";
        return run.failed() > 0 ? released + ", see the log; retried at the next run." : released + ".";
    }

    /**
     * The month-net re-check step (payroll redesign step 2a-2, plan §18 AS-62): every open MONTH_NET_NEGATIVE anomaly,
     * and every worker-month with a credit created or changed (a trial's release) in the last
     * {@link #MONTH_NET_LOOKBACK} before {@code now}, is checked
     * again in payroll's own transaction ({@link PayrollMonthNetCheckService#recheck}). Each posting already checks the
     * months it changed; this puts right what two postings at the same moment left out of date. The step's text, after
     * its {@code "Month net: "} label: {@code 12 worker-month(s) checked, 1 raised, 0 resolved.}
     */
    String monthNet(Instant now) {
        MonthNetRecheck run = monthNetCheckService.recheck(now.minus(MONTH_NET_LOOKBACK));
        log.info("Month-net re-check: {} worker-month(s) checked, {} raised, {} resolved", run.checked(), run.raised(),
                run.resolved());
        return run.checked() + " worker-month(s) checked, " + run.raised() + " raised, " + run.resolved()
                + " resolved.";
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
