package in.anytimework.atwbackend.attendance.jobs.application;

import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollLateNoticeArrearsService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollMonthNetCheckService.MonthNetRecheck;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollMonthNetCheckService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollRateNotConfiguredException;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSalaryReleaseService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.application.lookup.SalaryReleaseRun;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.scheduling.ScheduledJobRunner.Outcome;
import in.anytimework.atwbackend.shared.scheduling.ScheduledJobRunner;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyExpiryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalService;
import in.anytimework.atwbackend.attendance.application.AttendanceService;
import in.anytimework.atwbackend.attendance.leave.application.LeaveApplicationService;

/**
 * {@link AttendanceJobs} with its collaborators mocked (payroll redesign steps 1h-4, 1i, 2a-2 and 2a-3; plan §18 AJ-13,
 * AJ-15, AJ-20, AL-7, AR-8, AR-9, AS-62, AT-5): the hourly job checks every assignment with an open day and goes on
 * past a failure; the nightly job resolves the leave, then the billing-day approvals when due, then the payroll walk,
 * then the Salary release, then the month-net re-check, and last the late-notice arrears, each step isolated (a step
 * that throws is summarised as failed, the steps after it still run, and the night fails at the end); the billing-day
 * approvals run once per month, from the Billing day setting on, for the requests of the earlier months; the Salary
 * release, month-net and arrears steps' texts say what their runs did.
 */
class AttendanceJobsTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final AttendanceService attendanceService = mock(AttendanceService.class);
    private final LeaveApplicationService leaveService = mock(LeaveApplicationService.class);
    private final AttendanceApprovalService approvalService = mock(AttendanceApprovalService.class);
    private final PayrollCreditSweepService sweepService = mock(PayrollCreditSweepService.class);
    private final PayrollSalaryReleaseService salaryRelease = mock(PayrollSalaryReleaseService.class);
    private final PayrollMonthNetCheckService monthNet = mock(PayrollMonthNetCheckService.class);
    private final PayrollLateNoticeArrearsService lateNoticeArrears = mock(PayrollLateNoticeArrearsService.class);
    private final VacancyExpiryService vacancyExpiry = mock(VacancyExpiryService.class);
    private final PayrollSettingLookup settings = mock(PayrollSettingLookup.class);
    private final ScheduledJobRunner runner = mock(ScheduledJobRunner.class);

    /** The month-net step's text for the re-check every test gets unless it says otherwise. */
    private static final String MONTH_NET = "Month net: 12 worker-month(s) checked, 1 raised, 0 resolved.";

    /**
     * The late-notice arrears step's text (payroll redesign step 2a-3, plan §18 AT-5) for the run every test gets
     * unless it says otherwise: the night's summary ends with it, after the month-net step's.
     */
    private static final String ARREARS = "Arrears: no late notice waiting";

    /** The expiry step's text when it ended one vacancy with two bookings (plan §18 BC-5). */
    private static final String EXPIRE = "Expire: 1 vacancy(ies) expired, 2 booking(s) ended, 0 waiting for the last "
            + "check-out or for payroll.";

    /**
     * The walk, the Salary release, the month-net re-check and the late-notice arrears answer something unless a test
     * says otherwise (a mock's null would fail them).
     */
    @BeforeEach
    void eachStepAnswers() {
        when(sweepService.runSweep()).thenReturn(sweep());
        when(salaryRelease.releaseDue(any())).thenReturn(nothingToReleaseThrough(YearMonth.of(2026, 10)));
        when(monthNet.recheck(any())).thenReturn(new MonthNetRecheck(12, 1, 0));
        when(lateNoticeArrears.runPending()).thenReturn("no late notice waiting");
        when(vacancyExpiry.expireDue()).thenReturn(new VacancyExpiryService.ExpiryRun(1, 2, 0));
    }

    // ========================================================================================================= hourly

    @Test
    void hourly_checksEveryAssignmentWithAnOpenDay_andGoesOnPastOneThatFails() {
        UUID flagsTwo = UUID.randomUUID();
        UUID noSetting = UUID.randomUUID();
        UUID broken = UUID.randomUUID();
        UUID flagsOne = UUID.randomUUID();
        when(attendances.findAssignmentIdsWithOpenDay()).thenReturn(List.of(flagsTwo, noSetting, broken, flagsOne));
        when(attendanceService.flagForgottenCheckouts(flagsTwo)).thenReturn(2);
        when(attendanceService.flagForgottenCheckouts(noSetting))
                .thenThrow(new PayrollRateNotConfiguredException("No forgotten check-out cut-off then."));
        when(attendanceService.flagForgottenCheckouts(broken)).thenThrow(new IllegalStateException("boom"));
        when(attendanceService.flagForgottenCheckouts(flagsOne)).thenReturn(1);

        String summary = jobsAt("2026-12-25T10:05").flagClosedCheckOuts();

        assertThat(summary).isEqualTo(
                "Forgotten check-outs: 3 day(s) flagged; 4 assignment(s) with an open day checked, 2 failed.");
        verify(attendanceService).flagForgottenCheckouts(flagsOne);
    }

    @Test
    void hourly_withNoOpenDay_doesNothing() {
        when(attendances.findAssignmentIdsWithOpenDay()).thenReturn(List.of());

        assertThat(jobsAt("2026-12-25T10:05").flagClosedCheckOuts())
                .isEqualTo("Forgotten check-outs: 0 day(s) flagged; 0 assignment(s) with an open day checked, 0 failed.");
        verifyNoInteractions(attendanceService);
    }

    // ======================================================================================================== nightly

    /**
     * Before billing day: the leave applications dated up to yesterday are resolved, the billing-day approvals don't
     * run, the payroll walk does, then the Salary release, then the month-net re-check of the last two days, then the
     * late-notice arrears; the summary says each, in that order.
     */
    @Test
    void nightly_beforeBillingDay_resolvesTheLeave_walks_andReleases_withoutTheBillingDayApprovals() {
        when(leaveService.resolveSilentApprovals(LocalDate.of(2026, 12, 3))).thenReturn(2);
        billingDayIs(5);

        String summary = jobsAt("2026-12-04T01:00").runNightly();

        assertThat(summary).isEqualTo("Leave: 2 silently approved. Billing day: not yet (day 5). Walk: 3 absence(s) "
                + "recorded, 40 assignment(s) visited, 12 credit(s) created, 1 settled, 0 with a problem, 2 waiting. "
                + EXPIRE + " Salary release: nothing to release (months up to October 2026 are released). " + MONTH_NET
                + " "
                + ARREARS);
        verifyNoInteractions(runner, approvalService);
        InOrder order = inOrder(leaveService, sweepService, vacancyExpiry, salaryRelease, monthNet, lateNoticeArrears);
        order.verify(leaveService).resolveSilentApprovals(LocalDate.of(2026, 12, 3));
        order.verify(sweepService).runSweep();
        order.verify(vacancyExpiry).expireDue();
        order.verify(salaryRelease).releaseDue(LocalDate.of(2026, 12, 4));
        // 01:00 IST on 4 Dec is 19:30 UTC on 3 Dec; two days earlier:
        order.verify(monthNet).recheck(Instant.parse("2026-12-01T19:30:00Z"));
        order.verify(lateNoticeArrears).runPending();
    }

    /**
     * On billing day: the approvals run once for the month (the period), before the walk, for the requests on days
     * before the 1st of this month; the Salary release runs last, after the walk. Their counts are in the summary.
     */
    @Test
    void nightly_onBillingDay_approvesWhatIsPendingFromEarlierMonths_beforeTheWalk_thenReleasesLastMonth() {
        billingDayIs(5);
        runnerRunsTheTask();
        when(approvalService.systemApprovePending(LocalDate.of(2026, 12, 1)))
                .thenReturn(new AttendanceApprovalService.SystemApprovals(5, 4, 1, 0));
        when(salaryRelease.releaseDue(LocalDate.of(2026, 12, 5)))
                .thenReturn(new SalaryReleaseRun(false, YearMonth.of(2026, 11), 3, 42, 0));

        String summary = jobsAt("2026-12-05T01:00").runNightly();

        assertThat(summary).isEqualTo("Leave: 0 silently approved. Billing day: approved 4 of 5 request(s) pending "
                + "before 2026-12-01 (1 skipped). Walk: 3 absence(s) recorded, 40 assignment(s) visited, 12 credit(s) "
                + "created, 1 settled, 0 with a problem, 2 waiting. " + EXPIRE + " Salary release: released 3 "
                + "company-month(s) up to "
                + "November 2026 (42 credit(s)), 0 failed. " + MONTH_NET + " " + ARREARS);
        InOrder order = inOrder(leaveService, runner, approvalService, sweepService, salaryRelease, monthNet,
                lateNoticeArrears);
        order.verify(leaveService).resolveSilentApprovals(LocalDate.of(2026, 12, 4));
        order.verify(runner).runOnce(eq(AttendanceJobs.BILLING_DAY_APPROVALS_JOB), eq("2026-12"),
                eq(AttendanceJobs.BILLING_DAY_APPROVALS_LEASE), any());
        order.verify(approvalService).systemApprovePending(LocalDate.of(2026, 12, 1));
        order.verify(sweepService).runSweep();
        order.verify(salaryRelease).releaseDue(LocalDate.of(2026, 12, 5));
        order.verify(monthNet).recheck(any());
        order.verify(lateNoticeArrears).runPending();
    }

    /** A night after billing day catches the approvals up when they haven't run this month; else they are done. */
    @Test
    void billingDayApprovals_afterBillingDay_runUnlessAlreadyDoneThisMonth() {
        billingDayIs(5);
        when(runner.runOnce(eq(AttendanceJobs.BILLING_DAY_APPROVALS_JOB), eq("2026-12"), any(Duration.class), any()))
                .thenReturn(Outcome.SKIPPED);

        assertThat(jobsAt("2026-12-09T01:00").billingDayApprovals(LocalDate.of(2026, 12, 9)))
                .isEqualTo("already done for 2026-12.");
        verify(approvalService, never()).systemApprovePending(any());
    }

    /**
     * Requests that fail keep the month open (review of step 1h-4): the task throws, so the runner records the run
     * FAILED and doesn't mark the month done, and the next night approves the ones still pending.
     */
    @Test
    void billingDayApprovals_whereSomeRequestsFail_leaveTheMonthOpen_forTheNextNight() {
        billingDayIs(5);
        when(approvalService.systemApprovePending(LocalDate.of(2026, 12, 1)))
                .thenReturn(new AttendanceApprovalService.SystemApprovals(5, 3, 0, 2));
        boolean[] taskThrew = {false};
        when(runner.runOnce(anyString(), anyString(), any(Duration.class), any())).thenAnswer(invocation -> {
            try {
                ((Supplier<?>) invocation.getArgument(3)).get();
            } catch (IllegalStateException e) {
                taskThrew[0] = true;
                assertThat(e).hasMessageContaining("Approved 3 of 5").hasMessageContaining("2 failed");
                return Outcome.FAILED;
            }
            return Outcome.SUCCEEDED;
        });

        assertThat(jobsAt("2026-12-05T01:00").billingDayApprovals(LocalDate.of(2026, 12, 5)))
                .isEqualTo("approved 3 of 5 request(s) pending before 2026-12-01, 2 failed, see the log; the rest is "
                        + "retried at the next run.");
        assertThat(taskThrew[0]).as("the task fails the run, so the month isn't marked done").isTrue();
    }

    @Test
    void billingDayApprovals_thatFail_sayWhenTheyAreRetried() {
        billingDayIs(5);
        when(runner.runOnce(anyString(), anyString(), any(Duration.class), any())).thenReturn(Outcome.FAILED);

        assertThat(jobsAt("2026-12-05T01:00").billingDayApprovals(LocalDate.of(2026, 12, 5)))
                .isEqualTo("failed, see the log; retried at the next run.");
    }

    /** The Billing day value is the one in force that day (a Payroll Setting that can change on a date). */
    @Test
    void billingDayApprovals_readTheBillingDayInForceThatDay() {
        when(settings.getNumber(PayrollSettingKey.BILLING_DAY, LocalDate.of(2027, 1, 3))).thenReturn(new BigDecimal("3"));
        when(runner.runOnce(anyString(), anyString(), any(Duration.class), any())).thenReturn(Outcome.SKIPPED);

        assertThat(jobsAt("2027-01-03T01:00").billingDayApprovals(LocalDate.of(2027, 1, 3)))
                .isEqualTo("already done for 2027-01.");
        verify(runner).runOnce(eq(AttendanceJobs.BILLING_DAY_APPROVALS_JOB), eq("2027-01"), any(Duration.class), any());
    }

    @Test
    void billingDayApprovals_withoutABillingDayValue_areSkipped_andTheNightGoesOn() {
        when(settings.getNumber(eq(PayrollSettingKey.BILLING_DAY), any(LocalDate.class)))
                .thenThrow(new PayrollRateNotConfiguredException("No Billing day then."));
        when(salaryRelease.releaseDue(LocalDate.of(2026, 12, 5))).thenReturn(new SalaryReleaseRun(true, null, 0, 0, 0));

        String summary = jobsAt("2026-12-05T01:00").runNightly();

        assertThat(summary).contains("Billing day: skipped, no Billing day setting in force.")
                .endsWith("Salary release: skipped, no Billing day setting in force. " + MONTH_NET + " " + ARREARS);
        verifyNoInteractions(runner, approvalService);
        verify(sweepService).runSweep();
        verify(salaryRelease).releaseDue(LocalDate.of(2026, 12, 5));
    }

    // ================================================================================================ Salary release

    /** The step's text after its label, for each kind of run (plan §18 AR-8; the job row's summary quotes it). */
    @Test
    void salaryRelease_saysWhatTheRunDid() {
        AttendanceJobs jobs = jobsAt("2026-12-05T01:00");
        LocalDate night = LocalDate.of(2026, 12, 5);
        YearMonth november = YearMonth.of(2026, 11);

        when(salaryRelease.releaseDue(night)).thenReturn(new SalaryReleaseRun(true, null, 0, 0, 0));
        assertThat(jobs.salaryRelease(night)).isEqualTo("skipped, no Billing day setting in force.");

        when(salaryRelease.releaseDue(night)).thenReturn(new SalaryReleaseRun(false, november, 0, 0, 0));
        assertThat(jobs.salaryRelease(night)).isEqualTo("nothing to release (months up to November 2026 are released).");

        when(salaryRelease.releaseDue(night)).thenReturn(new SalaryReleaseRun(false, november, 3, 42, 0));
        assertThat(jobs.salaryRelease(night))
                .isEqualTo("released 3 company-month(s) up to November 2026 (42 credit(s)), 0 failed.");

        when(salaryRelease.releaseDue(night)).thenReturn(new SalaryReleaseRun(false, november, 2, 40, 1));
        assertThat(jobs.salaryRelease(night)).isEqualTo("released 2 company-month(s) up to November 2026 "
                + "(40 credit(s)), 1 failed, see the log; retried at the next run.");

        when(salaryRelease.releaseDue(night)).thenReturn(new SalaryReleaseRun(false, november, 0, 0, 1));
        assertThat(jobs.salaryRelease(night)).isEqualTo("released 0 company-month(s) up to November 2026 "
                + "(0 credit(s)), 1 failed, see the log; retried at the next run.");
    }

    /**
     * A company-month that failed is still due, so the next night releases it: it doesn't fail the night (the 02:00 to
     * 06:00 catch-up runs would otherwise walk every assignment again).
     */
    @Test
    void nightly_aCompanyMonthThatFailedToRelease_doesntFailTheNight() {
        billingDayIs(5);
        runnerRunsTheTask();
        when(approvalService.systemApprovePending(any()))
                .thenReturn(new AttendanceApprovalService.SystemApprovals(0, 0, 0, 0));
        when(salaryRelease.releaseDue(LocalDate.of(2026, 12, 6)))
                .thenReturn(new SalaryReleaseRun(false, YearMonth.of(2026, 11), 2, 40, 1));

        String summary = jobsAt("2026-12-06T01:00").runNightly();

        assertThat(summary).endsWith("Salary release: released 2 company-month(s) up to November 2026 (40 credit(s)), "
                + "1 failed, see the log; retried at the next run. " + MONTH_NET + " " + ARREARS);
    }

    // ===================================================================================================== month net

    /**
     * The month-net step (payroll redesign step 2a-2, plan §18 AS-62) re-checks the worker-months credited in the last
     * two days before now (and payroll adds every open anomaly), and its text says what the re-check did.
     */
    @Test
    void monthNet_rechecksTheLastTwoDays_andSaysWhatItDid() {
        AttendanceJobs jobs = jobsAt("2026-12-25T01:00");
        Instant now = Instant.parse("2026-12-24T19:30:00Z");
        when(monthNet.recheck(Instant.parse("2026-12-22T19:30:00Z"))).thenReturn(new MonthNetRecheck(40, 2, 3));

        assertThat(jobs.monthNet(now)).isEqualTo("40 worker-month(s) checked, 2 raised, 3 resolved.");
        verify(monthNet).recheck(now.minus(AttendanceJobs.MONTH_NET_LOOKBACK));
    }

    /**
     * A month-net re-check that throws is isolated like every step: the steps before it ran and kept their text, the
     * late-notice arrears after it still run, and the night fails at the end with its exception attached, so the next
     * timer runs the night again.
     */
    @Test
    void nightly_aMonthNetRecheckThatThrows_failsTheNightAfterTheOtherSteps() {
        billingDayIs(5);
        IllegalStateException monthNetFailure = new IllegalStateException("anomaly query timed out");
        when(monthNet.recheck(any())).thenThrow(monthNetFailure);

        assertThatThrownBy(() -> jobsAt("2026-12-04T01:00").runNightly())
                .isInstanceOfSatisfying(IllegalStateException.class, night -> {
                    assertThat(night.getMessage()).contains("Walk: 3 absence(s)")
                            .contains("Salary release: nothing to release")
                            .endsWith("Month net: failed (anomaly query timed out) " + ARREARS);
                    assertThat(night.getSuppressed()).containsExactly(monthNetFailure);
                });
        verify(sweepService).runSweep();
        verify(salaryRelease).releaseDue(LocalDate.of(2026, 12, 4));
        verify(lateNoticeArrears).runPending();
    }

    // ===================================================================================================== arrears

    /**
     * The late-notice arrears (payroll redesign step 2a-3, plan §18 AT-5) are the night's last step, after the
     * month-net re-check, so a long arrears run never delays the Salary release; the summary ends with the step's own
     * text.
     */
    @Test
    void nightly_runsTheLateNoticeArrearsLast_andEndsTheSummaryWithTheirText() {
        billingDayIs(5);
        when(lateNoticeArrears.runPending())
                .thenReturn("2 notice(s): 12 day(s) posted, 1 line(s) not automatic, 0 failed");

        String summary = jobsAt("2026-12-04T01:00").runNightly();

        assertThat(summary).endsWith(MONTH_NET + " Arrears: 2 notice(s): 12 day(s) posted, 1 line(s) not automatic, "
                + "0 failed");
        InOrder order = inOrder(sweepService, salaryRelease, monthNet, lateNoticeArrears);
        order.verify(sweepService).runSweep();
        order.verify(salaryRelease).releaseDue(LocalDate.of(2026, 12, 4));
        order.verify(monthNet).recheck(any());
        order.verify(lateNoticeArrears).runPending();
    }

    /**
     * An arrears step that throws (the statutory versions can't be read, say) is isolated like every step: every other
     * step ran and kept its text, and the night fails at the end with the step's exception attached, so the next timer
     * runs the night again (every notice still pending gets its pass then).
     */
    @Test
    void nightly_anArrearsStepThatThrows_failsTheNightAfterEveryOtherStepRan() {
        billingDayIs(5);
        IllegalStateException arrearsFailure = new IllegalStateException("statutory versions unreadable");
        when(lateNoticeArrears.runPending()).thenThrow(arrearsFailure);

        assertThatThrownBy(() -> jobsAt("2026-12-04T01:00").runNightly())
                .isInstanceOfSatisfying(IllegalStateException.class, night -> {
                    assertThat(night.getMessage())
                            .startsWith("Leave: 0 silently approved. Billing day: not yet (day 5).")
                            .contains("Salary release: nothing to release")
                            .endsWith(MONTH_NET + " Arrears: failed (statutory versions unreadable)");
                    assertThat(night.getSuppressed()).containsExactly(arrearsFailure);
                });
        verify(sweepService).runSweep();
        verify(salaryRelease).releaseDue(LocalDate.of(2026, 12, 4));
        verify(monthNet).recheck(any());
    }

    // ============================================================================================== step isolation

    /**
     * A walk that throws doesn't stop the Salary release (plan §18 AR-9): the walk is summarised as failed with its
     * message, the release still runs, and the night then fails with the summary as its message and the walk's
     * exception attached, so the runner saves the run as FAILED and the next timer runs the night again.
     */
    @Test
    void nightly_aWalkThatThrows_doesntStopTheSalaryRelease_andTheNightFailsAtTheEnd() {
        billingDayIs(5);
        IllegalStateException walkFailure = new IllegalStateException("database down");
        when(sweepService.runSweep()).thenThrow(walkFailure);
        when(salaryRelease.releaseDue(LocalDate.of(2026, 12, 4)))
                .thenReturn(new SalaryReleaseRun(false, YearMonth.of(2026, 10), 1, 7, 0));

        assertThatThrownBy(() -> jobsAt("2026-12-04T01:00").runNightly())
                .isInstanceOfSatisfying(IllegalStateException.class, night -> {
                    assertThat(night).isNotSameAs(walkFailure);
                    assertThat(night.getMessage()).isEqualTo("Leave: 0 silently approved. Billing day: not yet (day 5). "
                            + "Walk: failed (database down) " + EXPIRE + " Salary release: released 1 "
                            + "company-month(s) up to "
                            + "October 2026 (7 credit(s)), 0 failed. " + MONTH_NET + " " + ARREARS);
                    assertThat(night.getSuppressed()).containsExactly(walkFailure);
                });
        verify(salaryRelease).releaseDue(LocalDate.of(2026, 12, 4));
    }

    /** A billing-day step that throws unexpectedly is isolated the same way: the walk and the release still run. */
    @Test
    void nightly_anUnexpectedBillingDayError_isIsolated_theWalkAndTheReleaseStillRun_andTheNightFails() {
        BusinessRuleException billingFailure = new BusinessRuleException("Something else.");
        when(settings.getNumber(eq(PayrollSettingKey.BILLING_DAY), any(LocalDate.class))).thenThrow(billingFailure);

        assertThatThrownBy(() -> jobsAt("2026-12-05T01:00").runNightly())
                .isInstanceOfSatisfying(IllegalStateException.class, night -> {
                    assertThat(night.getMessage()).contains("Billing day: failed (Something else.) Walk: 3 absence(s)")
                            .contains("Salary release: nothing to release");
                    assertThat(night.getSuppressed()).containsExactly(billingFailure);
                });
        verify(sweepService).runSweep();
        verify(salaryRelease).releaseDue(LocalDate.of(2026, 12, 5));
    }

    /** Each step that throws is attached, in step order; a message-less exception is named by its type. */
    @Test
    void nightly_severalStepsThatThrow_areEachSummarised_andAllAttached() {
        billingDayIs(5);
        IllegalStateException leaveFailure = new IllegalStateException();
        IllegalStateException releaseFailure = new IllegalStateException("release query timed out");
        when(leaveService.resolveSilentApprovals(any())).thenThrow(leaveFailure);
        when(salaryRelease.releaseDue(any())).thenThrow(releaseFailure);

        assertThatThrownBy(() -> jobsAt("2026-12-04T01:00").runNightly())
                .isInstanceOfSatisfying(IllegalStateException.class, night -> {
                    assertThat(night.getMessage()).startsWith("Leave: failed (IllegalStateException) Billing day: "
                                    + "not yet (day 5). Walk: 3 absence(s)")
                            .endsWith("Salary release: failed (release query timed out) " + MONTH_NET + " " + ARREARS);
                    assertThat(night.getSuppressed()).containsExactly(leaveFailure, releaseFailure);
                });
        verify(sweepService).runSweep();
    }

    /** An expiry that fails doesn't stop the later steps, and fails the night at the end (plan §18 BC-5). */
    @Test
    void nightly_anExpiryThatThrows_stillRunsTheSalaryRelease_andFailsTheNightAtTheEnd() {
        // Plan §18 BC-5: a vacancy that couldn't be expired is tried again by the next run; the night goes on.
        billingDayIs(5);
        IllegalStateException expiryFailure = new IllegalStateException("1 vacancy(ies) could not be expired");
        when(vacancyExpiry.expireDue()).thenThrow(expiryFailure);

        assertThatThrownBy(() -> jobsAt("2026-12-04T01:00").runNightly())
                .isInstanceOfSatisfying(IllegalStateException.class, night -> {
                    assertThat(night.getMessage()).contains("Expire: failed (1 vacancy(ies) could not be expired) "
                            + "Salary release: nothing to release");
                    assertThat(night.getSuppressed()).containsExactly(expiryFailure);
                });
        verify(salaryRelease).releaseDue(LocalDate.of(2026, 12, 4));
        verify(lateNoticeArrears).runPending();
    }

    /**
     * Even when all seven steps fail with a very long message, the night's summary stays within the job row's 2,000
     * characters (with the runner's {@code IllegalStateException: } prefix too): each step's message is cut at
     * {@value AttendanceJobs#MAX_FAILURE_MESSAGE} characters, ending in an ellipsis.
     */
    @Test
    void nightly_everyStepFailingWithAHugeMessage_keepsTheSummaryWithinTheJobRowsLimit() {
        String huge = "x".repeat(5000);
        when(leaveService.resolveSilentApprovals(any())).thenThrow(new IllegalStateException(huge));
        when(settings.getNumber(eq(PayrollSettingKey.BILLING_DAY), any(LocalDate.class)))
                .thenThrow(new IllegalStateException(huge));
        when(sweepService.runSweep()).thenThrow(new IllegalStateException(huge));
        when(salaryRelease.releaseDue(any())).thenThrow(new IllegalStateException(huge));
        when(monthNet.recheck(any())).thenThrow(new IllegalStateException(huge));
        when(lateNoticeArrears.runPending()).thenThrow(new IllegalStateException(huge));
        when(vacancyExpiry.expireDue()).thenThrow(new IllegalStateException(huge));

        assertThatThrownBy(() -> jobsAt("2026-12-05T01:00").runNightly())
                .isInstanceOfSatisfying(IllegalStateException.class, night -> {
                    String saved = "IllegalStateException: " + night.getMessage();
                    assertThat(saved.length()).isLessThanOrEqualTo(2000);
                    String cut = "x".repeat(AttendanceJobs.MAX_FAILURE_MESSAGE - 1) + "…";
                    assertThat(night.getMessage()).isEqualTo("Leave: failed (" + cut + ") Billing day: failed (" + cut
                            + ") Walk: failed (" + cut + ") Expire: failed (" + cut + ") Salary release: failed (" + cut
                            + ") Month net: failed (" + cut + ") Arrears: failed (" + cut + ")");
                    assertThat(night.getSuppressed()).hasSize(7);
                });
    }

    // ======================================================================================================= helpers

    /** The jobs at {@code time} IST. */
    private AttendanceJobs jobsAt(String time) {
        Clock clock = Clock.fixed(LocalDateTime.parse(time).atZone(IST).toInstant(), IST);
        return new AttendanceJobs(attendances, attendanceService, leaveService, approvalService, sweepService,
                salaryRelease, monthNet, lateNoticeArrears, vacancyExpiry, settings, runner, clock);
    }

    private void billingDayIs(int day) {
        when(settings.getNumber(eq(PayrollSettingKey.BILLING_DAY), any(LocalDate.class)))
                .thenReturn(BigDecimal.valueOf(day));
    }

    /** The runner runs the task, as the first copy to claim the job would. */
    @SuppressWarnings("unchecked")
    private void runnerRunsTheTask() {
        when(runner.runOnce(anyString(), anyString(), any(Duration.class), any())).thenAnswer(invocation -> {
            ((Supplier<String>) invocation.getArgument(3)).get();
            return Outcome.SUCCEEDED;
        });
    }

    private static PayrollSweepResult sweep() {
        return new PayrollSweepResult(3, 40, 90, 12, 1, 0, List.of(), 2, List.of());
    }

    /** A release run that found every month up to {@code releasedThrough} released already. */
    private static SalaryReleaseRun nothingToReleaseThrough(YearMonth releasedThrough) {
        return new SalaryReleaseRun(false, releasedThrough, 0, 0, 0);
    }
}
