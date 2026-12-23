package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.EarningCalendarRowView;
import in.anytimework.atwbackend.payroll.application.EcrEsicRowView;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseView;
import in.anytimework.atwbackend.payroll.application.PayrollReportService;
import in.anytimework.atwbackend.payroll.application.PayslipView;
import in.anytimework.atwbackend.payroll.application.SalarySheetRowView;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.LUNCH_MINUTES;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.instant;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.money;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Late credits on the real database (payroll redesign step 1h-3, plan §18 AP-2 and AP-7, built on AJ-17 and AL-9).
 * Every credit keeps its work date ({@code credit_date}) and counts in a payroll month ({@code payroll_month}): the
 * work month, unless the company had already fully closed it when the credit was made (or released from HELD); then
 * the first later month that isn't fully closed.
 *
 * <ul>
 *   <li>While a month's earnings are closed (between the 1st and the billing day) a credit for one of its days still
 *       counts in it and starts EARNINGS_CLOSED with the month's close; the full close then takes it along.</li>
 *   <li>After the full close, a credit for one of its days counts in the next month that isn't fully closed, OPEN,
 *       past every later month that is fully closed too.</li>
 *   <li>An unpaid trial's HELD credit released after its work month was fully closed moves the same way (OPEN, or
 *       EARNINGS_CLOSED with the month's close), and only then adds to a running total: the month it moved into.</li>
 *   <li>The pay slip, salary sheet and ECR / ESIC file read the payroll month, so a fully closed month's outputs don't
 *       change; the earning calendar stays by work date and shows each credit's payroll month.</li>
 *   <li>The running totals (the Employee PF wage ceiling) are the payroll month's: a late day of a month whose ceiling
 *       is used up is capped against, and added to, the month it is paid in.</li>
 *   <li>A day credited OPEN once an unpaid trial is passed, while the trial's earlier days are still HELD in its
 *       payroll month, is capped against them too, so their release still fits under the ceiling.</li>
 *   <li>A month that hasn't ended can't be closed: 422 with the exact message, and nothing is saved.</li>
 * </ul>
 *
 * <p><b>How.</b> Like the other payroll credit integration tests, the data comes from {@link CreditTestFixture}
 * (October 2026; every test that closes a month closes it for a company of its own). Each day is handed to payroll
 * directly with {@link PayrollCreditIngestionService#ingestDay}, as attendance hands over a day that became final; the
 * attendance rows are inserted with SQL, so no attendance service runs and no day-final event is published (plan §18
 * AP-4): there is no background crediting to wait for. The month closes go through the real
 * {@link PayrollMonthCloseService}; October and November 2026 have ended on any day the suite runs. The tests commit
 * (each credit and each close is its own transaction) and {@link CreditTestFixture#cleanUp()} deletes every row a test
 * made, its companies' month closes included.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LateCreditIntegrationTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final LocalDate OCT_2 = LocalDate.of(2026, 10, 2);
    private static final LocalDate OCT_3 = LocalDate.of(2026, 10, 3);
    /** A Monday. */
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    /** A Tuesday: 1 to 20 Oct is 17 working days and 3 Sundays. */
    private static final LocalDate OCT_20 = LocalDate.of(2026, 10, 20);
    /** A Wednesday. */
    private static final LocalDate OCT_21 = LocalDate.of(2026, 10, 21);
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    private static final LocalDate DEC_1 = LocalDate.of(2026, 12, 1);
    private static final LocalTime ELEVEN_AM = LocalTime.of(11, 0);
    private static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollMonthCloseService monthCloses;
    @Autowired
    private PayrollReportService reports;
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

    // ===================================================================================== which payroll month

    /**
     * AP-2 step by step on a Daily assignment. 1 Oct, credited in time, is OPEN in October. Once October's earnings are
     * closed, 2 Oct still counts in October but starts EARNINGS_CLOSED with October's close, and the full close moves
     * both on. 3 Oct, credited after the full close, counts in November (OPEN); with November fully closed too, 5 Oct
     * counts in December. No fully closed month keeps an OPEN or EARNINGS_CLOSED credit.
     */
    @Test
    void aLateDayCountsInItsMonthUntilTheFullClose_andThenInTheNextMonthThatIsNotFullyClosed() {
        Company company = fx.newCompany();
        Assignment a = fx.assign(fx.newWorker(), company, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false, null,
                null, false);

        CreditRow oct1 = creditWorkedDay(a, OCT_1);
        assertThat(oct1.payrollMonth()).isEqualTo(OCT_1);
        assertThat(oct1.status()).isEqualTo("OPEN");

        PayrollMonthCloseView earningsClosed = monthCloses.closeEarnings(company.id(), OCTOBER);
        assertThat(earningsClosed.creditsAdvanced()).as("1 Oct").isEqualTo(1);

        CreditRow oct2 = creditWorkedDay(a, OCT_2);
        assertThat(oct2.payrollMonth()).as("a month whose earnings are closed still takes credits")
                .isEqualTo(OCT_1);
        assertThat(oct2.status()).isEqualTo("EARNINGS_CLOSED");
        assertThat(closeIdOf(oct2.id())).as("with the month's close").isEqualTo(earningsClosed.id());

        PayrollMonthCloseView fullyClosed = monthCloses.closeFully(company.id(), OCTOBER);
        assertThat(fullyClosed.creditsAdvanced()).as("1 and 2 Oct").isEqualTo(2);
        assertThat(fx.credits(a.applicationId())).extracting(CreditRow::status)
                .containsOnly("PENDING_WALLET_CREDIT");

        CreditRow oct3 = creditWorkedDay(a, OCT_3);
        assertThat(oct3.date()).as("the work date stays").isEqualTo(OCT_3);
        assertThat(oct3.payrollMonth()).as("the next month that isn't fully closed").isEqualTo(NOV_1);
        assertThat(oct3.status()).isEqualTo("OPEN");
        assertThat(closeIdOf(oct3.id())).isNull();

        closeFully(company, NOVEMBER);
        assertThat(creditOn(a, OCT_3).status()).as("closed with November, its payroll month")
                .isEqualTo("PENDING_WALLET_CREDIT");

        CreditRow oct5 = creditWorkedDay(a, OCT_5);
        assertThat(oct5.payrollMonth()).as("past both fully closed months").isEqualTo(DEC_1);
        assertThat(oct5.status()).isEqualTo("OPEN");

        assertThat(stillOpenIn(company.id(), OCT_1)).as("nothing left open in fully closed October").isZero();
        assertThat(stillOpenIn(company.id(), NOV_1)).as("nothing left open in fully closed November").isZero();
    }

    // ============================================================================================ the reports

    /**
     * AP-7 on the reports: 1 and 2 Oct are paid in October, which is then fully closed; 3 Oct is credited later and
     * paid in November. November's pay slip, salary sheet and ECR / ESIC file hold the late day (the pay slip line
     * keeps its work date and shows November as its payroll month); October's pay slip and salary sheet read exactly as
     * they did at the close. The earning calendar goes by work date: October lists all three days, the late one with
     * November as its payroll month; November lists none.
     */
    @Test
    void aLateCreditIsOnItsPayrollMonthsPaySlipSalarySheetAndEcr_andOnItsWorkDateInTheEarningCalendar() {
        Company company = fx.newCompany();
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, company, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false, null, null,
                false);
        CreditRow oct1 = creditWorkedDay(a, OCT_1);
        CreditRow oct2 = creditWorkedDay(a, OCT_2);
        closeFully(company, OCTOBER);
        PayslipView octoberSlipAtClose = reports.payslip(worker, OCTOBER);
        SalarySheetRowView octoberRowAtClose = onlyRow(reports.salarySheet(company.id(), OCTOBER), worker);

        CreditRow late = creditWorkedDay(a, OCT_3);
        assertThat(late.payrollMonth()).isEqualTo(NOV_1);

        // ---- Pay slip: by payroll month.
        PayslipView november = reports.payslip(worker, NOVEMBER);
        assertThat(november.lineItems()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(late.id());
            assertThat(item.creditDate()).as("the work date").isEqualTo(OCT_3);
            assertThat(item.payrollMonth()).isEqualTo(NOVEMBER);
            assertThat(item.status()).isEqualTo(PayrollCreditStatus.OPEN);
        });
        assertThat(november.totalGross()).isEqualByComparingTo(monthFigure(late.gross()));
        assertThat(november.totalNet()).isEqualByComparingTo(monthFigure(late.net()));

        PayslipView october = reports.payslip(worker, OCTOBER);
        assertThat(october.lineItems()).extracting(PayrollCreditView::creditDate).containsExactly(OCT_1, OCT_2);
        assertThat(october.lineItems()).extracting(PayrollCreditView::payrollMonth).containsOnly(OCTOBER);
        assertThat(october.totalGross()).as("a fully closed month's pay slip doesn't change")
                .isEqualByComparingTo(octoberSlipAtClose.totalGross())
                .isEqualByComparingTo(monthFigure(oct1.gross().add(oct2.gross())));
        assertThat(october.totalNet()).isEqualByComparingTo(octoberSlipAtClose.totalNet());

        // ---- Salary sheet: by payroll month.
        SalarySheetRowView novemberRow = onlyRow(reports.salarySheet(company.id(), NOVEMBER), worker);
        assertThat(novemberRow.creditDaysCount()).as("the late October day").isEqualTo(1);
        assertThat(novemberRow.totalGross()).isEqualByComparingTo(monthFigure(late.gross()));
        assertThat(novemberRow.totalNet()).isEqualByComparingTo(monthFigure(late.net()));
        SalarySheetRowView octoberRow = onlyRow(reports.salarySheet(company.id(), OCTOBER), worker);
        assertThat(octoberRow.creditDaysCount()).isEqualTo(2);
        assertThat(octoberRow.totalGross()).as("a fully closed month's salary sheet doesn't change")
                .isEqualByComparingTo(octoberRowAtClose.totalGross());
        assertThat(octoberRow.totalNet()).isEqualByComparingTo(octoberRowAtClose.totalNet());

        // ---- ECR / ESIC file: by payroll month (a Daily day pays Employee PF).
        assertThat(reports.ecrEsicFile(company.id(), NOVEMBER)).extracting(EcrEsicRowView::workerId)
                .as("November's file comes from the late day").containsExactly(worker);

        // ---- Earning calendar: by work date, each row showing its payroll month.
        List<EarningCalendarRowView> calendar = reports.earningCalendar(worker, OCTOBER);
        assertThat(calendar).extracting(EarningCalendarRowView::creditDate).containsExactly(OCT_1, OCT_2, OCT_3);
        assertThat(calendar).extracting(EarningCalendarRowView::payrollMonth)
                .containsExactly(OCTOBER, OCTOBER, NOVEMBER);
        assertThat(calendar).extracting(EarningCalendarRowView::status).containsExactly(
                PayrollCreditStatus.PENDING_WALLET_CREDIT, PayrollCreditStatus.PENDING_WALLET_CREDIT,
                PayrollCreditStatus.OPEN);
        assertThat(reports.earningCalendar(worker, NOVEMBER)).as("no day was worked in November").isEmpty();
    }

    // ===================================================================================== the running totals

    /**
     * AL-9 through a late credit: twenty days of a ₹60,000 salary use up October's Employee PF ceiling (₹15,000 x 12% =
     * ₹1,800). October is then fully closed and 21 Oct is credited: it counts in November, so it is capped against
     * November's running total (empty) and takes its Employee PF in full - exactly what 1 Oct took, the month's first
     * day - and adds it to November's total. October's total stays at the ceiling.
     */
    @Test
    void aLateCreditIsCappedAgainstAndAddedToItsPayrollMonthsRunningTotal() {
        Company company = fx.newCompany();
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, company, VacancyType.SALARY, new BigDecimal("60000.00"), OCT_1, OCT_31,
                false, null, null, false);
        for (LocalDate date = OCT_1; !date.isAfter(OCT_20); date = date.plusDays(1)) {
            creditSalaryDay(a, date);
        }
        List<BigDecimal> ceilings = fx.monthlyCeilingAmounts(worker);
        assertThat(ceilings).as("one capped statutory row (Employee PF), one rate").hasSize(1);
        BigDecimal ceiling = money(ceilings.get(0));
        assertThat(money(fx.runningTotalAmount(worker, OCT_1))).as("October's ceiling is used up")
                .isEqualByComparingTo(ceiling);
        int cutInOctober = fx.cappedLineCount(worker);
        assertThat(cutInOctober).as("the ceiling cut October's later days").isPositive();
        BigDecimal firstDaysPf = cappedStatutoryOf(creditOn(a, OCT_1).id());
        assertThat(firstDaysPf).as("the month's first day took its Employee PF in full").isPositive();

        closeFully(company, OCTOBER);
        CreditRow late = creditSalaryDay(a, OCT_21);

        assertThat(late.payrollMonth()).isEqualTo(NOV_1);
        BigDecimal latePf = cappedStatutoryOf(late.id());
        assertThat(latePf).as("capped against November's empty total, not October's full one")
                .isEqualByComparingTo(firstDaysPf);
        assertThat(fx.cappedLineCount(worker)).as("no line of the late day was cut").isEqualTo(cutInOctober);
        assertThat(money(fx.runningTotalAmount(worker, NOV_1))).as("added to November's running total")
                .isEqualByComparingTo(money(latePf));
        assertThat(money(fx.runningTotalAmount(worker, OCT_1))).as("October's stays as it was closed")
                .isEqualByComparingTo(ceiling);
    }

    // ======================================================================================== a released trial

    /**
     * AP-2 for a release (plan §18 N, AI-14): 1 Oct, 2 hours of a 4-hour unpaid trial, is saved HELD in October and is
     * left HELD by October's close (both steps). Released after the full close, it moves into November - the first
     * month from its own that isn't fully closed - OPEN, and only then adds its Employee PF to a running total:
     * November's.
     */
    @Test
    void aHeldTrialCreditReleasedAfterItsWorkMonthWasFullyClosedIsPaidInTheNextOpenMonth() {
        Company company = fx.newCompany();
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, company, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false, null, 4,
                false);
        CreditRow held = creditUnpaidTrialDay(a, OCT_1, ELEVEN_AM);
        assertThat(held.status()).isEqualTo("HELD");
        assertThat(held.trial()).isTrue();
        assertThat(held.payrollMonth()).as("provisionally its work month").isEqualTo(OCT_1);

        assertThat(monthCloses.closeEarnings(company.id(), OCTOBER).creditsAdvanced()).isZero();
        assertThat(monthCloses.closeFully(company.id(), OCTOBER).creditsAdvanced())
                .as("a HELD credit is not closed with its month").isZero();
        assertThat(creditOn(a, OCT_1).status()).isEqualTo("HELD");

        ingestion.releaseHeldCredits(a.applicationId());

        CreditRow released = creditOn(a, OCT_1);
        assertThat(released.id()).isEqualTo(held.id());
        assertThat(released.status()).isEqualTo("OPEN");
        assertThat(released.payrollMonth()).as("the first month after fully closed October").isEqualTo(NOV_1);
        assertThat(closeIdOf(released.id())).isNull();
        BigDecimal employeePf = cappedStatutoryOf(released.id());
        assertThat(employeePf).as("the trial day's Employee PF").isPositive();
        assertThat(money(fx.runningTotalAmount(worker, NOV_1))).as("added to November's running total on release")
                .isEqualByComparingTo(money(employeePf));
        assertThat(fx.runningTotalAmount(worker, OCT_1)).as("never added to October's")
                .isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(reports.payslip(worker, NOVEMBER).lineItems()).extracting(PayrollCreditView::id)
                .as("on November's pay slip").containsExactly(released.id());
    }

    /**
     * The same release while November's earnings are closed: it counts in November and starts EARNINGS_CLOSED with
     * November's close, and November's full close then takes it along.
     */
    @Test
    void aHeldCreditReleasedWhileTheNextMonthsEarningsAreClosedStartsEarningsClosedThere() {
        Company company = fx.newCompany();
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, company, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false, null, 4,
                false);
        CreditRow held = creditUnpaidTrialDay(a, OCT_1, ELEVEN_AM);
        assertThat(held.status()).isEqualTo("HELD");
        closeFully(company, OCTOBER);
        UUID novemberClose = monthCloses.closeEarnings(company.id(), NOVEMBER).id();

        ingestion.releaseHeldCredits(a.applicationId());

        CreditRow released = creditOn(a, OCT_1);
        assertThat(released.payrollMonth()).isEqualTo(NOV_1);
        assertThat(released.status()).isEqualTo("EARNINGS_CLOSED");
        assertThat(closeIdOf(released.id())).as("with November's close").isEqualTo(novemberClose);
        assertThat(money(fx.runningTotalAmount(worker, NOV_1))).isEqualByComparingTo(
                money(cappedStatutoryOf(released.id())));

        assertThat(monthCloses.closeFully(company.id(), NOVEMBER).creditsAdvanced()).isEqualTo(1);
        assertThat(creditOn(a, OCT_1).status()).isEqualTo("PENDING_WALLET_CREDIT");
        assertThat(stillOpenIn(company.id(), NOV_1)).isZero();
    }

    /**
     * Review MONTH-1 (plan §18 AI-14, AP-2): a day credited OPEN once an unpaid trial is passed, while an earlier day
     * of the trial is still HELD in its payroll month (a racing day-final event whose context was read before the pass
     * can save one just before it), is capped against that held day too, so the release that follows still fits under
     * the Employee PF ceiling (₹15,000 x 12% = ₹1,800 a month). One worker at two companies: five ₹5,900 days at A
     * (no trial; 12% of a ₹2,950 Basic = ₹354 each) take ₹1,770 of October's ceiling and leave ₹30, less than a full
     * ₹1,000 day's ₹60 at B (a 4-hour unpaid trial). B's 20 Oct (2 hours of the trial) is saved HELD and takes its
     * ₹13.33 in full; 21 Oct, a full day, passes the trial and is credited OPEN before 20 Oct is released, so it takes
     * only what is left with the held day counted (₹16.67), and the release brings October to exactly ₹1,800. Before
     * the fix 21 Oct took the whole ₹30, as if nothing were held, and the release pushed October to ₹1,813.33.
     */
    @Test
    void aDayOfATrialPassedBeforeItsHeldDaysAreReleased_staysUnderThePfCeilingAfterTheRelease() {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.newCompany(), VacancyType.DAILY, new BigDecimal("5900.00"), OCT_1, OCT_31,
                false, null, null, false);
        Assignment b = fx.assign(worker, fx.newCompany(), VacancyType.DAILY, DAILY_RATE, OCT_20, OCT_31, false, null,
                4, false);
        for (LocalDate date = OCT_5; date.isBefore(OCT_5.plusDays(5)); date = date.plusDays(1)) {
            creditWorkedDay(a, date);    // Monday 5 to Friday 9 Oct
        }
        List<BigDecimal> ceilings = fx.monthlyCeilingAmounts(worker);
        assertThat(ceilings).as("one capped statutory row (Employee PF), one rate").hasSize(1);
        BigDecimal ceiling = ceilings.get(0);
        BigDecimal taken = fx.runningTotalAmount(worker, OCT_1);
        BigDecimal headroom = ceiling.subtract(taken);
        assertThat(headroom).as("A's days leave October's Employee PF below the ceiling").isPositive();
        assertThat(fx.cappedLineCount(worker)).as("none of A's days was cut").isZero();

        CreditRow held = creditUnpaidTrialDay(b, OCT_20, ELEVEN_AM);
        assertThat(held.status()).isEqualTo("HELD");
        BigDecimal heldPf = cappedStatutoryOf(held.id());
        assertThat(heldPf).as("the held part day takes its Employee PF in full").isPositive().isLessThan(headroom);
        assertThat(fx.runningTotalAmount(worker, OCT_1)).as("a HELD credit adds nothing yet")
                .isEqualByComparingTo(taken);

        CreditRow passed = creditDayOfAPassedTrial(b, OCT_21);
        assertThat(passed.status()).isEqualTo("OPEN");
        assertThat(creditOn(b, OCT_20).status()).as("20 Oct is not released yet").isEqualTo("HELD");
        assertThat(uncappedStatutoryOf(passed.id())).as("the headroom is less than a full day's Employee PF at B")
                .isGreaterThan(headroom);
        BigDecimal passedPf = cappedStatutoryOf(passed.id());
        assertThat(passedPf).as("capped against the trial's held day too")
                .isEqualByComparingTo(headroom.subtract(heldPf).max(BigDecimal.ZERO));
        assertThat(fx.cappedLineCount(worker)).as("the ceiling cut only 21 Oct's line").isEqualTo(1);
        assertThat(fx.runningTotalAmount(worker, OCT_1)).as("the held day still adds nothing")
                .isEqualByComparingTo(taken.add(passedPf));

        ingestion.releaseHeldCredits(b.applicationId());

        assertThat(fx.credits(b.applicationId())).as("released into October, the month it was held in").hasSize(2)
                .allSatisfy(c -> {
                    assertThat(c.status()).isEqualTo("OPEN");
                    assertThat(c.payrollMonth()).isEqualTo(OCT_1);
                });
        BigDecimal octoberPf = fx.runningTotalAmount(worker, OCT_1);
        assertThat(money(octoberPf)).as("never more than the ceiling").isLessThanOrEqualTo(money(ceiling));
        assertThat(octoberPf).as("exactly the Employee PF lines of the worker's payable October credits")
                .isEqualByComparingTo(fx.cappedStatutoryTotal(worker, OCT_1, OCT_31));
        assertThat(octoberPf).as("the headroom is used to the paisa, not lost").isEqualByComparingTo(ceiling);
    }

    // ====================================================================================== the month close

    /**
     * AP-7: a month that hasn't ended can't be closed, in either step - 422 with the message naming the first day its
     * earnings can be closed - and no close row is made. December 2099 hasn't ended on any day the suite runs (the
     * current month could end between the test reading the clock and the service reading it); its message crosses into
     * the next year. An unknown company is still a 404 first.
     */
    @Test
    void closingAMonthThatHasNotEndedIsRefusedWithTheExactMessage_andSavesNothing() {
        Company company = fx.newCompany();
        YearMonth notEnded = YearMonth.of(2099, 12);
        String message = "December 2099 hasn't ended yet, so it can't be closed. Its earnings can be closed from "
                + "1 Jan 2100.";

        assertThatThrownBy(() -> monthCloses.closeEarnings(company.id(), notEnded))
                .isInstanceOfSatisfying(BusinessRuleException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT))
                .hasMessage(message);
        assertThatThrownBy(() -> monthCloses.closeFully(company.id(), notEnded))
                .isInstanceOfSatisfying(BusinessRuleException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT))
                .hasMessage(message);
        assertThat(closeRows(company.id(), notEnded)).as("nothing saved").isZero();

        assertThatThrownBy(() -> monthCloses.closeEarnings(UUID.randomUUID(), notEnded))
                .as("an unknown company is still a 404 first").isInstanceOf(ResourceNotFoundException.class);
    }

    // ============================================================================================= helpers

    /** Closes the company's month in both steps, as billing does: its earnings, then fully. */
    private void closeFully(Company company, YearMonth month) {
        monthCloses.closeEarnings(company.id(), month);
        assertThat(monthCloses.closeFully(company.id(), month).state()).isEqualTo(PayrollMonthCloseState.FULLY_CLOSED);
    }

    /**
     * A full 09:00-18:00 day on {@code date}, handed to payroll the way attendance hands over a day that became final;
     * returns the day's one credit (DAY, or SALARY_DAY on a Salary assignment).
     */
    private CreditRow creditWorkedDay(Assignment a, LocalDate date) {
        UUID attendanceId = fx.present(a, date, SHIFT_START, SHIFT_END, null);
        assertThat(ingestion.ingestDay(fx.workedDay(a, date, attendanceId, SHIFT_START, SHIFT_END)))
                .as("credits made for %s", date).isEqualTo(1);
        return creditOn(a, date);
    }

    /**
     * A Salary assignment's day as the payroll walk hands it over: a full worked day, or on a Sunday a paid day off.
     */
    private CreditRow creditSalaryDay(Assignment a, LocalDate date) {
        if (date.getDayOfWeek() != DayOfWeek.SUNDAY) {
            return creditWorkedDay(a, date);
        }
        assertThat(ingestion.ingestDay(request(a, PayrollIngestionRequest.Trial.NONE,
                PayrollIngestionRequest.Day.paidDayOff(date)))).as("credits made for %s", date).isEqualTo(1);
        return creditOn(a, date);
    }

    /**
     * 09:00 to {@code checkOut} on {@code date}, inside an unpaid trial the worker hasn't passed yet, handed to
     * payroll: its credit is saved HELD.
     */
    private CreditRow creditUnpaidTrialDay(Assignment a, LocalDate date, LocalTime checkOut) {
        UUID attendanceId = fx.present(a, date, SHIFT_START, checkOut, null);
        int minutesInShift = (int) Duration.between(SHIFT_START, checkOut).toMinutes();
        PayrollIngestionRequest.Day day = new PayrollIngestionRequest.Day(date, PayrollIngestionRequest.DayKind.WORKED,
                false, attendanceId, instant(date, SHIFT_START), instant(date, checkOut), null, null, minutesInShift,
                false);
        assertThat(ingestion.ingestDay(request(a, new PayrollIngestionRequest.Trial(true, false, false), day)))
                .as("credits made for %s", date).isEqualTo(1);
        return creditOn(a, date);
    }

    /**
     * A full 09:00-18:00 day on {@code date} of an unpaid trial the worker has passed by now, handed to payroll before
     * the trial's held credits are released: its credit is saved OPEN. It is labelled outside the trial window, as
     * attendance labels any day after the first of a 4-hour trial on 8 paid hours a day (a one-day window).
     */
    private CreditRow creditDayOfAPassedTrial(Assignment a, LocalDate date) {
        UUID attendanceId = fx.present(a, date, SHIFT_START, SHIFT_END, null);
        PayrollIngestionRequest.Day day = fx.workedDay(a, date, attendanceId, SHIFT_START, SHIFT_END).day();
        assertThat(ingestion.ingestDay(request(a, new PayrollIngestionRequest.Trial(false, false, true), day)))
                .as("credits made for %s", date).isEqualTo(1);
        return creditOn(a, date);
    }

    /** What attendance sends for one day of the assignment (no overtime: these vacancies don't allow it). */
    private static PayrollIngestionRequest request(Assignment a, PayrollIngestionRequest.Trial trial,
                                                   PayrollIngestionRequest.Day day) {
        return new PayrollIngestionRequest(a.applicationId(), a.vacancyId(), a.workerId(), a.companyId(),
                a.designationId(), a.companyAddressId(), a.payType(), a.payRate(),
                new PayrollIngestionRequest.Shift(SHIFT_START, SHIFT_END, LUNCH_MINUTES, false), false, trial, day);
    }

    /** The assignment's one credit on {@code date}, read back from the database. */
    private CreditRow creditOn(Assignment a, LocalDate date) {
        List<CreditRow> found = fx.credits(a.applicationId()).stream().filter(c -> c.date().equals(date)).toList();
        assertThat(found).as("one credit on %s", date).hasSize(1);
        return found.get(0);
    }

    /** The month close a credit is part of ({@code payroll_month_close_id}); {@code null} while it is OPEN or HELD. */
    private UUID closeIdOf(UUID creditId) {
        return jdbc.queryForObject("SELECT payroll_month_close_id FROM payroll_credit WHERE id = ?", UUID.class,
                creditId);
    }

    /** How many of the company's credits paid in {@code payrollMonth} are still OPEN or EARNINGS_CLOSED. */
    private int stillOpenIn(UUID companyId, LocalDate payrollMonth) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payroll_credit WHERE company_id = ? "
                + "AND payroll_month = ? AND status IN ('OPEN', 'EARNINGS_CLOSED')", Integer.class, companyId,
                payrollMonth);
        return count == null ? 0 : count;
    }

    /**
     * What the credit's statutory rows with a wage ceiling (Employee PF) took; the running totals add exactly these.
     */
    private BigDecimal cappedStatutoryOf(UUID creditId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(s.amount), 0) FROM payroll_credit_statutory s "
                + "JOIN statutory_component_rate r ON r.id = s.statutory_component_rate_id "
                + "WHERE s.payroll_credit_id = ? AND r.wage_ceiling IS NOT NULL", BigDecimal.class, creditId);
    }

    /** What the credit's statutory rows with a wage ceiling (Employee PF) would take without it: base x rate / 100. */
    private BigDecimal uncappedStatutoryOf(UUID creditId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(s.base_amount * r.rate_percent / 100), 0) "
                + "FROM payroll_credit_statutory s "
                + "JOIN statutory_component_rate r ON r.id = s.statutory_component_rate_id "
                + "WHERE s.payroll_credit_id = ? AND r.wage_ceiling IS NOT NULL", BigDecimal.class, creditId);
    }

    /** How many close rows the company has for the month. */
    private int closeRows(UUID companyId, YearMonth month) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payroll_month_close WHERE company_id = ? "
                + "AND period_month = ?", Integer.class, companyId, month.atDay(1));
        return count == null ? 0 : count;
    }

    /** The sheet's one row, the worker's. */
    private static SalarySheetRowView onlyRow(List<SalarySheetRowView> sheet, UUID workerId) {
        assertThat(sheet).extracting(SalarySheetRowView::workerId).as("one row, the worker's")
                .containsExactly(workerId);
        return sheet.get(0);
    }

    /**
     * The reports' month-end rule (spec §9.1): rounded to 3 decimals first, so the leftovers of the 6-decimal day lines
     * can't round a paisa up, then up to the paisa.
     */
    private static BigDecimal monthFigure(BigDecimal sum) {
        return sum.setScale(3, RoundingMode.HALF_UP).setScale(2, RoundingMode.CEILING);
    }
}
