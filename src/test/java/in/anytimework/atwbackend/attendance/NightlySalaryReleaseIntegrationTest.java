package in.anytimework.atwbackend.attendance;

import in.anytimework.atwbackend.attendance.SalaryReleaseTestFixture.Assignment;
import in.anytimework.atwbackend.attendance.SalaryReleaseTestFixture.Company;
import in.anytimework.atwbackend.attendance.SalaryReleaseTestFixture.CreditRow;
import in.anytimework.atwbackend.attendance.SalaryReleaseTestFixture.MonthClose;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalService;
import in.anytimework.atwbackend.attendance.jobs.application.AttendanceJobs;
import in.anytimework.atwbackend.attendance.application.AttendanceService;
import in.anytimework.atwbackend.attendance.leave.application.LeaveApplicationService;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollLateNoticeArrearsService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollMonthNetCheckService.MonthNetRecheck;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollMonthNetCheckService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSalaryReleaseService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.shared.scheduling.ScheduledJobRunner;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyExpiryService;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;

import static in.anytimework.atwbackend.attendance.SalaryReleaseTestFixture.DAILY_RATE;
import static in.anytimework.atwbackend.attendance.SalaryReleaseTestFixture.IST;
import static in.anytimework.atwbackend.attendance.SalaryReleaseTestFixture.SALARY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The nightly job's Salary release on billing day (payroll redesign step 1i, plan §18 AJ-20, AR-8), driven through
 * {@link AttendanceJobs#runNightly} with a fixed clock against the real release ({@link PayrollSalaryReleaseService})
 * and the real Payroll Settings (Billing day 5, seeded from 1 Jan 2026), on real Postgres.
 *
 * <ul>
 *   <li>The night of 4 Jan 2027 (before billing day) releases nothing of December, but catches up an older month still
 *       holding Pending pay that nobody released (October).</li>
 *   <li>The night of 5 Jan 2027 (billing day) releases December for every company with credits in it: a Salary company
 *       (its Pending pay becomes Released), a Daily-only company (its month is released with no money moving) and a
 *       soft-deleted company. The System is the one who released them; no month is ever fully closed.</li>
 *   <li>A night with no Billing day in force releases nothing.</li>
 * </ul>
 *
 * <p><b>Only the release step touches the database.</b> The job is built here, not taken from the context: the leave,
 * billing-day approval, walk, month-net and late-notice arrears steps are mocks (their own tests cover them) and so is
 * the job runner, so the night changes no attendance. The release itself acts on every company-month that is due in
 * the shared test database, so the assertions look only at this test's companies and the summary is checked for its
 * month, not its counts. The credits are made by the real payroll walk ({@link PayrollCreditSweepService#sweepOne}) on
 * the real clock, for vacancies that run past today, so none has passed its end date.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class NightlySalaryReleaseIntegrationTest {

    private static final LocalDate OCT_1 = LocalDate.of(2026, 10, 1);
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);   // a Monday
    private static final LocalDate OCT_6 = LocalDate.of(2026, 10, 6);
    private static final LocalDate DEC_1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate DEC_7 = LocalDate.of(2026, 12, 7);   // a Monday
    private static final LocalDate DEC_8 = LocalDate.of(2026, 12, 8);
    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth DECEMBER = YearMonth.of(2026, 12);

    @Autowired
    private ApplicationContext context;
    @Autowired
    private Clock clock;
    @Autowired
    private PayrollCreditSweepService sweep;
    @Autowired
    private PayrollSalaryReleaseService salaryRelease;
    @Autowired
    private PayrollSettingLookup payrollSettings;

    private final LeaveApplicationService leaveService = mock(LeaveApplicationService.class);
    private final AttendanceApprovalService approvalService = mock(AttendanceApprovalService.class);
    private final PayrollCreditSweepService walk = mock(PayrollCreditSweepService.class);
    private final PayrollMonthNetCheckService monthNet = mock(PayrollMonthNetCheckService.class);
    private final PayrollLateNoticeArrearsService lateNoticeArrears = mock(PayrollLateNoticeArrearsService.class);
    private final ScheduledJobRunner runner = mock(ScheduledJobRunner.class);

    private SalaryReleaseTestFixture fx;
    /** Every vacancy here runs well past today, so the walk never sees an end date that has passed. */
    private LocalDate farEnd;

    @BeforeEach
    void createMasterData() {
        fx = new SalaryReleaseTestFixture(context);
        fx.createMasterData();
        farEnd = LocalDate.now(clock).plusDays(60);
        when(walk.runSweep()).thenReturn(new PayrollSweepResult(0, 0, 0, 0, 0, 0, List.of(), 0, List.of()));
        when(monthNet.recheck(any())).thenReturn(new MonthNetRecheck(0, 0, 0));
        when(lateNoticeArrears.runPending()).thenReturn("no late notice waiting");
        // The billing-day approvals (a mocked step here) are "already done" for the month.
        when(runner.runOnce(anyString(), anyString(), any(Duration.class), any()))
                .thenReturn(ScheduledJobRunner.Outcome.SKIPPED);
    }

    @AfterEach
    void deleteThisTestsRows() {
        try {
            fx.cleanUp();
        } finally {
            fx.deleteMasterData();
        }
    }

    @Test
    void theNightBeforeBillingDay_catchesUpOlderMonthsOnly_andBillingDayReleasesLastMonthForEveryCompany_bySystem() {
        Company salaryCompany = fx.newCompany();
        Assignment salary = salaryAssignment(salaryCompany, DEC_1, DEC_7, DEC_8);
        Company dailyCompany = fx.newCompany();
        Assignment daily = fx.assign(dailyCompany, VacancyType.DAILY, DAILY_RATE, DEC_1, farEnd, DayOfWeek.SUNDAY);
        fx.present(daily, DEC_7);
        fx.present(daily, DEC_8);
        Company lateCompany = fx.newCompany();
        Assignment late = salaryAssignment(lateCompany, OCT_1, OCT_5, OCT_6);
        Company goneCompany = fx.newCompany();
        Assignment gone = salaryAssignment(goneCompany, DEC_1, DEC_7, DEC_8);
        for (Assignment a : List.of(salary, daily, late, gone)) {
            sweep.sweepOne(a.applicationId());
        }
        fx.softDelete(goneCompany);

        assertThat(fx.credits(salary.applicationId())).extracting(CreditRow::status)
                .containsExactly("PENDING", "PENDING");
        assertThat(fx.credits(late.applicationId())).extracting(CreditRow::status)
                .containsExactly("PENDING", "PENDING");
        assertThat(fx.credits(gone.applicationId())).extracting(CreditRow::status)
                .containsExactly("PENDING", "PENDING");
        assertThat(fx.credits(daily.applicationId())).hasSize(2)
                .extracting(CreditRow::status, CreditRow::releaseKind).containsOnly(tuple("RELEASED", "AT_ONCE"));

        // 4 Jan 2027, the night before billing day: releases up to November.
        String fourth = nightAt("2027-01-04T01:00").runNightly();

        assertThat(fourth).contains("Billing day: not yet (day 5).").contains("Salary release: released ")
                .contains("up to November 2026");
        assertThat(fx.credits(salary.applicationId())).as("December waits for billing day")
                .extracting(CreditRow::status).containsOnly("PENDING");
        assertThat(fx.monthClose(salaryCompany.id(), DECEMBER)).isEmpty();
        assertThat(fx.monthClose(dailyCompany.id(), DECEMBER)).isEmpty();
        assertThat(fx.credits(gone.applicationId())).extracting(CreditRow::status).containsOnly("PENDING");
        assertThat(fx.credits(late.applicationId())).as("October's Pending pay, a month nobody released")
                .extracting(CreditRow::status, CreditRow::releaseKind, CreditRow::updatedBy)
                .containsOnly(tuple("RELEASED", "MONTH_RELEASE", "system"));
        assertReleasedBySystem(lateCompany, OCTOBER);

        // 5 Jan 2027, billing day: December is released for every company with credits in it.
        String fifth = nightAt("2027-01-05T01:00").runNightly();

        assertThat(fifth).contains("Billing day: already done for 2027-01.").contains("Salary release: released ")
                .contains("up to December 2026");
        assertThat(fx.credits(salary.applicationId()))
                .extracting(CreditRow::status, CreditRow::releaseKind, CreditRow::updatedBy)
                .containsOnly(tuple("RELEASED", "MONTH_RELEASE", "system"));
        assertThat(fx.credits(salary.applicationId())).allSatisfy(c -> assertThat(c.releasedAt()).isNotNull());
        assertReleasedBySystem(salaryCompany, DECEMBER);
        assertThat(fx.credits(daily.applicationId())).as("a Daily-only month moves no money")
                .extracting(CreditRow::status, CreditRow::releaseKind).containsOnly(tuple("RELEASED", "AT_ONCE"));
        assertReleasedBySystem(dailyCompany, DECEMBER);
        assertThat(fx.credits(gone.applicationId())).as("a soft-deleted company's month is released too")
                .extracting(CreditRow::status, CreditRow::releaseKind).containsOnly(tuple("RELEASED", "MONTH_RELEASE"));
        assertReleasedBySystem(goneCompany, DECEMBER);
    }

    /**
     * Without a Billing day in force (the setting starts on 1 Jan 2026), the step is skipped and nothing moves. The
     * night's summary still ends with the month-net step and then the late-notice arrears, its last step (step 2a-3,
     * plan §18 AT-5; a mock here).
     */
    @Test
    void aNightWithoutABillingDayInForce_skipsTheRelease() {
        Company company = fx.newCompany();
        Assignment salary = salaryAssignment(company, DEC_1, DEC_7, DEC_8);
        sweep.sweepOne(salary.applicationId());

        String summary = nightAt("2025-12-05T01:00").runNightly();

        assertThat(summary).contains("Billing day: skipped, no Billing day setting in force.")
                .contains("Salary release: skipped, no Billing day setting in force.")
                .endsWith("Month net: 0 worker-month(s) checked, 0 raised, 0 resolved."
                        + " Arrears: no late notice waiting");
        assertThat(fx.credits(salary.applicationId())).extracting(CreditRow::status)
                .containsExactly("PENDING", "PENDING");
        assertThat(fx.monthClose(company.id(), DECEMBER)).isEmpty();
    }

    /** A one-worker Salary vacancy from {@code start}, Sunday off, worked on the two days given. */
    private Assignment salaryAssignment(Company company, LocalDate start, LocalDate worked, LocalDate alsoWorked) {
        Assignment a = fx.assign(company, VacancyType.SALARY, SALARY, start, farEnd, DayOfWeek.SUNDAY);
        fx.present(a, worked);
        fx.present(a, alsoWorked);
        return a;
    }

    /** The month's earnings are closed by the System (no admin), and the month isn't fully closed. */
    private void assertReleasedBySystem(Company company, YearMonth month) {
        assertThat(fx.monthClose(company.id(), month)).as("%s of company %s", month, company.id())
                .hasValueSatisfying((MonthClose close) -> {
                    assertThat(close.state()).isEqualTo("EARNINGS_CLOSED");
                    assertThat(close.earningsClosedByAdminId()).isNull();
                    assertThat(close.earningsClosedAt()).isNotNull();
                });
    }

    /**
     * The nightly job with its clock fixed at {@code time} IST: the real Salary release and Payroll Settings, every
     * other step mocked (see the class Javadoc).
     */
    private AttendanceJobs nightAt(String time) {
        Clock night = Clock.fixed(LocalDateTime.parse(time).atZone(IST).toInstant(), IST);
        return new AttendanceJobs(mock(AttendanceRepository.class), mock(AttendanceService.class), leaveService,
                approvalService, walk, salaryRelease, monthNet, lateNoticeArrears, nothingToExpire(),
                payrollSettings, runner, night);
    }

    /** The nightly expiry with nothing due (these tests are about other steps). */
    private static VacancyExpiryService nothingToExpire() {
        VacancyExpiryService expiry = mock(VacancyExpiryService.class);
        when(expiry.expireDue()).thenReturn(new VacancyExpiryService.ExpiryRun(0, 0, 0));
        return expiry;
    }
}
