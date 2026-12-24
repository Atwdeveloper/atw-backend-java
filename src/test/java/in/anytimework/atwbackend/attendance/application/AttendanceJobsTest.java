package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollRateNotConfiguredException;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.scheduling.ScheduledJobRunner;
import in.anytimework.atwbackend.shared.scheduling.ScheduledJobRunner.Outcome;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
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

/**
 * {@link AttendanceJobs} with its collaborators mocked (payroll redesign step 1h-4; plan §18 AJ-13, AJ-15, AL-7): the
 * hourly job checks every assignment with an open day and goes on past a failure; the nightly job resolves the leave,
 * then the billing-day approvals when due, then the payroll walk; the billing-day approvals run once per month, from
 * the Billing day setting on, for the requests of the earlier months.
 */
class AttendanceJobsTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final AttendanceService attendanceService = mock(AttendanceService.class);
    private final LeaveApplicationService leaveService = mock(LeaveApplicationService.class);
    private final AttendanceApprovalService approvalService = mock(AttendanceApprovalService.class);
    private final PayrollCreditSweepService sweepService = mock(PayrollCreditSweepService.class);
    private final PayrollSettingLookup settings = mock(PayrollSettingLookup.class);
    private final ScheduledJobRunner runner = mock(ScheduledJobRunner.class);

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
     * run, and the payroll walk does; the summary says each.
     */
    @Test
    void nightly_beforeBillingDay_resolvesTheLeave_andWalks_withoutTheBillingDayApprovals() {
        when(leaveService.resolveSilentApprovals(LocalDate.of(2026, 12, 3))).thenReturn(2);
        billingDayIs(5);
        when(sweepService.runSweep()).thenReturn(sweep());

        String summary = jobsAt("2026-12-04T01:00").runNightly();

        assertThat(summary).isEqualTo("Leave: 2 silently approved. Billing day: not yet (day 5). Walk: 3 absence(s) "
                + "recorded, 40 assignment(s) visited, 12 credit(s) created, 1 settled, 0 with a problem, 2 waiting.");
        verifyNoInteractions(runner, approvalService);
        InOrder order = inOrder(leaveService, sweepService);
        order.verify(leaveService).resolveSilentApprovals(LocalDate.of(2026, 12, 3));
        order.verify(sweepService).runSweep();
    }

    /**
     * On billing day: the approvals run once for the month (the period), before the walk, for the requests on days
     * before the 1st of this month; their counts are in the summary.
     */
    @Test
    void nightly_onBillingDay_approvesWhatIsPendingFromEarlierMonths_onceForTheMonth_beforeTheWalk() {
        billingDayIs(5);
        when(sweepService.runSweep()).thenReturn(sweep());
        runnerRunsTheTask();
        when(approvalService.systemApprovePending(LocalDate.of(2026, 12, 1)))
                .thenReturn(new AttendanceApprovalService.SystemApprovals(5, 4, 1, 0));

        String summary = jobsAt("2026-12-05T01:00").runNightly();

        assertThat(summary).contains("Billing day: approved 4 of 5 request(s) pending before 2026-12-01 "
                + "(1 skipped).");
        InOrder order = inOrder(leaveService, runner, approvalService, sweepService);
        order.verify(leaveService).resolveSilentApprovals(LocalDate.of(2026, 12, 4));
        order.verify(runner).runOnce(eq(AttendanceJobs.BILLING_DAY_APPROVALS_JOB), eq("2026-12"),
                eq(AttendanceJobs.BILLING_DAY_APPROVALS_LEASE), any());
        order.verify(approvalService).systemApprovePending(LocalDate.of(2026, 12, 1));
        order.verify(sweepService).runSweep();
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
        when(sweepService.runSweep()).thenReturn(sweep());

        String summary = jobsAt("2026-12-05T01:00").runNightly();

        assertThat(summary).contains("Billing day: skipped, no Billing day setting in force.");
        verifyNoInteractions(runner, approvalService);
        verify(sweepService).runSweep();
    }

    @Test
    void anUnexpectedBillingDayError_isNotCaughtHere_soTheNightlyRunFails_andIsRetried() {
        when(settings.getNumber(eq(PayrollSettingKey.BILLING_DAY), any(LocalDate.class)))
                .thenThrow(new BusinessRuleException("Something else."));

        assertThatThrownBy(() -> jobsAt("2026-12-05T01:00").runNightly())
                .isInstanceOf(BusinessRuleException.class);
        verify(sweepService, never()).runSweep();
    }

    // ======================================================================================================= helpers

    /** The jobs at {@code time} IST. */
    private AttendanceJobs jobsAt(String time) {
        Clock clock = Clock.fixed(LocalDateTime.parse(time).atZone(IST).toInstant(), IST);
        return new AttendanceJobs(attendances, attendanceService, leaveService, approvalService, sweepService,
                settings, runner, clock);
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
}
