package in.anytimework.atwbackend.attendance;

import in.anytimework.atwbackend.attendance.SalaryReleaseTestFixture.Assignment;
import in.anytimework.atwbackend.attendance.SalaryReleaseTestFixture.CreditRow;
import in.anytimework.atwbackend.attendance.SalaryReleaseTestFixture.ExitMarker;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalService;
import in.anytimework.atwbackend.attendance.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.attendance.application.SweepOutcome;
import in.anytimework.atwbackend.vacancy.application.VacancyApplicationService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndingService;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.WorkerRemovalReason;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static in.anytimework.atwbackend.attendance.SalaryReleaseTestFixture.DAILY_RATE;
import static in.anytimework.atwbackend.attendance.SalaryReleaseTestFixture.SALARY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

/**
 * End to end (the real Spring context, real Postgres, Spring Modulith's real event publication registry), payroll
 * redesign step 1i, plan §18 AJ-21 (spec §9.3: a leaving worker's pending money is released immediately): a Salary
 * worker who leaves has their Pending pay released at their exit.
 *
 * <ul>
 *   <li>An ended assignment: the exit listener ({@code ReleasePayAtExitListener}) releases every Pending credit, in
 *       every month, once the ending commits, and records the exit for every day (ENDED), so a day credited after the
 *       exit starts Released.</li>
 *   <li>A vacancy whose end date has passed, without the assignment ending: the payroll walk releases the days up to
 *       that date (VACANCY_END_DATE). An extension makes the later days Pending again until the new date passes; an
 *       ending afterwards turns the exit into ENDED.</li>
 *   <li>A Daily assignment's pay is Released when it is credited: its ending changes nothing and records no exit.</li>
 * </ul>
 *
 * <p>The listener's own rules are unit-tested in {@code ReleasePayAtExitListenerTest}, the walk's in
 * {@code PayrollCreditSweepServiceTest}, and payroll's release in payroll's tests. Runs on the real clock: every date is
 * relative to today, and the vacancy's week-off is tomorrow's day of the week, so none of the days the tests record (the
 * last five days) is a week-off. Each test deletes its own rows afterwards ({@link SalaryReleaseTestFixture}).</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class ExitReleaseIntegrationTest {

    @Autowired
    private ApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;
    @Autowired
    private PayrollCreditSweepService sweep;
    @Autowired
    private VacancyApplicationService vacancyApplications;
    @Autowired
    private VacancyAssignmentEndingService assignmentEnding;
    @Autowired
    private AttendanceApprovalService approvals;

    private SalaryReleaseTestFixture fx;
    private LocalDate today;
    /** Tomorrow's day of the week: never one of the last six days, which the tests record. */
    private DayOfWeek weekOff;

    @BeforeEach
    void createMasterData() {
        fx = new SalaryReleaseTestFixture(context);
        fx.createMasterData();
        today = LocalDate.now(clock);
        weekOff = today.plusDays(1).getDayOfWeek();
    }

    @AfterEach
    void deleteThisTestsRows() {
        try {
            fx.cleanUp();
        } finally {
            fx.deleteMasterData();
        }
    }

    /**
     * The company removes a Salary worker who has Pending pay in last month and this one: once the removal commits,
     * the exit listener releases all of it (EXIT) and records the exit for every day. The day they were still checked in
     * for is flagged as a forgotten check-out by the removal; approved afterwards, it is credited Released at once.
     */
    @Test
    void removingASalaryWorker_releasesTheirPendingPayInEveryMonth_andADayApprovedAfterTheExitStartsReleased() {
        // Day 1 is a working day, so no week-off before it is paid as a day off.
        LocalDate start = workingDayOnOrAfter(today.minusMonths(1).withDayOfMonth(1));
        Assignment a = fx.assign(fx.newCompany(), VacancyType.SALARY, SALARY, start, today.plusDays(60), weekOff);
        LocalDate lastMonthDay = workingDayOnOrAfter(start.withDayOfMonth(10));
        LocalDate twoDaysAgo = today.minusDays(2);
        LocalDate yesterday = today.minusDays(1);
        fx.present(a, lastMonthDay);
        fx.present(a, twoDaysAgo);
        UUID openDay = fx.checkedInOnly(a, yesterday);

        sweep.sweepOne(a.applicationId());

        assertThat(fx.credits(a.applicationId())).as("Salary pay waits Pending while the worker works")
                .extracting(CreditRow::date, CreditRow::status, CreditRow::releaseKind)
                .containsExactly(tuple(lastMonthDay, "PENDING", null), tuple(twoDaysAgo, "PENDING", null));
        assertThat(fx.exitMarker(a.applicationId())).isEmpty();

        vacancyApplications.removeWorker(a.vacancyId(), a.workerId(), WorkerRemovalReason.PERFORMANCE, 3, false,
                fx.adminId());

        CreditPublications.awaitExitReleasesAttempted(jdbc, a.applicationId());
        assertThat(CreditPublications.exitReleasesFailed(jdbc, List.of(a.applicationId()))).isZero();
        assertThat(fx.exitMarker(a.applicationId())).contains(new ExitMarker("ENDED", null));
        List<CreditRow> released = fx.credits(a.applicationId());
        assertThat(released).as("released at the exit, each in its own month")
                .extracting(CreditRow::date, CreditRow::status, CreditRow::releaseKind, CreditRow::payrollMonth)
                .containsExactly(
                        tuple(lastMonthDay, "RELEASED", "EXIT", lastMonthDay.withDayOfMonth(1)),
                        tuple(twoDaysAgo, "RELEASED", "EXIT", twoDaysAgo.withDayOfMonth(1)));
        assertThat(released).allSatisfy(c -> assertThat(c.releasedAt()).isNotNull());

        // The removal flagged yesterday's open day (the open-day listener runs beside the exit listener).
        UUID decision = await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100))
                .until(() -> fx.pendingForgottenCheckout(openDay), Optional::isPresent).orElseThrow();
        approvals.approve(decision, fx.adminId(), null, null, null);

        CreditPublications.awaitAttempted(jdbc, a.applicationId());
        assertThat(CreditPublications.failed(jdbc, List.of(a.applicationId()))).isZero();
        assertThat(fx.credits(a.applicationId())).as("the day approved after the exit is credited Released at once")
                .filteredOn(c -> c.date().equals(yesterday))
                .extracting(CreditRow::status, CreditRow::releaseKind)
                .containsExactly(tuple("RELEASED", "EXIT"));
    }

    /**
     * A Salary vacancy's end date passes while the assignment is still running: the payroll walk releases the pay up to
     * that date (VACANCY_END_DATE) and settles the assignment. The vacancy is then extended: the new days are Pending
     * until the new end date passes, when the walk widens the exit and releases them. An auto-exit after that records
     * the exit for every day, with nothing left to release.
     */
    @Test
    void aVacancyEndDateThatPasses_releasesThePayUpToIt_anExtensionMakesTheNewDaysPending_andAnExitCoversEveryDay() {
        Assignment a = fx.assign(fx.newCompany(), VacancyType.SALARY, SALARY, today.minusDays(5),
                today.plusDays(30), weekOff);
        fx.present(a, today.minusDays(5));
        fx.present(a, today.minusDays(4));
        fx.present(a, today.minusDays(3));

        sweep.sweepOne(a.applicationId());

        assertThat(fx.credits(a.applicationId())).extracting(CreditRow::status)
                .containsExactly("PENDING", "PENDING", "PENDING");
        assertThat(fx.exitMarker(a.applicationId())).isEmpty();

        // The end date passes: three days ago was the vacancy's last day.
        fx.moveVacancyEndDate(a.vacancyId(), today.minusDays(3));

        SweepOutcome afterTheEndDate = sweep.sweepOne(a.applicationId());

        assertThat(fx.exitMarker(a.applicationId()))
                .contains(new ExitMarker("VACANCY_END_DATE", today.minusDays(3)));
        assertThat(fx.credits(a.applicationId())).hasSize(3)
                .extracting(CreditRow::status, CreditRow::releaseKind).containsOnly(tuple("RELEASED", "EXIT"));
        assertThat(afterTheEndDate.settled()).isTrue();

        // Extended through the real update: running again, payroll reopened.
        fx.extendVacancy(a.vacancyId(), today.plusDays(30));
        assertThat(fx.payrollSettledAt(a.applicationId())).isNull();
        fx.present(a, today.minusDays(2));
        fx.present(a, today.minusDays(1));

        sweep.sweepOne(a.applicationId());

        assertThat(fx.credits(a.applicationId())).as("the days after the old end date wait Pending")
                .extracting(CreditRow::date, CreditRow::status, CreditRow::releaseKind)
                .containsExactly(
                        tuple(today.minusDays(5), "RELEASED", "EXIT"),
                        tuple(today.minusDays(4), "RELEASED", "EXIT"),
                        tuple(today.minusDays(3), "RELEASED", "EXIT"),
                        tuple(today.minusDays(2), "PENDING", null),
                        tuple(today.minusDays(1), "PENDING", null));
        assertThat(fx.exitMarker(a.applicationId()))
                .contains(new ExitMarker("VACANCY_END_DATE", today.minusDays(3)));

        // The new end date passes too: the walk widens the exit and releases the rest.
        fx.moveVacancyEndDate(a.vacancyId(), today.minusDays(1));

        sweep.sweepOne(a.applicationId());

        assertThat(fx.exitMarker(a.applicationId()))
                .contains(new ExitMarker("VACANCY_END_DATE", today.minusDays(1)));
        assertThat(fx.credits(a.applicationId())).hasSize(5)
                .extracting(CreditRow::status, CreditRow::releaseKind).containsOnly(tuple("RELEASED", "EXIT"));

        // An auto-exit afterwards: the exit now covers every day.
        assignmentEnding.endAssignment(a.vacancyId(), a.workerId(), AssignmentEndedReason.AUTO_EXIT_ABSENCE);

        CreditPublications.awaitExitReleasesAttempted(jdbc, a.applicationId());
        assertThat(CreditPublications.exitReleasesFailed(jdbc, List.of(a.applicationId()))).isZero();
        assertThat(fx.exitMarker(a.applicationId())).contains(new ExitMarker("ENDED", null));
        assertThat(fx.credits(a.applicationId())).hasSize(5)
                .extracting(CreditRow::status).containsOnly("RELEASED");
    }

    /**
     * Daily pay is Released as soon as it is credited (AT_ONCE): the removal's exit publication completes without
     * touching it, and no exit is recorded.
     */
    @Test
    void removingADailyWorker_changesNoCredit_andRecordsNoExit() {
        Assignment a = fx.assign(fx.newCompany(), VacancyType.DAILY, DAILY_RATE, today.minusDays(5),
                today.plusDays(30), weekOff);
        fx.present(a, today.minusDays(3));
        fx.present(a, today.minusDays(2));

        sweep.sweepOne(a.applicationId());

        assertThat(fx.credits(a.applicationId())).hasSize(2)
                .extracting(CreditRow::status, CreditRow::releaseKind).containsOnly(tuple("RELEASED", "AT_ONCE"));

        vacancyApplications.removeWorker(a.vacancyId(), a.workerId(), WorkerRemovalReason.PERFORMANCE, 3, false,
                fx.adminId());

        CreditPublications.awaitExitReleasesAttempted(jdbc, a.applicationId());
        assertThat(CreditPublications.exitReleasesPublished(jdbc, List.of(a.applicationId()))).isEqualTo(1);
        assertThat(CreditPublications.exitReleasesFailed(jdbc, List.of(a.applicationId()))).isZero();
        assertThat(fx.exitMarker(a.applicationId())).isEmpty();
        assertThat(fx.credits(a.applicationId())).hasSize(2)
                .extracting(CreditRow::status, CreditRow::releaseKind).containsOnly(tuple("RELEASED", "AT_ONCE"));
    }

    /** {@code date}, or the next day when it is the vacancy's week-off. */
    private LocalDate workingDayOnOrAfter(LocalDate date) {
        return date.getDayOfWeek() == weekOff ? date.plusDays(1) : date;
    }
}
