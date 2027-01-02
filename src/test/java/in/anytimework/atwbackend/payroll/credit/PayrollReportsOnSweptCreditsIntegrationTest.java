package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.payroll.application.EarningAmountView;
import in.anytimework.atwbackend.payroll.application.EarningCalendarRowView;
import in.anytimework.atwbackend.payroll.application.EcrEsicRowView;
import in.anytimework.atwbackend.payroll.application.PayrollReportService;
import in.anytimework.atwbackend.payroll.application.PayslipView;
import in.anytimework.atwbackend.payroll.application.SalarySheetRowView;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.ReleaseKind;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.monthend.application.MonthFiguresStatus;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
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
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The month reports (pay slip, salary sheet, ECR / ESIC file, earning calendar) read real credits made by the real
 * sweep on the new engine, on the local {@code atw_test} Postgres (step 1f review: the older report integration test
 * only ran the queries against random ids).
 *
 * <p>One company, October 2026, three workers: A, a full Salary month (₹15,000); B, three Daily days with a ₹50
 * recurring deduction; C, a Daily worker inside an unpaid trial whose only credit is HELD. Every report figure is
 * checked against the stored credit rows added up with plain SQL here and rounded by rule P ({@link RulePFigures},
 * step 2c; the Pending and Released parts by {@link #monthFigure}, plan §18 AZ-13): so the test proves the reports' own
 * queries, grouping and status filter, not just that they run. A's pay-rate lines also prove the rounding itself: 31 day lines of 6 decimals add up a few millionths over the
 * month, and the pay slip still shows lines that add up to exactly ₹15,000.</p>
 *
 * <p>The month is the payroll month (plan §18 AP-7): the pay slip, salary sheet and ECR / ESIC file add up the credits
 * paid in October, and so do this test's own sums; the earning calendar lists them by the day worked. Every credit here
 * is paid in its work month, October, and says so in {@code payrollMonth}. The company hasn't released October, but
 * the Salary vacancy ended on 31 October, before today, so the sweep released the worker's pay at exit before crediting
 * a day (plan §18 AJ-21): every Salary day starts RELEASED with kind EXIT, and every Daily day RELEASED at once
 * (AT_ONCE). Nothing is Pending, so the pay slip and the salary sheet put the whole net into Released (step 1i, plan
 * §18 AR-1); each worker's split is still checked against the stored rows. {@link SalaryReleaseIntegrationTest} covers
 * a month whose Salary pay is Pending.</p>
 *
 * <p>The attendance rows are inserted with plain SQL, which publishes no day-final event (plan §18 AP-4), so the sweep
 * is the only path that credits them and its counts are exact.</p>
 *
 * <p>Not {@code @Transactional}: the sweep commits each day, so {@link CreditTestFixture#cleanUp()} deletes the
 * test's rows afterwards.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PayrollReportsOnSweptCreditsIntegrationTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final LocalDate OCT_2 = LocalDate.of(2026, 10, 2);
    private static final LocalDate OCT_3 = LocalDate.of(2026, 10, 3);
    private static final LocalTime NINE_AM = LocalTime.of(9, 0);
    private static final LocalTime ELEVEN_AM = LocalTime.of(11, 0);
    private static final LocalTime SIX_PM = LocalTime.of(18, 0);
    /** The statuses the month reports pay (everything except HELD and FORFEITED), as SQL. */
    private static final String PAYABLE_SQL = "('PENDING', 'RELEASED')";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditSweepService sweep;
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

    @Test
    void theMonthReportsAddUpTheSweptCredits_perWorkerAndComponent_andLeaveTheHeldCreditOut() {
        UUID salaryWorker = fx.newWorker();
        Assignment salary = fx.assign(salaryWorker, fx.company(), VacancyType.SALARY, new BigDecimal("15000.00"),
                OCT_1, OCT_31, false, null, null, false);
        fx.presentEveryWorkingDay(salary, OCT_1, OCT_31);

        UUID dailyWorker = fx.newWorker();
        Assignment daily = fx.assign(dailyWorker, fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"),
                OCT_1, OCT_3, false, null, null, false);
        fx.recurringDeduction(daily, new BigDecimal("50.00"));
        fx.presentEveryWorkingDay(daily, OCT_1, OCT_3);

        UUID trialWorker = fx.newWorker();
        Assignment trial = fx.assign(trialWorker, fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"),
                OCT_1, OCT_31, false, null, 4, false);
        fx.present(trial, OCT_1, NINE_AM, ELEVEN_AM, null); // 2 hours of a 4-hour unpaid trial: HELD

        assertThat(sweep.sweepOne(salary.applicationId()).creditsCreated()).isEqualTo(31);
        assertThat(sweep.sweepOne(daily.applicationId()).creditsCreated()).isEqualTo(3);
        assertThat(sweep.sweepOne(trial.applicationId()).creditsCreated()).isEqualTo(1);
        assertThat(fx.credits(trial.applicationId())).extracting(CreditTestFixture.CreditRow::status)
                .containsExactly("HELD");
        assertThat(fx.exitMarker(salary.applicationId())).as("the sweep recorded the Salary worker's exit first")
                .contains(new CreditTestFixture.ExitMarker("VACANCY_END_DATE", OCT_31));

        // ---- Salary sheet: one row per paid worker (the HELD-only worker has none), sorted by worker code.
        List<SalarySheetRowView> sheet = reports.salarySheet(fx.company().id(), OCTOBER);
        assertThat(sheet).extracting(SalarySheetRowView::workerId)
                .containsExactlyInAnyOrder(salaryWorker, dailyWorker);
        assertThat(sheet).isSortedAccordingTo(Comparator.comparing(SalarySheetRowView::workerCode));
        for (SalarySheetRowView row : sheet) {
            UUID worker = row.workerId();
            assertThat(row.creditDaysCount()).isEqualTo(worker.equals(salaryWorker) ? 31 : 3);
            RulePFigures figures = RulePFigures.of(jdbc, worker, fx.company().id(), OCT_1);
            assertThat(figures.exactNet()).isEqualByComparingTo(creditSum(worker, "net_amount"));
            assertThat(row.figuresStatus()).isEqualTo(MonthFiguresStatus.PROVISIONAL);
            assertThat(row.totalGross()).isEqualByComparingTo(figures.gross());
            assertThat(row.totalToFunds()).isEqualByComparingTo(figures.toFunds());
            assertThat(row.totalWorkerStatutory()).isEqualByComparingTo(figures.workerStatutory());
            assertThat(row.totalCompanyStatutory()).isEqualByComparingTo(figures.companyStatutory());
            assertThat(row.totalDeductions()).isEqualByComparingTo(figures.deductions());
            assertThat(row.netBeforeRounding()).isEqualByComparingTo(figures.netBeforeRounding());
            assertThat(row.roundOff()).isEqualByComparingTo(figures.roundOff());
            assertThat(row.totalNet()).isEqualByComparingTo(figures.net());
            assertThat(row.pendingNet()).isEqualByComparingTo(monthFigure(netIn(worker, "PENDING")));
            assertThat(row.releasedNet()).isEqualByComparingTo(monthFigure(netIn(worker, "RELEASED")));
            assertSameEarnings(row.earnings(), earningSums(worker), row.totalGross());
            assertThat(row.statutory()).as("every statutory row of the worker's lines")
                    .hasSize(statutoryRowCount(worker));
        }
        SalarySheetRowView dailyRow = rowOf(sheet, dailyWorker);
        assertThat(dailyRow.totalDeductions()).as("₹50 on each of the 3 days").isEqualByComparingTo("150.00");
        // Released holds all the money credited; the round off joins it at Close fully (AZ-13).
        assertThat(dailyRow.pendingNet()).as("Daily pay is released at once").isEqualByComparingTo("0.00");
        assertThat(rowOf(sheet, salaryWorker).pendingNet()).as("the Salary pay was released at exit")
                .isEqualByComparingTo("0.00");

        // ---- Pay slip: the same month totals as the sheet, and the exact split of the ₹15,000 Salary.
        PayslipView slip = reports.payslip(salaryWorker, OCTOBER);
        SalarySheetRowView salaryRow = rowOf(sheet, salaryWorker);
        assertThat(slip.lineItems()).hasSize(31);
        assertThat(slip.lineItems()).extracting(PayrollCreditView::payrollMonth)
                .as("each line is paid in its work month").containsOnly(OCTOBER);
        assertThat(slip.totalGross()).isEqualByComparingTo(salaryRow.totalGross());
        assertThat(slip.totalNet()).isEqualByComparingTo(salaryRow.totalNet());
        assertThat(slip.totalToFunds()).isEqualByComparingTo(salaryRow.totalToFunds());
        assertThat(slip.totalWorkerStatutory()).isEqualByComparingTo(salaryRow.totalWorkerStatutory());
        assertThat(slip.totalCompanyStatutory()).isEqualByComparingTo(salaryRow.totalCompanyStatutory());
        assertThat(slip.netBeforeRounding()).isEqualByComparingTo(salaryRow.netBeforeRounding());
        assertThat(slip.roundOff()).isEqualByComparingTo(salaryRow.roundOff());
        assertThat(slip.figuresStatus()).isEqualTo(MonthFiguresStatus.PROVISIONAL);
        assertThat(slip.totalReleasedNet()).as("every Salary day was released at exit")
                .isEqualByComparingTo(salaryRow.releasedNet());
        assertThat(slip.totalPendingNet()).isEqualByComparingTo("0.00");
        assertThat(slip.lineItems()).extracting(PayrollCreditView::status, PayrollCreditView::releaseKind)
                .containsOnly(tuple(PayrollCreditStatus.RELEASED, ReleaseKind.EXIT));
        assertSameEarnings(slip.earnings(), earningSums(salaryWorker), slip.totalGross());
        // Inside the pay rate the month is exactly the salary. Here Basic takes the ₹300 minimum-wage floor (300 x 31 =
        // 9,300), HRA is 50% of it (4,650) and Conveyance the balance: 33.870968 a day, 1050.000008 over the month,
        // which must show as 1,050.00 (the old rounding showed 1,050.01, so the slip said ₹15,000.01).
        assertThat(earningOfKind(slip.earnings(), ComponentKind.BASIC_PAY)).isEqualByComparingTo("9300.00");
        assertThat(earningOfKind(slip.earnings(), ComponentKind.BALANCE_OF_PAY_RATE)).isEqualByComparingTo("1050.00");
        assertThat(slip.earnings().stream().filter(e -> e.section() == PaySection.PAY_RATE_BREAKUP)
                .map(EarningAmountView::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .as("the Pay Rate Breakup lines add up to the salary").isEqualByComparingTo("15000.00");

        PayslipView dailySlip = reports.payslip(dailyWorker, OCTOBER);
        assertThat(dailySlip.deductions()).hasSize(1);
        assertThat(dailySlip.deductions().get(0).amount()).isEqualByComparingTo("150.00");
        assertThat(dailySlip.totalDeductions()).isEqualByComparingTo("150.00");
        assertThat(dailySlip.totalReleasedNet()).isEqualByComparingTo(dailyRow.releasedNet());
        assertThat(dailySlip.totalNet()).isEqualByComparingTo(dailyRow.totalNet());
        assertThat(dailySlip.totalPendingNet()).isEqualByComparingTo("0.00");
        assertThat(dailySlip.lineItems()).extracting(PayrollCreditView::status, PayrollCreditView::releaseKind)
                .containsOnly(tuple(PayrollCreditStatus.RELEASED, ReleaseKind.AT_ONCE));

        PayslipView trialSlip = reports.payslip(trialWorker, OCTOBER);
        assertThat(trialSlip.lineItems()).as("a HELD credit is not paid yet").isEmpty();
        assertThat(trialSlip.totalGross()).isEqualByComparingTo("0.00");
        assertThat(trialSlip.totalNet()).isEqualByComparingTo("0.00");
        assertThat(trialSlip.totalPendingNet()).isEqualByComparingTo("0.00");
        assertThat(trialSlip.totalReleasedNet()).isEqualByComparingTo("0.00");

        // ---- Earning calendar: every credit of any status, day figures unrounded.
        List<EarningCalendarRowView> calendar = reports.earningCalendar(salaryWorker, OCTOBER);
        assertThat(calendar).hasSize(31);
        assertThat(calendar).extracting(EarningCalendarRowView::creditDate).isSorted();
        assertThat(calendar).extracting(EarningCalendarRowView::status).as("the Salary pay was released at exit")
                .containsOnly(PayrollCreditStatus.RELEASED);
        assertThat(calendar).extracting(EarningCalendarRowView::payrollMonth)
                .as("each row shows the month it is paid in: its work month").containsOnly(OCTOBER);
        assertThat(calendar.stream().map(EarningCalendarRowView::gross).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(creditSum(salaryWorker, "gross_amount"));
        List<EarningCalendarRowView> trialCalendar = reports.earningCalendar(trialWorker, OCTOBER);
        assertThat(trialCalendar).extracting(EarningCalendarRowView::status)
                .containsExactly(PayrollCreditStatus.HELD);
        assertThat(trialCalendar).extracting(EarningCalendarRowView::payrollMonth)
                .as("a HELD credit gets its payroll month when it is made").containsExactly(OCTOBER);

        // ---- ECR / ESIC file: EPF and ESIC fields only, wages and amounts as the stored lines add up.
        List<EcrEsicRowView> ecr = reports.ecrEsicFile(fx.company().id(), OCTOBER);
        List<UUID> withEpfOrEsicLines = Stream.of(salaryWorker, dailyWorker, trialWorker)
                .filter(w -> !ecrSums(w).isEmpty()).toList();
        assertThat(withEpfOrEsicLines).as("the Salary worker pays EPF").contains(salaryWorker)
                .as("a HELD credit is not filed").doesNotContain(trialWorker);
        assertThat(ecr).extracting(EcrEsicRowView::workerId).containsExactlyInAnyOrderElementsOf(withEpfOrEsicLines);
        for (EcrEsicRowView row : ecr) {
            Map<String, BigDecimal[]> expected = ecrSums(row.workerId());
            assertThat(row.fields()).hasSize(expected.size());
            for (EcrEsicRowView.Field field : row.fields()) {
                assertThat(field.categoryCode()).isIn("EPF", "ESIC");
                BigDecimal[] sums = expected.get(field.reportField() + "|" + field.paidBy().name());
                assertThat(sums).as("a stored line for %s / %s", field.reportField(), field.paidBy()).isNotNull();
                assertThat(field.wages()).as("the bases, half-up (AZ-14)")
                        .isEqualByComparingTo(sums[0].setScale(2, RoundingMode.HALF_UP));
                assertThat(field.amount()).as("its statutory rows, each half-up").isEqualByComparingTo(sums[1]);
            }
        }
    }

    // ============================================================================================= helpers

    /**
     * How the Pending and Released parts are rounded (plan §18 AR-12, kept by AZ-13): rounded to 3 decimals first, so
     * the leftovers of the 6-decimal day lines can't round a paisa up, then up to the paisa.
     */
    private static BigDecimal monthFigure(BigDecimal sum) {
        return sum.setScale(3, RoundingMode.HALF_UP).setScale(2, RoundingMode.CEILING);
    }

    private static SalarySheetRowView rowOf(List<SalarySheetRowView> sheet, UUID workerId) {
        return sheet.stream().filter(r -> r.workerId().equals(workerId)).findFirst().orElseThrow();
    }

    private static BigDecimal earningOfKind(List<EarningAmountView> earnings, ComponentKind kind) {
        List<EarningAmountView> found = earnings.stream().filter(e -> e.kind() == kind).toList();
        assertThat(found).as("one %s line", kind).hasSize(1);
        return found.get(0).amount();
    }

    /** Each report earning row is its stored lines' month sum, one row per (component, destination). */
    /**
     * Rule P's earnings rows: one per stored component and destination, each its lines half-up to the paisa, except at
     * most one wallet row taking the leftover paisa, so the rows add up to the gross.
     */
    private static void assertSameEarnings(List<EarningAmountView> earnings, Map<String, BigDecimal> stored,
                                           BigDecimal gross) {
        assertThat(earnings).hasSize(stored.size());
        int differing = 0;
        for (EarningAmountView earning : earnings) {
            BigDecimal sum = stored.get(earning.payComponentId() + "|" + earning.goesTo().name());
            assertThat(sum).as("stored lines for %s", earning.name()).isNotNull();
            if (earning.amount().compareTo(sum.setScale(2, RoundingMode.HALF_UP)) != 0) {
                differing++;
                assertThat(earning.goesTo()).as("%s takes the leftover", earning.name()).isEqualTo(PayDestination.WALLET);
            }
        }
        assertThat(differing).as("only the row taking the leftover paisa differs").isLessThanOrEqualTo(1);
        assertThat(earnings.stream().map(EarningAmountView::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .as("the rows add up to the gross").isEqualByComparingTo(gross);
    }

    /**
     * One {@code payroll_credit} money column summed over the worker's payable credits paid in October (payroll month,
     * plan §18 AP-7), 6 decimals.
     */
    private BigDecimal creditSum(UUID workerId, String column) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(" + column + "), 0) FROM payroll_credit WHERE worker_id = ? "
                + "AND payroll_month = ? AND status IN " + PAYABLE_SQL, BigDecimal.class, workerId, OCT_1);
    }

    /** The net of the worker's credits paid in October in one money state, 6 decimals. */
    private BigDecimal netIn(UUID workerId, String status) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(net_amount), 0) FROM payroll_credit WHERE worker_id = ? "
                + "AND payroll_month = ? AND status = ?", BigDecimal.class, workerId, OCT_1, status);
    }

    /** The worker's payable earning lines paid in October summed per "component id|destination". */
    private Map<String, BigDecimal> earningSums(UUID workerId) {
        return jdbc.query("SELECT e.pay_component_id, e.goes_to, SUM(e.amount) AS total FROM payroll_credit_earning e "
                        + "JOIN payroll_credit c ON c.id = e.payroll_credit_id WHERE c.worker_id = ? "
                        + "AND c.payroll_month = ? AND c.status IN " + PAYABLE_SQL
                        + " GROUP BY e.pay_component_id, e.goes_to",
                (rs, n) -> Map.entry(rs.getObject("pay_component_id") + "|" + rs.getString("goes_to"),
                        rs.getBigDecimal("total")),
                workerId, OCT_1).stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** How many (statutory row, payer) pairs the worker's payable statutory lines paid in October have. */
    private int statutoryRowCount(UUID workerId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(DISTINCT (s.statutory_component_id, s.paid_by)) "
                + "FROM payroll_credit_statutory s JOIN payroll_credit c ON c.id = s.payroll_credit_id "
                + "WHERE c.worker_id = ? AND c.payroll_month = ? AND c.status IN " + PAYABLE_SQL,
                Integer.class, workerId, OCT_1);
        return count == null ? 0 : count;
    }

    /**
     * The worker's EPF / ESIC statutory lines paid in October summed per "report field|payer": {wages (bases, exact),
     * amount (each statutory row half-up to the paisa, then added up)}.
     */
    private Map<String, BigDecimal[]> ecrSums(UUID workerId) {
        return jdbc.query("SELECT report_field, paid_by, SUM(wages) AS wages, SUM(amount) AS amount FROM ("
                        + "SELECT r.report_field, s.paid_by, SUM(s.base_amount) AS wages, ROUND(SUM(s.amount), 2) AS amount "
                        + "FROM payroll_credit_statutory s JOIN payroll_credit c ON c.id = s.payroll_credit_id "
                        + "JOIN statutory_component_rate r ON r.id = s.statutory_component_rate_id "
                        + "JOIN statutory_category_version v ON v.id = r.statutory_category_version_id "
                        + "JOIN statutory_category cat ON cat.id = v.statutory_category_id "
                        + "WHERE c.worker_id = ? AND c.payroll_month = ? AND c.status IN " + PAYABLE_SQL
                        + " AND cat.code IN ('EPF', 'ESIC') GROUP BY r.report_field, s.paid_by, s.statutory_component_id"
                        + ") AS row_sums GROUP BY report_field, paid_by",
                (rs, n) -> Map.entry(rs.getString("report_field") + "|" + rs.getString("paid_by"),
                        new BigDecimal[] {rs.getBigDecimal("wages"), rs.getBigDecimal("amount")}),
                workerId, OCT_1).stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
