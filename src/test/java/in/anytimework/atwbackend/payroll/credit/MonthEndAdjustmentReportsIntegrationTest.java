package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.EarningAmountView;
import in.anytimework.atwbackend.payroll.application.EarningCalendarRowView;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.PayrollReportService;
import in.anytimework.atwbackend.payroll.application.PayslipView;
import in.anytimework.atwbackend.payroll.application.SalarySheetRowView;
import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentResult;
import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentTrigger;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Day;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Trial;
import in.anytimework.atwbackend.payroll.application.lookup.SalaryMonthFacts;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.application.MonthEndAdjustmentView;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditDetailView;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditQueryService;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditSearchCriteria;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.EarningLineKind;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingPreviewView;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingService;
import in.anytimework.atwbackend.payroll.settings.application.ScheduleSettingChangeCommand;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CorrectionPostings.monthFigure;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Step 2b's reports (payroll redesign, plan §18 AU; build spec §7 "T3"), end to end on the local {@code atw_test}
 * Postgres: what the pay slip, the salary sheet, the earning calendar, the credit list and the credit detail show of a
 * Fixed-mode month-end adjustment, and the Month days preview's new note (rule R15).
 *
 * <p><b>The months.</b> The plan tells Example 4 in January 2027; here it is October 2026, the fully past month every
 * {@link CreditTestFixture} test uses (31 days, the Sundays 4, 11, 18 and 25 the week-off), so the figures are the
 * same: a ₹20,000 Salary worker employed all month with Fixed 26 Month days and 2 unpaid absences. The plan's "late
 * difference row in February's pay slip, labelled with January" is a November row labelled with October.</p>
 *
 * <p><b>How the adjustment is made.</b> The month's Salary days are credited for real ({@code ingestDay}, the way the
 * sweep hands them over: a worked day with its attendance row, a Sunday as a paid day off with none). The adjustment
 * is posted through payroll's own entry point, {@link PayrollCreditIngestionService#postMonthEndAdjustment}, with the
 * month's facts built by the test, in a READ COMMITTED transaction of its own, as {@code SalaryMonthPoster} posts it;
 * the walk that reads those facts from attendance has test classes of its own. No sweep runs here, so no exit marker
 * is written and every credit stays PENDING until a test releases its month.</p>
 *
 * <p><b>Fixed Month days.</b> The setting is global, and the Payroll Settings service only schedules future dates, so
 * a test that needs Fixed 26 writes two rows with SQL ({@link #fixedMonthDays}: FIXED from the first test month,
 * CALENDAR again from the month after the last) and {@link #deleteTheTestsOwnRows()} deletes them. Test classes run one
 * after another, so no other class sees them. They are written before any day is credited: each Salary day saves the
 * Month days of its date, and the adjustment reads them from the month's latest Salary day.</p>
 *
 * <p><b>The figures</b>, worked out again outside Java:</p>
 * <ul>
 *   <li>Example 4: the 29 credited days pay 29 × 645.161290 = 18,709.677410 of salary; the month is 20,000 − 2 ×
 *       20,000 ÷ 26 = 18,461.538462; the adjustment is −248.138958, shown −248.14 (rule P since step 2c: each row
 *       half-up to the paisa, as the plan's §6 says), and the Pay Rate Breakup with it is 18,461.538452, shown
 *       18,461.54.</li>
 *   <li>A third unpaid absence moves October to −372.208437, so its difference row is −124.069479 (−124.07).</li>
 *   <li>November (30 days) with one unpaid absence: −102.564103 (−102.56). November's salary sheet adds both rows paid
 *       in it into one: −226.633582 (−226.63).</li>
 * </ul>
 *
 * <p>The fixture's Salary Pay Structure also pays Bonus and Earned Leave on top of the pay rate, into their funds, so a
 * gross here is more than Example 4's salary-only 18,461.54: every gross is checked against the saved credits, and
 * 18,461.54 against the saved Pay Rate Breakup lines (the 29 Salary days' and the adjustment's).</p>
 *
 * <p>The HTTP checks go through MockMvc and the real security filter chain, as the fixture's admin with only the
 * permission the endpoint needs (as {@code LateNoticeReadSideIntegrationTest} does), so they also prove the JSON the
 * screens get. Not {@code @Transactional}: the services commit, and {@link CreditTestFixture#cleanUp()} deletes the
 * test's rows.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MonthEndAdjustmentReportsIntegrationTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    /** Mon 12, Tue 13 and Tue 20 Oct 2026 (4 Oct is a Sunday, the test vacancies' week-off). */
    private static final LocalDate OCT_12 = LocalDate.of(2026, 10, 12);
    private static final LocalDate OCT_13 = LocalDate.of(2026, 10, 13);
    private static final LocalDate OCT_20 = LocalDate.of(2026, 10, 20);
    private static final LocalDate OCT_29 = LocalDate.of(2026, 10, 29);
    /** Fri 30 Oct 2026; with Sat 31 Oct, Example 4's two unpaid absences. */
    private static final LocalDate OCT_30 = LocalDate.of(2026, 10, 30);
    /** Sun 1 Nov 2026, a paid day off. */
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    private static final LocalDate NOV_2 = LocalDate.of(2026, 11, 2);
    private static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);

    private static final BigDecimal SALARY = new BigDecimal("20000.00");
    private static final int FIXED_DAYS = 26;
    /** Example 4's adjustment with Fixed 26 (see the class Javadoc). */
    private static final BigDecimal EXAMPLE_4 = new BigDecimal("-248.138958");
    /** October's figure with a third unpaid absence, and the difference row that brings it there. */
    private static final BigDecimal THREE_ABSENCES = new BigDecimal("-372.208437");
    private static final BigDecimal LATE_DIFFERENCE = new BigDecimal("-124.069479");
    /** November (30 days) with one unpaid absence. */
    private static final BigDecimal NOVEMBER_ADJUSTMENT = new BigDecimal("-102.564103");

    /** {@code PayrollSettingService.FIXED_MONTH_DAYS_NOTE} (rule R15), spelled out: the constant is package-private. */
    private static final String FIXED_NOTE = "Fixed adds a month-end adjustment line to each Salary worker's month."
            + " Until the CA confirms how statutory treats it, the line carries no PF, ESIC, Bonus or EL, so keep"
            + " Calendar in production.";
    private static final String FIXED_26 = "{\"mode\":\"FIXED\",\"days\":26}";
    private static final String CALENDAR = "{\"mode\":\"CALENDAR\"}";
    /** The reason saved on this class's Month days rows; also how a row a crashed run left behind is found. */
    private static final String MONTH_DAYS_REASON = "Month-end adjustment reports integration test (step 2b)";

    private static final String CREDITS = ApiVersions.V1 + "/admin/payroll/credits";
    private static final String PAYSLIP = ApiVersions.V1 + "/admin/payroll/reports/payslip";
    /** The permission of the credit list and the credit detail. */
    private static final String VIEW_CREDITS = "payroll.view_credits";
    /** The permission of the pay slip. */
    private static final String VIEW_REPORTS = "payroll.view_reports";
    private static final Pageable PAGE = PageRequest.of(0, 100, Sort.by("creditDate"));
    /** Reads the responses, every JSON number with a fraction as a BigDecimal, so amounts compare exactly. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();
    /** The assignment's payable credits ({@code c}) paid in one month: PENDING or RELEASED, by payroll month. */
    private static final String PAYABLE_IN_MONTH = " WHERE c.vacancy_application_id = ? AND c.payroll_month = ?"
            + " AND c.status IN ('PENDING', 'RELEASED')";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private WebApplicationContext webApplicationContext;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollReportService reports;
    @Autowired
    private PayrollCreditQueryService creditQueries;
    @Autowired
    private PayrollMonthCloseService monthCloses;
    @Autowired
    private PayrollSettingService settings;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;

    private CreditTestFixture fx;
    private MockMvc mvc;
    /** A new READ COMMITTED transaction for each posting, as {@code SalaryMonthPoster} opens one per month. */
    private TransactionTemplate monthTransaction;
    /** The Month days rows the running test wrote ({@link #fixedMonthDays}). */
    private final List<UUID> monthDaysRows = new ArrayList<>();

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        mvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        monthTransaction = new TransactionTemplate(transactionManager);
        monthTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        monthTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** The test's Month days rows (the setting is global), then its credits and everything else it made. */
    @AfterEach
    void deleteTheTestsOwnRows() {
        SecurityContextHolder.clearContext();
        TestSecurityContextHolder.clearContext();
        try {
            deleteMonthDays();
        } finally {
            fx.cleanUp();
        }
    }

    @AfterAll
    void deleteMasterData() {
        try {
            jdbc.update("DELETE FROM payroll_setting WHERE setting_key = 'MONTH_DAYS' AND reason = ?",
                    MONTH_DAYS_REASON);
        } finally {
            if (fx != null) {
                fx.deleteMasterData();
            }
        }
    }

    // ==================================================================================================== pay slip

    /**
     * Example 4's pay slip: after the month's component rows, one "Month-end adjustment (Oct 2026)" row of −248.13, in
     * the Pay Rate Breakup, to the wallet, with no component; each component row is its saved lines' month figure. The
     * Pay Rate Breakup with the adjustment is Example 4's 18,461.54, and the gross and net are the saved credits', the
     * adjustment's included. Nothing is released yet, so nothing is to recover. Over HTTP the row carries its work
     * month and leaves the component out.
     */
    @Test
    void example4_thePaySlip_showsTheAdjustmentAfterTheComponents_namedWithItsMonth() throws Exception {
        Assignment a = example4Days(fx.newCompany());
        UUID adjustment = postExample4(a);

        PayslipView slip = reports.payslip(a.workerId(), OCTOBER);

        List<EarningAmountView> earnings = slip.earnings();
        assertThat(earnings).last().satisfies(row -> {
            assertThat(row.name()).isEqualTo("Month-end adjustment (Oct 2026)");
            assertThat(row.lineKind()).isEqualTo(EarningLineKind.MONTH_END_ADJUSTMENT);
            assertThat(row.workMonth()).isEqualTo(OCTOBER);
            assertThat(row.payComponentId()).isNull();
            assertThat(row.kind()).isNull();
            assertThat(row.section()).isEqualTo(PaySection.PAY_RATE_BREAKUP);
            assertThat(row.goesTo()).isEqualTo(PayDestination.WALLET);
            assertThat(row.amount()).as("−248.138958 half-up to the paisa (rule P)").isEqualByComparingTo("-248.14");
        });
        Map<String, BigDecimal> stored = storedComponentSums(a, OCTOBER);
        List<EarningAmountView> componentRows = earnings.subList(0, earnings.size() - 1);
        assertThat(componentRows).as("one row per component and destination, first")
                .hasSize(stored.size())
                .allSatisfy(row -> {
                    assertThat(row.lineKind()).isEqualTo(EarningLineKind.COMPONENT);
                    assertThat(row.workMonth()).isNull();
                });
        // Rule P: each row half-up to the paisa, but one wallet row takes the leftover paisa so the rows add up.
        assertThat(componentRows).as("only the row taking the leftover paisa can differ from its own half-up")
                .filteredOn(row -> row.amount().compareTo(stored.get(row.payComponentId() + "|" + row.goesTo())
                        .setScale(2, RoundingMode.HALF_UP)) != 0)
                .hasSizeLessThanOrEqualTo(1);
        assertThat(earnings.stream().map(EarningAmountView::amount).reduce(ZERO, BigDecimal::add))
                .as("the rows add up to the gross").isEqualByComparingTo(slip.totalGross());

        assertThat(monthFigure(storedSection(a, OCTOBER, PaySection.PAY_RATE_BREAKUP)))
                .as("Example 4's month: the Pay Rate Breakup of the 29 Salary days with the adjustment")
                .isEqualByComparingTo("18461.54");
        assertThat(slip.totalGross()).as("the 29 Salary days' gross with the adjustment")
                .isEqualByComparingTo(storedGross(a, OCTOBER, CreditType.SALARY_DAY).add(EXAMPLE_4)
                        .setScale(2, RoundingMode.HALF_UP));
        RulePFigures figures = RulePFigures.of(jdbc, a.workerId(), a.companyId(), OCT_1);
        assertThat(slip.totalGross()).isEqualByComparingTo(figures.gross());
        assertThat(slip.totalNet()).as("rule P: up to the rupee").isEqualByComparingTo(figures.net());
        assertThat(figures.exactNet()).as("no statutory or fund on the adjustment: its net is its gross")
                .isEqualByComparingTo(storedNet(a, OCTOBER, CreditType.SALARY_DAY).add(EXAMPLE_4));
        assertThat(slip.totalPendingNet()).as("the money credited, before the round off (AZ-13)")
                .isEqualByComparingTo(monthFigure(storedNet(a, OCTOBER)));
        assertThat(slip.toRecover()).as("nothing released yet").isEqualByComparingTo(ZERO);
        assertThat(slip.lineItems()).extracting(PayrollCreditView::id).hasSize(30).contains(adjustment);

        JsonNode rows = data(get(PAYSLIP).param("workerId", a.workerId().toString()).param("month", "2026-10"),
                admin(VIEW_REPORTS)).path("earnings");
        assertThat(rows.size()).isEqualTo(earnings.size());
        JsonNode shownRow = rows.path(rows.size() - 1);
        assertThat(text(shownRow, "name")).isEqualTo("Month-end adjustment (Oct 2026)");
        assertThat(text(shownRow, "lineKind")).isEqualTo("MONTH_END_ADJUSTMENT");
        assertThat(text(shownRow, "workMonth")).isEqualTo("2026-10");
        assertThat(text(shownRow, "section")).isEqualTo("PAY_RATE_BREAKUP");
        assertThat(text(shownRow, "goesTo")).isEqualTo("WALLET");
        assertThat(decimal(shownRow, "amount")).isEqualByComparingTo("-248.14");
        assertAbsent(shownRow, "payComponentId", "kind");
    }

    // ================================================================================================= salary sheet

    /**
     * Example 4's salary sheet: the days stay the 29 Salary days paid in October (the adjustment is dated 31 Oct, a day
     * with no Salary day, and is never a day), and one plain "Month-end adjustment" row of −248.14 follows the
     * component rows, which don't change. The totals are the saved credits', the adjustment's included.
     */
    @Test
    void example4_theSalarySheet_keepsItsDays_andAddsOneAdjustmentRowAfterTheComponents() {
        Company company = fx.newCompany();
        Assignment a = example4Days(company);
        SalarySheetRowView before = sheetRow(company, OCTOBER, a.workerId());
        assertThat(before.creditDaysCount()).as("before the adjustment").isEqualTo(29);
        assertThat(before.earnings()).extracting(EarningAmountView::lineKind).containsOnly(EarningLineKind.COMPONENT);

        postExample4(a);

        SalarySheetRowView after = sheetRow(company, OCTOBER, a.workerId());
        assertThat(after.creditDaysCount()).as("the adjustment's date (31 Oct) is not a day").isEqualTo(29);
        assertThat(after.earnings()).hasSize(before.earnings().size() + 1);
        assertThat(after.earnings().subList(0, before.earnings().size())).as("the component rows, unchanged")
                .isEqualTo(before.earnings());
        assertThat(after.earnings()).last().satisfies(row -> {
            assertThat(row.name()).as("one row adding up every adjustment paid this month").isEqualTo(
                    "Month-end adjustment");
            assertThat(row.lineKind()).isEqualTo(EarningLineKind.MONTH_END_ADJUSTMENT);
            assertThat(row.workMonth()).isNull();
            assertThat(row.payComponentId()).isNull();
            assertThat(row.kind()).isNull();
            assertThat(row.section()).isEqualTo(PaySection.PAY_RATE_BREAKUP);
            assertThat(row.goesTo()).isEqualTo(PayDestination.WALLET);
            assertThat(row.amount()).isEqualByComparingTo("-248.14");
        });
        RulePFigures figures = RulePFigures.of(jdbc, a.workerId(), a.companyId(), OCT_1);
        assertThat(after.totalGross()).isEqualByComparingTo(figures.gross());
        assertThat(after.totalGross()).isEqualByComparingTo(storedGross(a, OCTOBER, CreditType.SALARY_DAY)
                .add(EXAMPLE_4).setScale(2, RoundingMode.HALF_UP));
        assertThat(after.totalNet()).isEqualByComparingTo(figures.net());
        assertThat(after.pendingNet()).as("nothing released yet: all the money credited, before the round off")
                .isEqualByComparingTo(monthFigure(storedNet(a, OCTOBER)));
    }

    // ===================================================================================== credit detail and list

    /**
     * Example 4's adjustment credit, read back: the detail's header (a MONTH_END_ADJUSTMENT on the month's last day,
     * no attendance row, net = gross, no statutory, fund, deduction or top-up), its one earning line (no component),
     * the versions of the month's latest Salary day, and its {@code monthEndAdjustment} block with every figure it was
     * worked out from; a Salary day has no block. The list's {@code creditTypes} filter returns the adjustment alone,
     * through the service and through the HTTP query parameter, whose JSON is checked too.
     */
    @Test
    void example4_theCreditDetailExplainsTheAdjustment_andTheListFiltersByItsType() throws Exception {
        Assignment a = example4Days(fx.newCompany());
        UUID adjustment = postExample4(a);
        UUID latestSalaryDay = salaryDayOn(a, OCT_29);

        PayrollCreditDetailView detail = creditQueries.get(adjustment);

        PayrollCreditView credit = detail.credit();
        assertThat(credit.creditType()).isEqualTo(CreditType.MONTH_END_ADJUSTMENT);
        assertThat(credit.creditDate()).as("the window's last day").isEqualTo(OCT_31);
        assertThat(credit.attendanceId()).as("a month line has no attendance row").isNull();
        assertThat(credit.payrollMonth()).isEqualTo(OCTOBER);
        assertThat(credit.status()).isEqualTo(PayrollCreditStatus.PENDING);
        assertThat(credit.releaseKind()).isNull();
        assertThat(credit.releasedAt()).isNull();
        assertThat(credit.vacancyType()).isEqualTo(PayStructureType.SALARY);
        assertThat(credit.trial()).isFalse();
        assertThat(credit.grossAmount()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(credit.netAmount()).as("net = gross (rule R10)").isEqualByComparingTo(EXAMPLE_4);
        assertThat(Arrays.asList(credit.workerStatutoryTotal(), credit.companyStatutoryTotal(), credit.fundTotal(),
                credit.totalDeductionsApplied(), credit.minWageTopUp()))
                .as("statutory, fund, deductions and top-up")
                .allSatisfy(amount -> assertThat(amount).isEqualByComparingTo(ZERO));
        assertThat(credit.belowMinimumWage()).isFalse();
        assertThat(credit.overtimeMinutes()).isNull();
        assertThat(credit.correctsCreditId()).isNull();
        assertThat(detail.toRecover()).as("not released").isFalse();
        assertThat(detail.payrollCorrectionId()).isNull();
        assertThat(detail.correction()).isNull();
        assertThat(detail.original()).isNull();
        assertThat(detail.corrections()).as("a later change posts a new difference row, never a correction of this")
                .isEmpty();
        assertThat(detail.statutory()).isEmpty();
        assertThat(detail.deductions()).isEmpty();
        assertThat(detail.versions()).as("the versions of the month's latest Salary day (29 Oct)")
                .isEqualTo(creditQueries.get(latestSalaryDay).versions());
        assertThat(detail.earnings()).singleElement().satisfies(line -> {
            assertThat(line.payComponentId()).isNull();
            assertThat(line.name()).isNull();
            assertThat(line.payslipName()).isNull();
            assertThat(line.kind()).isNull();
            assertThat(line.section()).isEqualTo(PaySection.PAY_RATE_BREAKUP);
            assertThat(line.lineKind()).isEqualTo(EarningLineKind.MONTH_END_ADJUSTMENT);
            assertThat(line.insidePayRate()).isTrue();
            assertThat(line.extraPayPart()).isFalse();
            assertThat(line.goesTo()).isEqualTo(PayDestination.WALLET);
            assertThat(line.amount()).isEqualByComparingTo(EXAMPLE_4);
        });

        MonthEndAdjustmentView block = detail.monthEndAdjustment();
        assertThat(block).as("the monthEndAdjustment block").isNotNull();
        assertThat(block.workMonth()).isEqualTo(OCTOBER);
        assertThat(block.trigger()).isEqualTo(MonthEndAdjustmentTrigger.WALK);
        assertThat(block.salary()).isEqualByComparingTo(SALARY);
        assertThat(block.daysInMonth()).isEqualTo(31);
        assertThat(block.fixedDays()).isEqualTo(FIXED_DAYS);
        assertThat(block.absenceDivisor()).isEqualTo(FIXED_DAYS);
        assertThat(block.employedDays()).isEqualTo(31);
        assertThat(block.unpaidAbsenceDates()).containsExactly(OCT_30, OCT_31);
        assertThat(block.paidLeaveDates()).isEmpty();
        assertThat(block.waitingDates()).isEmpty();
        assertThat(block.paidSalary()).as("the Pay Rate Breakup the 29 Salary days paid to the wallet")
                .isEqualByComparingTo(storedSalaryDayPayRate(a, OCTOBER));
        assertThat(block.formulaAdjustment()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(block.floorApplied()).isFalse();
        assertThat(block.target()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(block.postedBefore()).isEqualByComparingTo(ZERO);
        assertThat(block.difference()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(detail.snapshot().path("kind").asString()).isEqualTo("MONTH_END_ADJUSTMENT");
        assertThat(detail.snapshot().path("salarySource").asString()).isEqualTo("LATEST_SALARY_DAY");
        assertThat(detail.snapshot().path("salaryCreditId").asString()).isEqualTo(latestSalaryDay.toString());
        assertThat(creditQueries.get(latestSalaryDay).monthEndAdjustment()).as("a Salary day has no block").isNull();

        assertThat(creditQueries.list(workerCredits(a, Set.of(CreditType.MONTH_END_ADJUSTMENT)), PAGE).content())
                .extracting(PayrollCreditView::id).containsExactly(adjustment);
        assertThat(creditQueries.list(workerCredits(a, Set.of(CreditType.SALARY_DAY)), PAGE).content())
                .hasSize(29).extracting(PayrollCreditView::creditType).containsOnly(CreditType.SALARY_DAY);
        assertThat(creditQueries.list(workerCredits(a, null), PAGE).totalElements()).as("unfiltered").isEqualTo(30);

        JsonNode page = data(get(CREDITS).param("workerId", a.workerId().toString())
                .param("creditTypes", "MONTH_END_ADJUSTMENT"), admin(VIEW_CREDITS));
        assertThat(count(page, "totalElements")).isEqualTo(1);
        JsonNode listed = page.path("content").path(0);
        assertThat(text(listed, "id")).isEqualTo(adjustment.toString());
        assertThat(text(listed, "creditType")).isEqualTo("MONTH_END_ADJUSTMENT");
        assertThat(text(listed, "creditDate")).isEqualTo("2026-10-31");
        assertThat(text(listed, "payrollMonth")).isEqualTo("2026-10");
        assertThat(text(listed, "status")).isEqualTo("PENDING");
        assertThat(decimal(listed, "grossAmount")).isEqualByComparingTo(EXAMPLE_4);
        assertAbsent(listed, "attendanceId");

        JsonNode shown = data(get(CREDITS + "/" + adjustment), admin(VIEW_CREDITS));
        JsonNode shownBlock = shown.path("monthEndAdjustment");
        assertThat(text(shownBlock, "workMonth")).isEqualTo("2026-10");
        assertThat(text(shownBlock, "trigger")).isEqualTo("WALK");
        assertThat(count(shownBlock, "fixedDays")).isEqualTo(FIXED_DAYS);
        assertThat(count(shownBlock, "absenceDivisor")).isEqualTo(FIXED_DAYS);
        JsonNode unpaid = shownBlock.path("unpaidAbsenceDates");
        assertThat(unpaid.size()).isEqualTo(2);
        assertThat(unpaid.path(0).asString()).isEqualTo("2026-10-30");
        assertThat(unpaid.path(1).asString()).isEqualTo("2026-10-31");
        assertThat(flag(shownBlock, "floorApplied")).isFalse();
        assertThat(decimal(shownBlock, "postedBefore")).isEqualByComparingTo(ZERO);
        assertThat(decimal(shownBlock, "difference")).isEqualByComparingTo(EXAMPLE_4);
        assertThat(flag(shown, "toRecover")).isFalse();
        assertThat(shown.path("earnings").size()).isEqualTo(1);
        JsonNode shownLine = shown.path("earnings").path(0);
        assertThat(text(shownLine, "lineKind")).isEqualTo("MONTH_END_ADJUSTMENT");
        assertAbsent(shownLine, "payComponentId", "name", "payslipName", "kind");
        assertThat(shown.path("corrections").size()).isZero();
        assertAbsent(data(get(CREDITS + "/" + latestSalaryDay), admin(VIEW_CREDITS)), "monthEndAdjustment");
    }

    // ============================================================================= late difference and calendars

    /**
     * A difference posted after its month was released (plan §18 AU, rule R8). October ends with 12 and 13 Oct unpaid
     * and 20 and 31 Oct still waiting for a decision: its adjustment is Example 4's −248.138958. 31 Oct is then
     * credited (after the adjustment dated on it), November is worked with 2 Nov unpaid, and October is released. 20
     * Oct then turns out an unpaid absence: October's figure moves to −372.208437, and the difference −124.069479 is
     * posted dated 31 Oct but paid in November, the first month not released. November's own adjustment follows.
     *
     * <ul>
     *   <li>November's pay slip: after the component rows, "Month-end adjustment (Oct 2026)" −124.07, then "Month-end
     *       adjustment (Nov 2026)" −102.56, oldest work month first (also over HTTP, with each row's work month).</li>
     *   <li>October's pay slip keeps only its own row (−248.14). Released with its month, that negative row is not
     *       "to recover": the release netted it (rule R14 covers an adjustment released at the exit or paid in a later
     *       month).</li>
     *   <li>The salary sheets: October 28 days, November 29 (the late row dated 31 Oct adds no day); November's one
     *       adjustment row adds both rows paid in it (−226.63).</li>
     *   <li>The earning calendars, by work date: October's 31 Oct lists its Salary day (credited after the first
     *       adjustment), then the two adjustments by number, the second paid in November; November's lists its own
     *       adjustment last on 30 Nov, after that day's Salary day, and not the late October row.</li>
     * </ul>
     */
    @Test
    void aLateDifference_isPaidInTheNextMonth_namedAfterTheMonthItAdjusts_andTheCalendarsListAdjustmentsLast()
            throws Exception {
        Company company = fx.newCompany();
        fixedMonthDays(OCTOBER, NOVEMBER);
        Assignment a = salary(company, NOV_30);

        creditSalaryDays(a, OCT_1, OCT_31, Set.of(OCT_12, OCT_13, OCT_20, OCT_31));
        UUID first = posted(a, OCTOBER, MonthEndAdjustmentTrigger.WALK, List.of(OCT_12, OCT_13),
                List.of(OCT_20, OCT_31), EXAMPLE_4);
        creditSalaryDays(a, OCT_31, OCT_31, Set.of());
        creditSalaryDays(a, NOV_1, NOV_30, Set.of(NOV_2));
        monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId());
        UUID late = posted(a, OCTOBER, MonthEndAdjustmentTrigger.CORRECTION, List.of(OCT_12, OCT_13, OCT_20), List.of(),
                LATE_DIFFERENCE);
        UUID november = posted(a, NOVEMBER, MonthEndAdjustmentTrigger.WALK, List.of(NOV_2), List.of(),
                NOVEMBER_ADJUSTMENT);

        // ---- the saved rows
        CreditRow firstRow = fx.credit(first);
        assertThat(firstRow.status()).as("released with its month").isEqualTo("RELEASED");
        assertThat(firstRow.releaseKind()).isEqualTo("MONTH_RELEASE");
        CreditRow lateRow = fx.credit(late);
        assertThat(lateRow.date()).as("dated in the month it adjusts").isEqualTo(OCT_31);
        assertThat(lateRow.payrollMonth()).as("paid in the first month not released").isEqualTo(NOV_1);
        assertThat(lateRow.status()).isEqualTo("PENDING");
        assertThat(adjustmentSeq(late)).as("October's second adjustment").isEqualTo(2);
        assertThat(adjustmentSeq(november)).as("November's first").isEqualTo(1);
        assertThat(creditQueries.get(first).monthEndAdjustment().waitingDates()).containsExactly(OCT_20, OCT_31);
        PayrollCreditDetailView lateDetail = creditQueries.get(late);
        assertThat(lateDetail.credit().payrollMonth()).isEqualTo(NOVEMBER);
        assertThat(lateDetail.monthEndAdjustment()).satisfies(block -> {
            assertThat(block.workMonth()).isEqualTo(OCTOBER);
            assertThat(block.trigger()).isEqualTo(MonthEndAdjustmentTrigger.CORRECTION);
            assertThat(block.unpaidAbsenceDates()).containsExactly(OCT_12, OCT_13, OCT_20);
            assertThat(block.waitingDates()).isEmpty();
            assertThat(block.target()).isEqualByComparingTo(THREE_ABSENCES);
            assertThat(block.postedBefore()).isEqualByComparingTo(EXAMPLE_4);
            assertThat(block.difference()).isEqualByComparingTo(LATE_DIFFERENCE);
        });
        assertThat(lateDetail.snapshot().path("salarySource").asString()).as("the salary of the month's first row")
                .isEqualTo("FIRST_ADJUSTMENT");

        // ---- November's pay slip: the late October row, then November's own, after every component row
        PayslipView novemberSlip = reports.payslip(a.workerId(), NOVEMBER);
        List<EarningAmountView> rows = novemberSlip.earnings();
        int n = rows.size();
        assertThat(rows.subList(0, n - 2)).as("the component rows first").extracting(EarningAmountView::lineKind)
                .containsOnly(EarningLineKind.COMPONENT);
        assertThat(rows.subList(n - 2, n))
                .extracting(EarningAmountView::name, EarningAmountView::workMonth, row -> row.amount().toPlainString())
                .containsExactly(tuple("Month-end adjustment (Oct 2026)", OCTOBER, "-124.07"),
                        tuple("Month-end adjustment (Nov 2026)", NOVEMBER, "-102.56"));
        assertThat(rows.subList(n - 2, n)).allSatisfy(row -> {
            assertThat(row.lineKind()).isEqualTo(EarningLineKind.MONTH_END_ADJUSTMENT);
            assertThat(row.payComponentId()).isNull();
            assertThat(row.section()).isEqualTo(PaySection.PAY_RATE_BREAKUP);
            assertThat(row.goesTo()).isEqualTo(PayDestination.WALLET);
        });
        RulePFigures novemberFigures = RulePFigures.of(jdbc, a.workerId(), a.companyId(), NOVEMBER.atDay(1));
        assertThat(novemberSlip.totalGross()).isEqualByComparingTo(novemberFigures.gross());
        assertThat(novemberSlip.totalNet()).isEqualByComparingTo(novemberFigures.net());
        assertThat(novemberSlip.toRecover()).isEqualByComparingTo(ZERO);
        assertThat(novemberSlip.lineItems()).extracting(PayrollCreditView::id).as("29 Salary days and two adjustments")
                .hasSize(31).contains(late, november);

        JsonNode shownRows = data(get(PAYSLIP).param("workerId", a.workerId().toString()).param("month", "2026-11"),
                admin(VIEW_REPORTS)).path("earnings");
        JsonNode shownLate = shownRows.path(shownRows.size() - 2);
        assertThat(text(shownLate, "name")).isEqualTo("Month-end adjustment (Oct 2026)");
        assertThat(text(shownLate, "workMonth")).isEqualTo("2026-10");
        assertThat(decimal(shownLate, "amount")).isEqualByComparingTo("-124.07");
        JsonNode shownNovember = shownRows.path(shownRows.size() - 1);
        assertThat(text(shownNovember, "workMonth")).isEqualTo("2026-11");
        assertThat(decimal(shownNovember, "amount")).isEqualByComparingTo("-102.56");

        // ---- October's pay slip: its own row only
        PayslipView octoberSlip = reports.payslip(a.workerId(), OCTOBER);
        assertThat(octoberSlip.earnings()).filteredOn(row -> row.lineKind() == EarningLineKind.MONTH_END_ADJUSTMENT)
                .extracting(EarningAmountView::name, row -> row.amount().toPlainString())
                .containsExactly(tuple("Month-end adjustment (Oct 2026)", "-248.14"));
        assertThat(octoberSlip.lineItems()).extracting(PayrollCreditView::id).as("28 Salary days and one adjustment")
                .hasSize(29).contains(first).doesNotContain(late);
        // Rule R14: released with its own month, the negative row was netted in that release, so nothing is owed back.
        assertThat(octoberSlip.toRecover()).isEqualByComparingTo(ZERO);

        // ---- the salary sheets
        SalarySheetRowView octoberSheet = sheetRow(company, OCTOBER, a.workerId());
        assertThat(octoberSheet.creditDaysCount()).as("the 28 Salary days paid in October").isEqualTo(28);
        assertThat(octoberSheet.earnings()).last().satisfies(row -> {
            assertThat(row.name()).isEqualTo("Month-end adjustment");
            assertThat(row.amount()).isEqualByComparingTo("-248.14");
        });
        SalarySheetRowView novemberSheet = sheetRow(company, NOVEMBER, a.workerId());
        assertThat(novemberSheet.creditDaysCount()).as("November's 29 Salary days; the late row adds no day")
                .isEqualTo(29);
        assertThat(novemberSheet.earnings()).filteredOn(row -> row.lineKind() == EarningLineKind.MONTH_END_ADJUSTMENT)
                .singleElement().satisfies(row -> {
                    assertThat(row.name()).isEqualTo("Month-end adjustment");
                    assertThat(row.workMonth()).isNull();
                    assertThat(row.amount()).as("−124.069479 − 102.564103, rounded once").isEqualByComparingTo(
                            "-226.63");
                });
        assertThat(novemberSheet.earnings()).last().extracting(EarningAmountView::lineKind)
                .isEqualTo(EarningLineKind.MONTH_END_ADJUSTMENT);

        // ---- the earning calendars, by work date
        List<EarningCalendarRowView> october = reports.earningCalendar(a.workerId(), OCTOBER);
        assertThat(october).as("October's 28 Salary days and its two adjustments").hasSize(30);
        assertThat(october.subList(0, 27)).extracting(EarningCalendarRowView::jobType)
                .containsOnly(CreditType.SALARY_DAY);
        assertThat(october.subList(27, 30))
                .extracting(EarningCalendarRowView::creditDate, EarningCalendarRowView::jobType,
                        EarningCalendarRowView::creditId, EarningCalendarRowView::payrollMonth,
                        EarningCalendarRowView::status)
                .as("31 Oct: the Salary day credited after the first adjustment, then the adjustments by number")
                .containsExactly(
                        tuple(OCT_31, CreditType.SALARY_DAY, salaryDayOn(a, OCT_31), OCTOBER,
                                PayrollCreditStatus.RELEASED),
                        tuple(OCT_31, CreditType.MONTH_END_ADJUSTMENT, first, OCTOBER, PayrollCreditStatus.RELEASED),
                        tuple(OCT_31, CreditType.MONTH_END_ADJUSTMENT, late, NOVEMBER, PayrollCreditStatus.PENDING));
        assertThat(october.subList(28, 30)).allSatisfy(row -> {
            assertThat(row.correction()).isFalse();
            assertThat(row.correctsCreditId()).isNull();
            assertThat(row.workerStatutory()).isEmpty();
        });
        assertThat(october.get(29).gross()).isEqualByComparingTo(LATE_DIFFERENCE);

        List<EarningCalendarRowView> novemberDays = reports.earningCalendar(a.workerId(), NOVEMBER);
        assertThat(novemberDays).as("November's 29 Salary days and its adjustment; the late row is October's")
                .hasSize(30).extracting(EarningCalendarRowView::creditId).doesNotContain(late);
        assertThat(novemberDays.subList(28, 30))
                .extracting(EarningCalendarRowView::creditDate, EarningCalendarRowView::jobType,
                        EarningCalendarRowView::creditId)
                .containsExactly(tuple(NOV_30, CreditType.SALARY_DAY, salaryDayOn(a, NOV_30)),
                        tuple(NOV_30, CreditType.MONTH_END_ADJUSTMENT, november));
    }

    // ================================================================================================ the preview

    /**
     * The Month days preview (rule R15): moving to Fixed ends with the new note after the worked example, and the old
     * "Phase 2" sentence is gone. Moving back to Calendar has no note (checked in a transaction rolled back, after
     * scheduling Fixed in it, so nothing is saved).
     */
    @Test
    void theMonthDaysPreview_ofFixed_endsWithTheNewNote_andBackToCalendarHasNone() {
        LocalDate first = LocalDate.now(clock).withDayOfMonth(1).plusMonths(1);
        int monthDaysRowsBefore = monthDaysRowCount();

        PayrollSettingPreviewView fixed = settings.preview(monthDays(FIXED_26, first, null));

        assertThat(fixed.displayBefore()).isEqualTo("Calendar (28–31)");
        assertThat(fixed.displayAfter()).isEqualTo("Fixed: 26 days");
        assertThat(fixed.text())
                .startsWith("Impact preview (example): Calendar (28–31) → Fixed: 26 days. Applies from "
                        + PayText.date(first) + " for all companies")
                .endsWith(" Example (salary ₹20,000, 31-day month, 2 unpaid absences): ₹18,709.68 now → ₹18,461.54. "
                        + FIXED_NOTE)
                .doesNotContain("Phase 2");

        TransactionTemplate rolledBack = new TransactionTemplate(transactionManager);
        String backToCalendar = rolledBack.execute(tx -> {
            tx.setRollbackOnly();
            settings.schedule(monthDays(FIXED_26, first, MONTH_DAYS_REASON));
            return settings.preview(monthDays(CALENDAR, first.plusMonths(1), null)).text();
        });

        assertThat(backToCalendar).contains("Fixed: 26 days → Calendar (28–31)")
                .endsWith("₹18,461.54 now → ₹18,709.68.")
                .doesNotContain(FIXED_NOTE);
        assertThat(monthDaysRowCount()).as("the rolled-back change saved nothing").isEqualTo(monthDaysRowsBefore);
    }

    // ================================================================================================== scenarios

    /**
     * Example 4's month before its adjustment (October 2026 with Fixed 26): a ₹20,000 Salary worker employed all month
     * at {@code company}, absent (unpaid) on Fri 30 and Sat 31 Oct, so 1 to 29 Oct are credited: 25 worked days and
     * the 4 Sundays paid off.
     */
    private Assignment example4Days(Company company) {
        fixedMonthDays(OCTOBER, OCTOBER);
        Assignment a = salary(company, OCT_31);
        creditSalaryDays(a, OCT_1, OCT_29, Set.of());
        return a;
    }

    /** Example 4's adjustment, as the walk posts it at the month's end: 30 and 31 Oct unpaid, nothing waiting. */
    private UUID postExample4(Assignment a) {
        return posted(a, OCTOBER, MonthEndAdjustmentTrigger.WALK, List.of(OCT_30, OCT_31), List.of(), EXAMPLE_4);
    }

    /** A ₹20,000 Salary assignment from 1 Oct to {@code end} for a new worker: no overtime, no trial. */
    private Assignment salary(Company company, LocalDate end) {
        return fx.assign(fx.newWorker(), company, VacancyType.SALARY, SALARY, OCT_1, end, false, null, null, false);
    }

    /**
     * Credits each day from {@code from} to {@code to} except {@code skipped}, as the sweep hands it to payroll: a
     * Sunday (the week-off) as a Salary paid day off with no attendance row, any other day as a whole 09:00-18:00
     * PRESENT day with its row. Each makes exactly one SALARY_DAY credit.
     */
    private void creditSalaryDays(Assignment a, LocalDate from, LocalDate to, Set<LocalDate> skipped) {
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            if (skipped.contains(d)) {
                continue;
            }
            PayrollIngestionRequest day = d.getDayOfWeek() == DayOfWeek.SUNDAY
                    ? CreditTestFixture.request(a, false, Trial.NONE, Day.paidDayOff(d))
                    : fx.workedDay(a, d, fx.present(a, d, SHIFT_START, SHIFT_END, null), SHIFT_START, SHIFT_END);
            assertThat(ingestion.ingestDay(day)).as("the Salary day credit of %s", d).isEqualTo(1);
        }
    }

    /**
     * Posts the month's adjustment through payroll's entry point, in a new READ COMMITTED transaction, with the facts
     * of a whole month (no paid leave), and checks it was posted for {@code expected}.
     *
     * @return the adjustment credit's id
     */
    private UUID posted(Assignment a, YearMonth month, MonthEndAdjustmentTrigger trigger,
                        List<LocalDate> unpaidAbsences, List<LocalDate> waiting, BigDecimal expected) {
        SalaryMonthFacts facts = new SalaryMonthFacts(month.atDay(1), month.atEndOfMonth(), unpaidAbsences, List.of(),
                waiting);
        MonthEndAdjustmentResult result = monthTransaction.execute(tx ->
                ingestion.postMonthEndAdjustment(a.applicationId(), month, trigger, () -> facts));
        assertThat(result).as("the adjustment of %s", month).isNotNull();
        assertThat(result.outcome()).as("the adjustment of %s", month)
                .isEqualTo(MonthEndAdjustmentResult.Outcome.POSTED);
        assertThat(result.difference()).as("the adjustment of %s", month).isEqualByComparingTo(expected);
        return result.creditId();
    }

    private static PayrollCreditSearchCriteria workerCredits(Assignment a, Set<CreditType> creditTypes) {
        return new PayrollCreditSearchCriteria(a.companyId(), a.workerId(), null, creditTypes, null, null, null, null,
                null);
    }

    private ScheduleSettingChangeCommand monthDays(String value, LocalDate effectiveFrom, String reason) {
        return new ScheduleSettingChangeCommand(PayrollSettingKey.MONTH_DAYS, JSON.readTree(value), effectiveFrom,
                reason);
    }

    // ================================================================================================= Month days

    /**
     * Puts Fixed 26 Month days in force from the 1st of {@code first} to the end of {@code last}: a FIXED row (26 in
     * {@code value_number}) from the 1st of {@code first} and a CALENDAR row again from the 1st of the month after
     * {@code last}, written with SQL. Rows a crashed run of this class left behind are deleted first. Fails when
     * another live Month days row takes effect in those months or on the day after them: it would change what the test
     * reads, or clash with the one-live-row-per-date index.
     */
    private void fixedMonthDays(YearMonth first, YearMonth last) {
        jdbc.update("DELETE FROM payroll_setting WHERE setting_key = 'MONTH_DAYS' AND reason = ?", MONTH_DAYS_REASON);
        LocalDate from = first.atDay(1);
        LocalDate calendarAgain = last.plusMonths(1).atDay(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payroll_setting WHERE setting_key = 'MONTH_DAYS'"
                        + " AND status = 'ACTIVE' AND effective_from BETWEEN ? AND ?", Integer.class, from,
                calendarAgain))
                .as("another live MONTH_DAYS row takes effect between %s and %s: delete it before running this test",
                        from, calendarAgain)
                .isZero();
        monthDaysRows.add(insertMonthDays("FIXED", BigDecimal.valueOf(FIXED_DAYS), from));
        monthDaysRows.add(insertMonthDays("CALENDAR", null, calendarAgain));
    }

    private UUID insertMonthDays(String mode, BigDecimal days, LocalDate effectiveFrom) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO payroll_setting (id, setting_key, value_number, value_text, value_json,"
                        + " effective_from, status, reason, created_at, updated_at, created_by, version)"
                        + " VALUES (?, 'MONTH_DAYS', ?, ?, NULL, ?, 'ACTIVE', ?, now(), now(),"
                        + " 'month-end-reports-it', 0)",
                id, new SqlParameterValue(Types.NUMERIC, days), mode, effectiveFrom, MONTH_DAYS_REASON);
        return id;
    }

    /** Deletes the Month days rows {@link #fixedMonthDays} wrote. */
    private void deleteMonthDays() {
        try {
            for (UUID id : monthDaysRows) {
                jdbc.update("DELETE FROM payroll_setting WHERE id = ?", id);
            }
        } finally {
            monthDaysRows.clear();
        }
    }

    private int monthDaysRowCount() {
        return jdbc.queryForObject("SELECT count(*) FROM payroll_setting WHERE setting_key = 'MONTH_DAYS'",
                Integer.class);
    }

    // ==================================================================================================== reading

    /** The company's salary sheet row for the month: the test's one worker. */
    private SalarySheetRowView sheetRow(Company company, YearMonth month, UUID workerId) {
        List<SalarySheetRowView> rows = reports.salarySheet(company.id(), month);
        assertThat(rows).extracting(SalarySheetRowView::workerId).as("the company's one worker")
                .containsExactly(workerId);
        return rows.get(0);
    }

    /** The assignment's one Salary day credit of {@code date}. */
    private UUID salaryDayOn(Assignment a, LocalDate date) {
        List<UUID> ids = fx.credits(a.applicationId()).stream()
                .filter(c -> c.date().equals(date) && c.type().equals(CreditType.SALARY_DAY.name()))
                .map(CreditRow::id)
                .toList();
        assertThat(ids).as("the Salary day credit of %s", date).hasSize(1);
        return ids.get(0);
    }

    private int adjustmentSeq(UUID creditId) {
        return jdbc.queryForObject("SELECT adjustment_seq FROM payroll_credit WHERE id = ?", Integer.class, creditId);
    }

    /** The saved gross of the assignment's payable credits paid in {@code month}. */
    private BigDecimal storedGross(Assignment a, YearMonth month) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(c.gross_amount), 0) FROM payroll_credit c" + PAYABLE_IN_MONTH,
                BigDecimal.class, a.applicationId(), month.atDay(1));
    }

    /** The saved gross of the assignment's payable credits of one type paid in {@code month}. */
    private BigDecimal storedGross(Assignment a, YearMonth month, CreditType type) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(c.gross_amount), 0) FROM payroll_credit c" + PAYABLE_IN_MONTH
                + " AND c.credit_type = ?", BigDecimal.class, a.applicationId(), month.atDay(1), type.name());
    }

    /** The saved net of the assignment's payable credits paid in {@code month}. */
    private BigDecimal storedNet(Assignment a, YearMonth month) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(c.net_amount), 0) FROM payroll_credit c" + PAYABLE_IN_MONTH,
                BigDecimal.class, a.applicationId(), month.atDay(1));
    }

    /** The saved net of the assignment's payable credits of one type paid in {@code month}. */
    private BigDecimal storedNet(Assignment a, YearMonth month, CreditType type) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(c.net_amount), 0) FROM payroll_credit c" + PAYABLE_IN_MONTH
                + " AND c.credit_type = ?", BigDecimal.class, a.applicationId(), month.atDay(1), type.name());
    }

    /** The saved earning lines of one section on the assignment's payable credits paid in {@code month}, summed. */
    private BigDecimal storedSection(Assignment a, YearMonth month, PaySection section) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(e.amount), 0) FROM payroll_credit_earning e"
                        + " JOIN payroll_credit c ON c.id = e.payroll_credit_id" + PAYABLE_IN_MONTH
                        + " AND e.section = ?", BigDecimal.class, a.applicationId(), month.atDay(1), section.name());
    }

    /**
     * The saved component lines of the assignment's payable credits paid in {@code month}, summed per component and
     * destination (the pay slip's grouping), keyed {@code "componentId|WALLET"} or {@code "componentId|FUND"}.
     */
    private Map<String, BigDecimal> storedComponentSums(Assignment a, YearMonth month) {
        Map<String, BigDecimal> sums = new HashMap<>();
        for (Map<String, Object> row : jdbc.queryForList("SELECT e.pay_component_id, e.goes_to, SUM(e.amount) AS amount"
                        + " FROM payroll_credit_earning e JOIN payroll_credit c ON c.id = e.payroll_credit_id"
                        + PAYABLE_IN_MONTH + " AND e.line_kind = 'COMPONENT' GROUP BY e.pay_component_id, e.goes_to",
                a.applicationId(), month.atDay(1))) {
            sums.put(row.get("pay_component_id") + "|" + row.get("goes_to"), (BigDecimal) row.get("amount"));
        }
        return sums;
    }

    /** What the month's Salary days paid to the wallet from the salary: their saved Pay Rate Breakup lines (R6). */
    private BigDecimal storedSalaryDayPayRate(Assignment a, YearMonth month) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(e.amount), 0) FROM payroll_credit_earning e"
                        + " JOIN payroll_credit c ON c.id = e.payroll_credit_id WHERE c.vacancy_application_id = ?"
                        + " AND c.credit_date BETWEEN ? AND ? AND c.credit_type = 'SALARY_DAY'"
                        + " AND e.section = 'PAY_RATE_BREAKUP' AND e.goes_to = 'WALLET'",
                BigDecimal.class, a.applicationId(), month.atDay(1), month.atEndOfMonth());
    }

    // ======================================================================================================= HTTP

    /**
     * The fixture's admin (real and active, so the session filter lets the request through) signed in with a token
     * that carries only {@code permissions}, as the login would issue it: its subject, its security version and its
     * authorities claim, read by the application's own converter.
     */
    private RequestPostProcessor admin(String... permissions) {
        Integer securityVersion = jdbc.queryForObject("SELECT security_version FROM admin_user WHERE id = ?",
                Integer.class, fx.adminId());
        Instant now = Instant.now();
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject(fx.adminId().toString())
                .claim("sv", securityVersion)
                .claim("super_admin", false)
                .claim("authorities", List.of(permissions))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .build();
        return SecurityMockMvcRequestPostProcessors.authentication(jwtAuthenticationConverter.convert(jwt));
    }

    /** Sends {@code request} as {@code who}, expects 200 with the success envelope, and returns its {@code data}. */
    private JsonNode data(MockHttpServletRequestBuilder request, RequestPostProcessor who) throws Exception {
        MvcResult result = mvc.perform(request.with(who))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isString()).as("%s is a string in %s", field, node).isTrue();
        return value.stringValue();
    }

    private static BigDecimal decimal(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isNumber()).as("%s is a number in %s", field, node).isTrue();
        return value.decimalValue();
    }

    private static long count(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isIntegralNumber()).as("%s is a whole number in %s", field, node).isTrue();
        return value.longValue();
    }

    private static boolean flag(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isBoolean()).as("%s is true or false in %s", field, node).isTrue();
        return value.booleanValue();
    }

    /** The fields are left out (empty fields aren't written) or null. */
    private static void assertAbsent(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode value = node.path(field);
            assertThat(value.isMissingNode() || value.isNull()).as("%s is left out of %s", field, node).isTrue();
        }
    }
}
