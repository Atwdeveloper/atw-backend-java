package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.attendance.application.AttendanceService;
import in.anytimework.atwbackend.attendance.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.attendance.application.PayrollSweepResult;
import in.anytimework.atwbackend.attendance.application.SweepOutcome;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.LineSums;
import in.anytimework.atwbackend.payroll.engine.CreditKind;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.vacancy.application.VacancyApplicationService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndingService;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.WorkerRemovalReason;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CENT;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.MIN_DAILY_WAGE;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.PAID_HOURS;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.money;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * End-to-end tests of payroll redesign step 1f: real attendance, swept by the real
 * {@link PayrollCreditSweepService#sweepOne}, credited by the real payroll writer on the new engine, read back from
 * the database (the local {@code atw_test} Postgres). The last scenario adds step 1h-2's decisions about a day
 * ({@code attendance_approval} rows).
 *
 * <p><b>How each test works.</b> {@link CreditTestFixture} creates a worker and a vacancy through the real services,
 * moves the vacancy into October 2026 (a fixed, fully past month: 31 days, Sundays 4/11/18/25), and inserts the
 * attendance rows the scenario needs. The test then calls {@code sweepOne} for its OWN assignment only - never the
 * whole-system {@code runSweep}, whose counts would include other tests' data - and checks the saved
 * {@code payroll_credit} rows (and their lines, running totals and anomalies). Amounts are stored with 6 decimals; the
 * tests add the stored values up and round to 2 decimals (HALF_UP) before comparing, as a payslip would.</p>
 *
 * <p><b>Not {@code @Transactional}.</b> The sweep commits each day in its own transaction, so the tests commit too and
 * {@link CreditTestFixture#cleanUp()} deletes every row the test made, children first, after each test.</p>
 *
 * <p><b>"Preview = payroll".</b> Some tests rebuild a credit with the engine directly
 * ({@link CreditTestFixture#preview}: the same locked terms, statutory law, minimum wage and settings the writer
 * reads) and check the saved credits say the same - so what an admin is quoted when publishing is what payroll pays.</p>
 *
 * <p><b>Since step 1h-3</b> a day is credited when it becomes final, by an event's listener in the background (plan §18
 * AP-4; {@link PayrollCreditOnEventsIntegrationTest} covers that path), and this walk is the "retry now" behind it: it
 * carries on past a day still waiting, reports the first one, and moves the assignment's settled mark over the
 * unbroken run of settled days it began with (AP-8, AP-5). The attendance rows and decisions here are inserted with
 * plain SQL, which publishes no event, so the walk is the only path that credits these days and its counts are exact.
 * A credit is paid in its work month while the company hasn't fully closed it (AP-2): {@code payrollMonth}.</p>
 *
 * <p><b>Money states (step 1i).</b> Daily and Hourly pay is RELEASED as soon as it is credited (AT_ONCE). Every Salary
 * vacancy here ended on a date that has passed, so the walk first records the worker's exit through that date
 * ({@code payroll_exit_release}) and releases what was Pending (plan §18 AJ-21), and the days it then credits start
 * RELEASED at the exit (EXIT) instead of PENDING.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PayrollCreditSweepIntegrationTest {

    private static final LocalDate OCT_2 = LocalDate.of(2026, 10, 2);
    private static final LocalDate OCT_3 = LocalDate.of(2026, 10, 3);
    /** A Sunday: every test vacancy's week-off. */
    private static final LocalDate OCT_4 = LocalDate.of(2026, 10, 4);
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate OCT_6 = LocalDate.of(2026, 10, 6);
    private static final LocalDate OCT_7 = LocalDate.of(2026, 10, 7);
    /** A Monday. */
    private static final LocalDate OCT_26 = LocalDate.of(2026, 10, 26);
    /** A Sunday. */
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    private static final LocalDate NOV_2 = LocalDate.of(2026, 11, 2);
    private static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);
    private static final LocalTime NINE_AM = LocalTime.of(9, 0);
    private static final LocalTime SIX_PM = LocalTime.of(18, 0);

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditSweepService sweep;
    @Autowired
    private VacancyApplicationService vacancyApplications;
    @Autowired
    private VacancyAssignmentEndingService assignmentEnding;
    @Autowired
    private AttendanceService attendanceService;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private JdbcTemplate jdbc;

    private CreditTestFixture fx;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        fx.cleanUp();
    }

    @AfterAll
    void deleteMasterData() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    // ========================================================================================= Salary month

    /**
     * Scenario 1 (spec Example 4, the week-off fix): a Salary worker present on every working day of October gets one
     * SALARY_DAY credit for each of the 31 calendar days - the four Sundays as paid days off with no attendance row -
     * and the 31 credits add up to exactly the month: the pay-rate share is the salary to the paisa, and every total
     * equals the engine's Salary month quote. The vacancy ended on 31 Oct, a date that has passed, so the walk records
     * the exit through it before crediting and every credit starts RELEASED at the exit (step 1i). A second sweep adds
     * nothing.
     */
    @Test
    void aSalaryOctoberIsPaidEveryCalendarDayAndAddsUpToTheSalaryAndTheMonthsQuote() {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.SALARY, new BigDecimal("20000.00"), OCT_1, OCT_31,
                false, null, null, false);
        fx.presentEveryWorkingDay(a, OCT_1, OCT_31);

        SweepOutcome outcome = sweep.sweepOne(a.applicationId());

        assertThat(outcome.waiting()).as("no day is waiting").isNull();
        assertThat(outcome.creditsCreated()).isEqualTo(31);
        assertThat(outcome.daysProcessed()).isEqualTo(31);
        assertThat(outcome.settled()).as("the vacancy ended on 31 Oct and every day is credited").isTrue();
        assertThat(fx.payrollSettledAt(a.applicationId())).isNotNull();

        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits).hasSize(31);
        assertThat(credits).extracting(CreditRow::date).doesNotHaveDuplicates()
                .allSatisfy(date -> assertThat(date.getMonthValue()).isEqualTo(10));
        assertThat(credits).extracting(CreditRow::type).containsOnly("SALARY_DAY");
        assertThat(credits).extracting(CreditRow::vacancyType).containsOnly("SALARY");
        assertThat(credits).extracting(CreditRow::status).as("released at the exit, never Pending")
                .containsOnly("RELEASED");
        assertThat(credits).extracting(CreditRow::releaseKind).containsOnly("EXIT");
        assertThat(credits).allSatisfy(c -> assertThat(c.releasedAt()).isNotNull());
        assertThat(fx.exitMarker(a.applicationId())).as("the exit recorded through the vacancy's end date")
                .contains(new CreditTestFixture.ExitMarker("VACANCY_END_DATE", OCT_31));
        assertThat(credits).extracting(CreditRow::trial).containsOnly(false);
        assertThat(credits).extracting(CreditRow::payrollMonth)
                .as("paid in the work month: the company hasn't closed October (plan §18 AP-2)").containsOnly(OCT_1);
        assertThat(credits).filteredOn(c -> c.date().getDayOfWeek() == DayOfWeek.SUNDAY)
                .as("the four Sundays are paid days off").hasSize(4)
                .allSatisfy(c -> assertThat(c.attendanceId()).isNull());
        assertThat(credits).filteredOn(c -> c.date().getDayOfWeek() != DayOfWeek.SUNDAY)
                .as("the 27 worked days point at their attendance").hasSize(27)
                .allSatisfy(c -> assertThat(c.attendanceId()).isNotNull());

        // The salary is shared over the 31 days: the pay-rate lines add back up to it, to the paisa.
        assertThat(money(fx.insidePayRateTotal(a.applicationId()))).isEqualByComparingTo("20000.00");

        // Preview = payroll: the engine's Salary month (31 days, 27 worked shifts) equals the 31 day credits.
        PayResult month = fx.preview(a, CreditKind.SALARY_MONTH, OCT_1, null, 27, null);
        assertThat(month.error()).isNull();
        assertSameMoney(LineSums.ofCredits(credits), LineSums.of(month));

        // The month's capped row (Employee PF) took exactly what the credits' lines say; 20,000 stays under the ceiling.
        assertThat(money(fx.runningTotalAmount(worker, OCT_1)))
                .isEqualByComparingTo(money(fx.cappedStatutoryTotal(worker, OCT_1, OCT_31)))
                .isPositive();

        // Idempotent: sweeping the settled assignment again creates nothing.
        assertThat(sweep.sweepOne(a.applicationId()).creditsCreated()).isZero();
        assertThat(fx.credits(a.applicationId())).hasSize(31);
    }

    // ========================================================================================== Daily days

    /**
     * Scenario 2: a Daily worker's days become DAY credits; the Sunday they worked also earns WEEK_OFF_WORK; overtime
     * earns an OVERTIME credit whose minutes are capped at the time between the shift end and the check-out (a stale
     * recorded figure is never paid); an absence earns nothing; the first working day with no attendance yet is
     * reported and the walk carries on past it (plan §18 AP-8: no later day has a row here, so nothing more is
     * credited). Each saved credit equals the engine's own figure for that day (preview = payroll).
     */
    @Test
    void aDailyWeekGetsDayWeekOffWorkAndCappedOvertimeCreditsAndReportsTheFirstMissingDay() {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"), OCT_1, OCT_31,
                true, null, null, false);
        UUID oct1 = fx.present(a, OCT_1, NINE_AM, SIX_PM, null);
        // 120 overtime minutes recorded, but the worker checked out at 19:30: only 90 minutes are after the shift end.
        UUID oct2 = fx.present(a, OCT_2, NINE_AM, LocalTime.of(19, 30), 120);
        fx.absent(a, OCT_3, "ABSENT_UNEXCUSED");
        UUID oct4 = fx.present(a, OCT_4, NINE_AM, SIX_PM, null);
        // 5 Oct, a working day, has no attendance row yet.

        SweepOutcome outcome = sweep.sweepOne(a.applicationId());

        assertThat(outcome.creditsCreated()).isEqualTo(5);
        assertThat(outcome.daysProcessed()).as("the three worked days").isEqualTo(3);
        assertThat(outcome.settled()).isFalse();
        assertThat(outcome.waiting()).isNotNull();
        assertThat(outcome.waiting().date()).isEqualTo(OCT_5);
        assertThat(outcome.waiting().reason()).isEqualTo(PayrollSweepResult.WaitingReason.ATTENDANCE_MISSING);
        assertThat(fx.payrollSettledAt(a.applicationId())).isNull();

        List<CreditRow> credits = fx.credits(a.applicationId());
        Map<LocalDate, List<String>> typesByDay = credits.stream().collect(Collectors.groupingBy(CreditRow::date,
                TreeMap::new, Collectors.mapping(CreditRow::type, Collectors.toList())));
        assertThat(typesByDay).containsOnlyKeys(OCT_1, OCT_2, OCT_4);
        assertThat(typesByDay.get(OCT_1)).containsExactly("DAY");
        assertThat(typesByDay.get(OCT_2)).containsExactlyInAnyOrder("DAY", "OVERTIME");
        assertThat(typesByDay.get(OCT_4)).containsExactlyInAnyOrder("DAY", "WEEK_OFF_WORK");
        assertThat(credits).extracting(CreditRow::status).as("Daily pay").containsOnly("RELEASED");
        assertThat(credits).extracting(CreditRow::releaseKind).containsOnly("AT_ONCE");
        assertThat(fx.exitMarker(a.applicationId())).as("only Salary pay waits for an exit").isEmpty();
        assertThat(credits).extracting(CreditRow::trial).containsOnly(false);

        CreditRow day = only(credits, OCT_1, "DAY");
        CreditRow overtime = only(credits, OCT_2, "OVERTIME");
        CreditRow weekOffWork = only(credits, OCT_4, "WEEK_OFF_WORK");
        assertThat(day.attendanceId()).isEqualTo(oct1);
        assertThat(overtime.attendanceId()).isEqualTo(oct2);
        assertThat(overtime.overtimeMinutes()).as("capped at check-out minus the shift end").isEqualTo(90);
        assertThat(weekOffWork.attendanceId()).isEqualTo(oct4);
        assertThat(overtime.gross()).isPositive();
        assertThat(weekOffWork.gross()).isPositive();

        // A Daily day is paid its whole pay rate (Pay Rate Breakup + the Benefits included in it).
        assertThat(money(fx.insidePayRateOf(day.id()))).isEqualByComparingTo("1000.00");

        // Preview = payroll, one credit at a time (Daily hours = the shift's paid hours; 90 minutes = 1.5 hours).
        assertSameMoney(LineSums.ofCredits(List.of(day)),
                LineSums.of(fx.preview(a, CreditKind.DAY, OCT_1, PAID_HOURS, 1, null)));
        assertSameMoney(LineSums.ofCredits(List.of(overtime)),
                LineSums.of(fx.preview(a, CreditKind.OVERTIME, OCT_2, PAID_HOURS, 1, new BigDecimal("1.5"))));
        assertSameMoney(LineSums.ofCredits(List.of(weekOffWork)),
                LineSums.of(fx.preview(a, CreditKind.WEEK_OFF_WORK, OCT_4, PAID_HOURS, 1, null)));
    }

    // ========================================================================================= Hourly days

    /**
     * Scenario 3 (design 20.5, plan §18 AJ-8): an Hourly worker who leaves early is paid the share of the shift they
     * were there for, the unpaid lunch taken off in proportion; time before and after the shift is never paid (only
     * overtime pays after it), so a longer day is paid the shift's paid hours.
     */
    @Test
    void anHourlyPartDayIsPaidItsShareOfTheShift_andTimeOutsideTheShiftIsNotPaid() {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.HOURLY, new BigDecimal("100.00"), OCT_1, OCT_31,
                false, null, null, false);
        fx.present(a, OCT_1, NINE_AM, LocalTime.of(13, 0), null);                 // 240 of the 540 shift minutes
        fx.present(a, OCT_2, LocalTime.of(8, 30), LocalTime.of(18, 30), null);    // 10 hours on site, the whole shift

        SweepOutcome outcome = sweep.sweepOne(a.applicationId());

        assertThat(outcome.creditsCreated()).isEqualTo(2);
        assertThat(outcome.waiting()).isNotNull();
        assertThat(outcome.waiting().date()).isEqualTo(OCT_3);
        assertThat(outcome.waiting().reason()).isEqualTo(PayrollSweepResult.WaitingReason.ATTENDANCE_MISSING);

        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits).extracting(CreditRow::type).containsExactly("DAY", "DAY");
        assertThat(money(fx.insidePayRateOf(only(credits, OCT_1, "DAY").id())))
                .as("100 an hour x 8 paid hours x 240/540").isEqualByComparingTo("355.56");
        assertThat(money(fx.insidePayRateOf(only(credits, OCT_2, "DAY").id())))
                .as("100 an hour x the 8 paid hours").isEqualByComparingTo("800.00");
    }

    /**
     * Plan §18 AJ-8 end to end on a Daily ₹800 (9:00-18:00, unpaid 1-hour lunch = 540 shift minutes), with the grace
     * read from the database (Payroll Settings' default, 30 minutes): within the grace the day counts from 9:00, past it
     * from the check-in; leaving early counts to the check-out.
     */
    @Test
    void aDailyPartDayIsPaidItsShareOfTheShift_withTheGraceDecidingWhereALateDayStarts() {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.DAILY, new BigDecimal("800.00"), OCT_1, OCT_31,
                false, null, null, false);
        fx.present(a, OCT_1, LocalTime.of(9, 30), SIX_PM, null);              // within the grace: the whole day
        fx.present(a, OCT_2, LocalTime.of(9, 31), SIX_PM, null);              // 509 of 540 minutes
        fx.present(a, OCT_3, LocalTime.of(13, 0), LocalTime.of(17, 0), null); // 240 of 540 minutes

        sweep.sweepOne(a.applicationId());

        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(money(fx.insidePayRateOf(only(credits, OCT_1, "DAY").id()))).isEqualByComparingTo("800.00");
        assertThat(money(fx.insidePayRateOf(only(credits, OCT_2, "DAY").id())))
                .as("800 x 509/540").isEqualByComparingTo("754.07");
        assertThat(money(fx.insidePayRateOf(only(credits, OCT_3, "DAY").id())))
                .as("800 x 240/540").isEqualByComparingTo("355.56");
    }

    // ======================================================================================== unpaid trial

    /**
     * Scenario 4 (spec Example 11, first half): while an unpaid trial is not passed, the day's credit is saved HELD and
     * adds nothing to the month's running totals; once enough time is worked, the next sweep releases it (RELEASED at
     * once: Daily pay) before crediting the new day, and the running total grows by both days. While it is HELD its day
     * is credited all the same (plan §18 AP-6, review TEST-1): payroll answers attendance's credited-day lock for a
     * credit in any status.
     */
    @Test
    void anUnpaidTrialHoldsTheCreditsUntilItIsPassedAndTheNextSweepReleasesThem() {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"), OCT_1, OCT_31,
                false, null, 4, false);
        fx.present(a, OCT_1, NINE_AM, LocalTime.of(11, 0), null);    // 2 hours of a 4-hour unpaid trial

        SweepOutcome first = sweep.sweepOne(a.applicationId());

        assertThat(first.creditsCreated()).isEqualTo(1);
        assertThat(first.waiting()).isNotNull();
        assertThat(first.waiting().date()).isEqualTo(OCT_2);
        List<CreditRow> held = fx.credits(a.applicationId());
        assertThat(held).hasSize(1);
        assertThat(held.get(0).status()).isEqualTo("HELD");
        assertThat(held.get(0).trial()).as("inside the trial window").isTrue();
        assertThat(fx.runningTotalAmount(worker, OCT_1)).as("a held credit adds nothing to the month")
                .isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(ingestion.hasCreditOn(a.applicationId(), OCT_1)).as("the HELD credit's day is credited").isTrue();
        assertThat(ingestion.hasCreditOn(a.applicationId(), OCT_2)).as("a day with no credit is not").isFalse();
        assertThat(ingestion.creditedDates(List.of(a.applicationId()), OCT_1, OCT_31)).as("October's credited days")
                .isEqualTo(Map.of(a.applicationId(), Set.of(OCT_1)));

        fx.present(a, OCT_2, NINE_AM, SIX_PM, null);    // 11 hours worked in all: the trial is passed

        SweepOutcome second = sweep.sweepOne(a.applicationId());

        assertThat(second.creditsCreated()).as("2 Oct only; 1 Oct is released, not made again").isEqualTo(1);
        assertThat(second.waiting()).isNotNull();
        assertThat(second.waiting().date()).isEqualTo(OCT_3);
        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits).extracting(CreditRow::date).containsExactly(OCT_1, OCT_2);
        assertThat(credits).extracting(CreditRow::status).containsOnly("RELEASED");
        assertThat(credits).extracting(CreditRow::releaseKind).containsOnly("AT_ONCE");
        assertThat(credits).extracting(CreditRow::trial).containsExactly(true, false);
        BigDecimal employeePf = money(fx.cappedStatutoryTotal(worker, OCT_1, OCT_31));
        assertThat(employeePf).as("both days' Employee PF").isPositive();
        assertThat(money(fx.runningTotalAmount(worker, OCT_1))).as("the released day now counts")
                .isEqualByComparingTo(employeePf);
    }

    /**
     * Scenario 5 (spec Example 11, second half): the company removes the worker inside their unpaid trial (2 hours of 4
     * worked); the next sweep finds the assignment finished, forfeits the held credit (nothing is added anywhere) and
     * marks the assignment settled for payroll. The FORFEITED credit still makes its day credited (plan §18 AP-6,
     * review TEST-1).
     */
    @Test
    void anAssignmentEndedInsideAnUnpaidTrialForfeitsTheHeldCreditsAndIsSettled() {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"), OCT_1, OCT_31,
                false, null, 4, false);
        fx.present(a, OCT_1, NINE_AM, LocalTime.of(11, 0), null);
        assertThat(sweep.sweepOne(a.applicationId()).creditsCreated()).as("1 Oct, held").isEqualTo(1);

        // A COMPANY_REMOVAL through the real removal (it records the reason and rating the database requires), moved
        // to 2 Oct before they worked: their last employed day is 1 Oct.
        vacancyApplications.removeWorker(a.vacancyId(), worker, WorkerRemovalReason.PERFORMANCE, 2, false,
                fx.adminId());
        fx.backdateAssignmentEnd(a.applicationId(), OCT_2, LocalTime.of(10, 0));

        SweepOutcome outcome = sweep.sweepOne(a.applicationId());

        assertThat(outcome.creditsCreated()).isZero();
        assertThat(outcome.waiting()).isNull();
        assertThat(outcome.settled()).isTrue();
        assertThat(fx.payrollSettledAt(a.applicationId())).isNotNull();
        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits).hasSize(1);
        assertThat(credits.get(0).status()).isEqualTo("FORFEITED");
        assertThat(fx.runningTotalAmount(worker, OCT_1)).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(ingestion.hasCreditOn(a.applicationId(), OCT_1)).as("the FORFEITED credit's day is credited")
                .isTrue();
        assertThat(ingestion.creditedDates(List.of(a.applicationId()), OCT_1, OCT_31)).as("October's credited days")
                .isEqualTo(Map.of(a.applicationId(), Set.of(OCT_1)));
    }

    // ===================================================================================== finished / reopened

    /**
     * Scenario 6: an assignment whose vacancy reached its end date (31 Oct) is settled once every day is credited,
     * without the assignment being ended. Extending the vacancy through the real update clears the settled marker, and
     * the next sweep credits the added days (Sunday 1 Nov, a paid day off) until the first day with no attendance.
     * Step 1i: the walk records the exit through each end date that has passed, so October's days start RELEASED at the
     * exit; the extension's new end date (30 Nov) has passed too, so the marker moves on to it (never back) and 1 Nov
     * starts RELEASED as well.
     */
    @Test
    void anAssignmentWhoseVacancyReachedItsEndIsSettledAndExtendingTheVacancyReopensIt() {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.SALARY, new BigDecimal("20000.00"), OCT_26, OCT_31,
                false, null, null, false);
        fx.presentEveryWorkingDay(a, OCT_26, OCT_31);    // Monday to Saturday

        SweepOutcome first = sweep.sweepOne(a.applicationId());

        assertThat(first.creditsCreated()).isEqualTo(6);
        assertThat(first.waiting()).isNull();
        assertThat(first.settled()).isTrue();
        assertThat(fx.payrollSettledAt(a.applicationId())).isNotNull();
        assertThat(fx.exitMarker(a.applicationId()))
                .contains(new CreditTestFixture.ExitMarker("VACANCY_END_DATE", OCT_31));
        assertThat(fx.credits(a.applicationId())).extracting(CreditRow::releaseKind).containsOnly("EXIT");

        fx.extendVacancy(a.vacancyId(), NOV_30);

        assertThat(fx.payrollSettledAt(a.applicationId())).as("the extension reopens payroll").isNull();

        SweepOutcome second = sweep.sweepOne(a.applicationId());

        assertThat(second.creditsCreated()).as("Sunday 1 Nov, a paid day off").isEqualTo(1);
        assertThat(second.settled()).isFalse();
        assertThat(second.waiting()).isNotNull();
        assertThat(second.waiting().date()).isEqualTo(NOV_2);
        assertThat(second.waiting().reason()).isEqualTo(PayrollSweepResult.WaitingReason.ATTENDANCE_MISSING);
        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits).hasSize(7);
        assertThat(only(credits, NOV_1, "SALARY_DAY").attendanceId()).isNull();
        assertThat(credits).as("each credit is paid in its own work month: neither is closed (plan §18 AP-2)")
                .allSatisfy(c -> assertThat(c.payrollMonth()).isEqualTo(c.date().withDayOfMonth(1)));
        assertThat(fx.exitMarker(a.applicationId())).as("widened to the new end date, which has passed")
                .contains(new CreditTestFixture.ExitMarker("VACANCY_END_DATE", NOV_30));
        assertThat(credits).extracting(CreditRow::status).containsOnly("RELEASED");
        assertThat(credits).extracting(CreditRow::releaseKind).containsOnly("EXIT");
        assertThat(fx.payrollSettledAt(a.applicationId())).isNull();
    }

    /**
     * Scenario 7 (design 20.2, AI choice for PO review): a worker who never showed up on their first day and was ended
     * DAY1_NO_SHOW gets no credit at all, and the assignment is settled.
     */
    @Test
    void aDayOneNoShowGetsNoCreditAndIsSettled() {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"), OCT_1, OCT_31,
                false, null, null, false);
        fx.absent(a, OCT_1, "ABSENT_UNEXCUSED");
        assignmentEnding.endAssignment(a.vacancyId(), worker, AssignmentEndedReason.DAY1_NO_SHOW);
        fx.backdateAssignmentEnd(a.applicationId(), OCT_2, LocalTime.of(0, 30));    // ended by the next day's close-out

        SweepOutcome outcome = sweep.sweepOne(a.applicationId());

        assertThat(outcome.creditsCreated()).isZero();
        assertThat(outcome.daysProcessed()).isZero();
        assertThat(outcome.waiting()).isNull();
        assertThat(outcome.settled()).isTrue();
        assertThat(fx.credits(a.applicationId())).isEmpty();
        assertThat(fx.payrollSettledAt(a.applicationId())).isNotNull();
    }

    // ========================================================================================= the walls

    /**
     * Scenario 8: a 9,000 salary in a 31-day month pays 290.32 a day, below the 300 minimum wage, so each day is
     * topped up to it; a 50-a-day deduction then finds no room above the minimum-wage wall, so what reaches the wallet
     * before statutory (wages minus deductions) never drops below 300, and each cut deduction raises a
     * DEDUCTION_CAPPED anomaly on its credit.
     */
    @Test
    void aDeductionNeverTakesTheDayBelowTheMinimumWageAndEachCutIsFlagged() {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.SALARY, new BigDecimal("9000.00"), OCT_1, OCT_3,
                false, null, null, false);
        fx.recurringDeduction(a, new BigDecimal("50.00"));
        fx.presentEveryWorkingDay(a, OCT_1, OCT_3);    // Thursday to Saturday

        SweepOutcome outcome = sweep.sweepOne(a.applicationId());

        assertThat(outcome.creditsCreated()).isEqualTo(3);
        assertThat(outcome.settled()).isTrue();
        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits).hasSize(3).allSatisfy(c -> {
            assertThat(c.minWageTopUp()).as("minimum-wage top-up on %s", c.date()).isPositive();
            BigDecimal wagesAfterDeductions = c.gross().subtract(c.fund()).subtract(c.deductions());
            assertThat(money(wagesAfterDeductions)).as("wages after deductions on %s", c.date())
                    .isGreaterThanOrEqualTo(MIN_DAILY_WAGE);
            assertThat(c.deductions()).as("deduction taken on %s", c.date()).isLessThan(new BigDecimal("50.00"));
        });
        assertThat(fx.creditAnomalyCount(worker, "DEDUCTION_CAPPED")).as("one per worked day").isEqualTo(3);
    }

    /**
     * Scenario 9 (design 20.5): an Earned Leave day (ABSENT_EXCUSED, the leave confirmed EL-covered) gets no credit in
     * step 1f - EL days are paid from the EL fund in Phase 2 - even on a Salary vacancy, which pays every other
     * employed day.
     */
    @Test
    void anEarnedLeaveDayGetsNoCredit() {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.SALARY, new BigDecimal("20000.00"), OCT_1, OCT_3,
                false, null, null, false);
        fx.present(a, OCT_1, NINE_AM, SIX_PM, null);
        fx.elLeaveDay(a, OCT_2);
        fx.present(a, OCT_3, NINE_AM, SIX_PM, null);

        SweepOutcome outcome = sweep.sweepOne(a.applicationId());

        assertThat(outcome.creditsCreated()).isEqualTo(2);
        assertThat(outcome.settled()).isTrue();
        assertThat(fx.credits(a.applicationId())).extracting(CreditRow::date).containsExactly(OCT_1, OCT_3);
    }

    // ================================================================================== step 1f review fixes

    /**
     * A soft-deleted worker is still owed the days worked before the deletion: the payroll profile is read past the
     * worker's soft-delete filter, so the sweep credits those days instead of failing on "Worker not found".
     */
    @Test
    void aSoftDeletedWorkersWorkedDaysAreStillCredited() {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"), OCT_1, OCT_31,
                false, null, null, false);
        fx.present(a, OCT_1, NINE_AM, SIX_PM, null);
        fx.present(a, OCT_2, NINE_AM, SIX_PM, null);
        jdbc.update("UPDATE worker SET deleted_at = now() WHERE id = ?", worker);

        SweepOutcome outcome = sweep.sweepOne(a.applicationId());

        assertThat(outcome.creditsCreated()).isEqualTo(2);
        assertThat(fx.credits(a.applicationId())).extracting(CreditRow::date).containsExactly(OCT_1, OCT_2);
        assertThat(outcome.waiting()).as("still active: waits at the next missing day").isNotNull();
        assertThat(outcome.waiting().date()).isEqualTo(OCT_3);
    }

    /**
     * A working day missed before later check-ins is closed out (ABSENT_UNEXCUSED) although newer rows exist, and the
     * walk then goes past it: before the fix the close-out only looked after the newest row, so the walk waited at the
     * missed day for ever.
     */
    @Test
    void aMissedDayBeforeLaterCheckInsIsClosedOutAndTheWalkGoesPastIt() {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"), OCT_1, OCT_31,
                false, null, null, false);
        LocalDate tuesday = LocalDate.of(2026, 10, 6);
        fx.presentEveryWorkingDay(a, OCT_1, OCT_5);
        fx.presentEveryWorkingDay(a, tuesday.plusDays(1), OCT_31); // no row on Tue 6 Oct

        assertThat(attendanceService.closeOutMissedDays(a.applicationId())).as("only Tue 6 Oct").isEqualTo(1);
        SweepOutcome outcome = sweep.sweepOne(a.applicationId());

        assertThat(jdbc.queryForObject("SELECT status FROM attendance WHERE vacancy_application_id = ? "
                + "AND attendance_date = ?", String.class, a.applicationId(), tuesday)).isEqualTo("ABSENT_UNEXCUSED");
        assertThat(outcome.waiting()).isNull();
        assertThat(outcome.settled()).isTrue();
        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits).as("27 working days in October less the missed one").hasSize(26);
        assertThat(credits).extracting(CreditRow::date).doesNotContain(tuesday);
        assertThat(attendanceService.closeOutMissedDays(a.applicationId())).as("nothing left to close out").isZero();
    }

    /**
     * A Salary vacancy that starts on a week-off: the Sunday waits for day 1 (FIRST_DAY_PENDING) while the worker has
     * no attendance, and is paid once the worker comes on Monday.
     */
    @Test
    void aSalaryVacancyStartingOnAWeekOffWaitsForDayOneThenPaysTheWeekOff() {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.SALARY, new BigDecimal("20000.00"), OCT_4, OCT_31,
                false, null, null, false);

        SweepOutcome first = sweep.sweepOne(a.applicationId());

        assertThat(first.waiting()).isNotNull();
        assertThat(first.waiting().date()).isEqualTo(OCT_4);
        assertThat(first.waiting().reason()).isEqualTo(PayrollSweepResult.WaitingReason.FIRST_DAY_PENDING);
        assertThat(fx.credits(a.applicationId())).isEmpty();

        fx.present(a, OCT_5, NINE_AM, SIX_PM, null);
        SweepOutcome second = sweep.sweepOne(a.applicationId());

        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits).extracting(CreditRow::date).containsExactly(OCT_4, OCT_5);
        assertThat(credits).extracting(CreditRow::type).containsOnly("SALARY_DAY");
        assertThat(credits.get(0).attendanceId()).as("the Sunday is a paid day off").isNull();
        assertThat(second.waiting()).isNotNull();
        assertThat(second.waiting().date()).isEqualTo(LocalDate.of(2026, 10, 6));
        assertThat(second.waiting().reason()).isEqualTo(PayrollSweepResult.WaitingReason.ATTENDANCE_MISSING);
    }

    // ============================================================================== decisions (step 1h-2)

    /**
     * Scenario 10 (step 1h-2, plan §18 AL-2, AJ-14, AN-3): a day's decisions are rows of their own, and only the
     * current ones count. Approved overtime pays the minutes approved (60 of the 120 recorded; an older decision for
     * all 120 was replaced); rejected overtime pays none; a rejected normal day is still paid; a worked Sunday whose
     * week-off pay was rejected is paid its hours but earns no Week-off Work; and a decision still waiting holds its
     * day (reported; the settled mark stops before it, plan §18 AP-5) until it is decided.
     */
    @Test
    void decisionsDecideWhatADayPays_andAWaitingOneHoldsTheDayUntilItIsDecided() {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"), OCT_1, OCT_31,
                true, null, null, false);
        // 1 Oct: out at 20:00 with 120 overtime minutes. All 120 were approved, then that decision was replaced by one
        // approving 60.
        UUID oct1 = fx.present(a, OCT_1, NINE_AM, LocalTime.of(20, 0), 120);
        fx.supersede(fx.overtimeDecision(oct1, 120, 120));
        fx.overtimeDecision(oct1, 120, 60);
        // 2 Oct: out at 19:00 with 60 overtime minutes, rejected.
        UUID oct2 = fx.present(a, OCT_2, NINE_AM, LocalTime.of(19, 0), 60);
        fx.overtimeDecision(oct2, 60, null);
        // 3 Oct: the normal day was rejected (the company's normal-day mode is Manual).
        UUID oct3 = fx.present(a, OCT_3, NINE_AM, SIX_PM, null);
        fx.decidedDecision(oct3, "NORMAL_DAY", false);
        // 4 Oct, the Sunday week-off: worked, but its week-off pay was rejected.
        UUID oct4 = fx.present(a, OCT_4, NINE_AM, SIX_PM, null);
        fx.decidedDecision(oct4, "WEEK_OFF_WORK", false);
        // 5 Oct: the normal day still waits for its decision.
        UUID oct5 = fx.present(a, OCT_5, NINE_AM, SIX_PM, null);
        UUID waitingDecision = fx.pendingDecision(oct5, "NORMAL_DAY");

        SweepOutcome first = sweep.sweepOne(a.applicationId());

        assertThat(first.creditsCreated()).isEqualTo(5);
        assertThat(first.daysProcessed()).as("1 to 4 Oct").isEqualTo(4);
        assertThat(first.settled()).isFalse();
        assertThat(first.waiting()).isNotNull();
        assertThat(first.waiting().date()).isEqualTo(OCT_5);
        assertThat(first.waiting().reason()).isEqualTo(PayrollSweepResult.WaitingReason.APPROVAL_PENDING);
        assertThat(settledThrough(a.applicationId())).as("the settled mark stops before the waiting day")
                .isEqualTo(OCT_4);

        List<CreditRow> credits = fx.credits(a.applicationId());
        Map<LocalDate, List<String>> typesByDay = credits.stream().collect(Collectors.groupingBy(CreditRow::date,
                TreeMap::new, Collectors.mapping(CreditRow::type, Collectors.toList())));
        assertThat(typesByDay).containsOnlyKeys(OCT_1, OCT_2, OCT_3, OCT_4);
        assertThat(typesByDay.get(OCT_1)).containsExactlyInAnyOrder("DAY", "OVERTIME");
        assertThat(typesByDay.get(OCT_2)).as("rejected overtime is not paid").containsExactly("DAY");
        assertThat(typesByDay.get(OCT_3)).as("a rejected normal day is still paid").containsExactly("DAY");
        assertThat(typesByDay.get(OCT_4)).as("a rejected week-off pays its hours, not its Week-off Work")
                .containsExactly("DAY");

        CreditRow overtime = only(credits, OCT_1, "OVERTIME");
        assertThat(overtime.attendanceId()).isEqualTo(oct1);
        assertThat(overtime.overtimeMinutes()).as("the current decision's minutes").isEqualTo(60);
        // Preview = payroll for the approved hour.
        assertSameMoney(LineSums.ofCredits(List.of(overtime)),
                LineSums.of(fx.preview(a, CreditKind.OVERTIME, OCT_1, PAID_HOURS, 1, BigDecimal.ONE)));
        assertThat(money(fx.insidePayRateOf(only(credits, OCT_3, "DAY").id()))).isEqualByComparingTo("1000.00");
        assertThat(money(fx.insidePayRateOf(only(credits, OCT_4, "DAY").id()))).isEqualByComparingTo("1000.00");

        fx.approve(waitingDecision);

        SweepOutcome second = sweep.sweepOne(a.applicationId());

        assertThat(second.creditsCreated()).as("5 Oct, now decided").isEqualTo(1);
        assertThat(only(fx.credits(a.applicationId()), OCT_5, "DAY").attendanceId()).isEqualTo(oct5);
        assertThat(second.waiting()).isNotNull();
        assertThat(second.waiting().date()).isEqualTo(LocalDate.of(2026, 10, 6));
        assertThat(second.waiting().reason()).isEqualTo(PayrollSweepResult.WaitingReason.ATTENDANCE_MISSING);
        assertThat(settledThrough(a.applicationId())).as("decided and credited: the mark moves on to it")
                .isEqualTo(OCT_5);
    }

    // ================================================================================ retry now (step 1h-3)

    /**
     * Plan §18 AP-8 and AP-5: a day still waiting doesn't stop the walk. The final days after it are credited in the
     * same sweep, a working day with no attendance further on is passed the same way, and the first waiting day is
     * reported; the settled mark stops before it. Once both days are settled, the next sweep resumes on the day after
     * the mark: it credits just those two, hands the two credited already to payroll again (which makes nothing), and
     * moves the mark up to the day before the next missing day.
     */
    @Test
    void aWaitingDayDoesNotStopTheWalk_theFinalDaysAfterItAreCredited_andTheMarkStopsBeforeIt() {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"), OCT_1, OCT_31,
                false, null, null, false);
        fx.present(a, OCT_1, NINE_AM, SIX_PM, null);
        // 2 Oct: the normal day still waits for its decision.
        UUID waitingDecision = fx.pendingDecision(fx.present(a, OCT_2, NINE_AM, SIX_PM, null), "NORMAL_DAY");
        fx.present(a, OCT_3, NINE_AM, SIX_PM, null);
        // 4 Oct is the Sunday week-off; 5 Oct, a working day, has no attendance row yet.
        fx.present(a, OCT_6, NINE_AM, SIX_PM, null);

        SweepOutcome first = sweep.sweepOne(a.applicationId());

        assertThat(first.creditsCreated()).as("1, 3 and 6 Oct").isEqualTo(3);
        assertThat(first.daysProcessed()).isEqualTo(3);
        assertThat(first.settled()).isFalse();
        assertThat(first.waiting()).isNotNull();
        assertThat(first.waiting().date()).as("the first day still waiting").isEqualTo(OCT_2);
        assertThat(first.waiting().reason()).isEqualTo(PayrollSweepResult.WaitingReason.APPROVAL_PENDING);
        assertThat(fx.credits(a.applicationId())).extracting(CreditRow::date).containsExactly(OCT_1, OCT_3, OCT_6);
        assertThat(settledThrough(a.applicationId())).as("the settled mark stops before the waiting day")
                .isEqualTo(OCT_1);

        fx.approve(waitingDecision);
        fx.present(a, OCT_5, NINE_AM, SIX_PM, null);

        SweepOutcome second = sweep.sweepOne(a.applicationId());

        assertThat(second.creditsCreated()).as("2 and 5 Oct; 3 and 6 Oct have their credits").isEqualTo(2);
        assertThat(second.daysProcessed()).as("2, 3, 5 and 6 Oct, from the day after the mark").isEqualTo(4);
        assertThat(second.waiting()).isNotNull();
        assertThat(second.waiting().date()).isEqualTo(OCT_7);
        assertThat(second.waiting().reason()).isEqualTo(PayrollSweepResult.WaitingReason.ATTENDANCE_MISSING);
        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits).extracting(CreditRow::date).containsExactly(OCT_1, OCT_2, OCT_3, OCT_5, OCT_6);
        assertThat(credits).extracting(CreditRow::type).containsOnly("DAY");
        assertThat(credits).extracting(CreditRow::status).containsOnly("RELEASED");
        assertThat(settledThrough(a.applicationId())).as("every day before 7 Oct is settled").isEqualTo(OCT_6);
    }

    // ============================================================================================= helpers

    /**
     * The assignment's settled mark (plan §18 AP-5): the last day of the unbroken run of settled days the walk has
     * passed; {@code null} while it has none.
     */
    private LocalDate settledThrough(UUID applicationId) {
        return jdbc.queryForList("SELECT settled_through FROM attendance_pay_progress WHERE vacancy_application_id = ?",
                LocalDate.class, applicationId).stream().findFirst().orElse(null);
    }

    /** The one credit of {@code type} on {@code date}. */
    private static CreditRow only(List<CreditRow> credits, LocalDate date, String type) {
        List<CreditRow> found = credits.stream().filter(c -> c.date().equals(date) && c.type().equals(type)).toList();
        assertThat(found).as("one %s credit on %s", type, date).hasSize(1);
        return found.get(0);
    }

    /**
     * Saved credits and the engine's preview are the same money: each of the four totals, rounded to 2 decimals, with
     * one paisa of slack (every credit is rounded to 6 decimals on its own, so a sum of many can land on the other side
     * of a half-paisa).
     */
    private static void assertSameMoney(LineSums credits, LineSums preview) {
        assertThat(money(preview.gross())).as("the preview pays something").isPositive();
        assertThat(money(credits.gross())).as("gross").isCloseTo(money(preview.gross()), within(CENT));
        assertThat(money(credits.fund())).as("sent to funds").isCloseTo(money(preview.fund()), within(CENT));
        assertThat(money(credits.workerStatutory())).as("worker statutory")
                .isCloseTo(money(preview.workerStatutory()), within(CENT));
        assertThat(money(credits.companyStatutory())).as("company statutory")
                .isCloseTo(money(preview.companyStatutory()), within(CENT));
    }
}
