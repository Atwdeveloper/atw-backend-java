package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.MonthReleaseAllView;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseView;
import in.anytimework.atwbackend.payroll.application.PayrollMonthOverviewRowView;
import in.anytimework.atwbackend.payroll.application.PayrollReportService;
import in.anytimework.atwbackend.payroll.application.PayslipView;
import in.anytimework.atwbackend.payroll.application.SalarySheetRowView;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.payroll.monthend.application.MonthFiguresStatus;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorType;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.IST;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Step 1i end to end on the local {@code atw_test} Postgres (plan §18 AJ-20, AR-1 to AR-7, AR-12): Salary pay waits
 * PENDING for its month's release while Daily pay is RELEASED at once; "Release last month" releases a company's
 * month by the admin (every PENDING credit becomes RELEASED, kind MONTH_RELEASE, in one UPDATE that moves each version
 * on once), a repeat changes nothing, and a Salary day credited later in the released month starts RELEASED; "Close
 * fully" needs the month released and its billing day come, touches no credit, and sends a later day to the next
 * month, PENDING there; the release for every company releases each company not released yet (a Daily-only one too)
 * and counts the ones already released. The month view, the overview, the pay slip and the salary sheet show the
 * Pending / Released split throughout, the same figures on every screen.
 *
 * <p>The data comes from {@link CreditTestFixture} (October 2026, its own companies, so each test's month closes are
 * its own); attendance is inserted with SQL and payroll called directly, so nothing runs in the background. The
 * billing-day rule depends on "today": that one case swaps the service's clock for a fixed one (restored after it),
 * since the application clock is the system's. Not {@code @Transactional}: the release-for-every-company runs each
 * company in a transaction of its own; {@link CreditTestFixture#cleanUp()} deletes the test's rows.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SalaryReleaseIntegrationTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final LocalDate OCT_2 = LocalDate.of(2026, 10, 2);
    private static final LocalDate OCT_3 = LocalDate.of(2026, 10, 3);
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");
    private static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollMonthCloseService monthCloses;
    @Autowired
    private PayrollReportService reports;
    @Autowired
    private PayrollCreditRepository payrollCredits;
    @Autowired
    private PayrollSettingLookup settings;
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

    /**
     * One company, a Salary worker (₹20,000 a month) and a Daily worker (₹1,000 a day) in October: the Salary days wait
     * PENDING, the Daily day is RELEASED at once. The admin's release makes the Salary days RELEASED with the month
     * (version moved on once, the admin on the close row), a second release changes nothing, and a Salary day credited
     * afterwards starts RELEASED. Every screen shows the same Pending / Released figures before and after.
     */
    @Test
    void theAdminsRelease_releasesTheMonthsPendingSalaryPayOnce_andALaterDayStartsReleased() {
        Company company = fx.newCompany();
        Assignment salary = fx.assign(fx.newWorker(), company, VacancyType.SALARY, MONTHLY_SALARY, OCT_1, OCT_31,
                false, null, null, false);
        Assignment daily = fx.assign(fx.newWorker(), company, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false,
                null, null, false);
        creditWorkedDay(salary, OCT_1);
        creditWorkedDay(salary, OCT_2);
        CreditRow dailyDay = creditWorkedDay(daily, OCT_1);

        // ---- Before the release: Salary pay PENDING, Daily pay RELEASED at once.
        assertThat(fx.credits(salary.applicationId())).hasSize(2).allSatisfy(c -> {
            assertThat(c.status()).isEqualTo("PENDING");
            assertThat(c.vacancyType()).isEqualTo("SALARY");
            assertThat(c.releaseKind()).isNull();
            assertThat(c.releasedAt()).isNull();
            assertThat(c.payrollMonth()).isEqualTo(OCT_1);
        });
        assertThat(dailyDay.status()).isEqualTo("RELEASED");
        assertThat(dailyDay.vacancyType()).isEqualTo("DAILY");
        assertThat(dailyDay.releaseKind()).isEqualTo("AT_ONCE");
        assertThat(dailyDay.releasedAt()).isNotNull();

        PayrollMonthCloseView before = monthCloses.get(company.id(), OCTOBER);
        assertThat(before.state()).isEqualTo(PayrollMonthCloseState.OPEN);
        assertThat(before.id()).as("nobody released October: no close row").isNull();
        assertThat(before.pendingNet()).isEqualByComparingTo(monthFigure(netOf(salary.workerId(), "PENDING")));
        assertThat(before.releasedNet()).isEqualByComparingTo(monthFigure(netOf(daily.workerId(), "RELEASED")));
        assertThat(before.pendingCredits()).isEqualTo(2);
        assertSameOnTheOverview(company, before);
        assertThat(monthCloses.list(OCTOBER, PayrollMonthCloseState.OPEN, PageRequest.of(0, 500)).content())
                .extracting(PayrollMonthOverviewRowView::companyId).as("OPEN also matches no close row")
                .contains(company.id());
        // What the nightly release and the release for every company would pick (real rows through the projections).
        assertThat(payrollCredits.findCompanyMonthsDueForRelease(OCT_1)).as("due: October holds Pending pay")
                .anySatisfy(due -> {
                    assertThat(due.getCompanyId()).isEqualTo(company.id());
                    assertThat(due.getPayrollMonth()).isEqualTo(OCT_1);
                });
        assertThat(payrollCredits.findCompaniesWithUnreleasedMonth(OCT_1)).contains(company.id());

        Map<UUID, Long> salaryVersions = versions(salary.applicationId());
        Map<UUID, Long> dailyVersions = versions(daily.applicationId());

        // ---- The admin releases October.
        PayrollMonthCloseView released = monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId());

        assertThat(released.changed()).isTrue();
        assertThat(released.creditsReleased()).isEqualTo(2);
        assertThat(released.state()).isEqualTo(PayrollMonthCloseState.EARNINGS_CLOSED);
        assertThat(released.earningsClosedBy()).isEqualTo(new ActorRef(fx.adminId(), "Credit IT Actor",
                ActorType.ADMIN));
        assertThat(released.pendingNet()).isEqualByComparingTo("0.00");
        assertThat(released.pendingCredits()).isZero();
        assertThat(released.releasedNet()).isEqualByComparingTo(before.pendingNet().add(before.releasedNet()));
        assertThat(fx.credits(salary.applicationId())).allSatisfy(c -> {
            assertThat(c.status()).isEqualTo("RELEASED");
            assertThat(c.releaseKind()).isEqualTo("MONTH_RELEASE");
            assertThat(c.releasedAt()).isNotNull();
            assertThat(c.payrollMonth()).as("released where it is paid").isEqualTo(OCT_1);
        });
        assertThat(versions(salary.applicationId())).as("each Salary credit's version moved on once")
                .isEqualTo(plusOne(salaryVersions));
        assertThat(versions(daily.applicationId())).as("the Daily credit was released already")
                .isEqualTo(dailyVersions);
        assertThat(updatedBy(salary.applicationId())).containsOnly(fx.adminId().toString());
        Map<String, Object> row = closeRow(company.id());
        assertThat(row.get("state")).isEqualTo("EARNINGS_CLOSED");
        assertThat(row.get("earnings_closed_at")).isNotNull();
        assertThat(row.get("earnings_closed_by_admin_id")).isEqualTo(fx.adminId());
        assertThat(row.get("fully_closed_at")).isNull();
        assertThat(row.get("fully_closed_by_admin_id")).isNull();
        assertThat(payrollCredits.findCompanyMonthsDueForRelease(OCT_1)).as("nothing of the company is due any more")
                .noneMatch(due -> due.getCompanyId().equals(company.id()));
        assertThat(payrollCredits.findCompaniesWithUnreleasedMonth(OCT_1)).doesNotContain(company.id());

        // ---- Releasing again (here as the System) changes nothing; the first release's actor stays.
        PayrollMonthCloseView again = monthCloses.closeEarnings(company.id(), OCTOBER, null);
        assertThat(again.changed()).isFalse();
        assertThat(again.creditsReleased()).isZero();
        assertThat(again.earningsClosedBy().id()).isEqualTo(fx.adminId());
        assertThat(versions(salary.applicationId())).isEqualTo(plusOne(salaryVersions));
        assertThat(closeRow(company.id()).get("version")).as("the close row isn't written again")
                .isEqualTo(row.get("version"));

        // ---- A Salary day credited after the release (approved late) starts RELEASED with its month.
        CreditRow lateDay = creditWorkedDay(salary, OCT_3);
        assertThat(lateDay.status()).isEqualTo("RELEASED");
        assertThat(lateDay.releaseKind()).isEqualTo("MONTH_RELEASE");
        assertThat(lateDay.releasedAt()).isNotNull();
        assertThat(lateDay.payrollMonth()).isEqualTo(OCT_1);

        // ---- Every screen: nothing Pending, all of it Released.
        PayrollMonthCloseView after = monthCloses.get(company.id(), OCTOBER);
        assertThat(after.pendingNet()).isEqualByComparingTo("0.00");
        assertThat(after.pendingCredits()).isZero();
        assertThat(after.releasedNet()).isEqualByComparingTo(monthFigure(netOf(salary.workerId(), "RELEASED"))
                .add(monthFigure(netOf(daily.workerId(), "RELEASED"))));
        assertThat(after.earningsClosedAt()).isNotNull();
        assertSameOnTheOverview(company, after);

        PayslipView slip = reports.payslip(salary.workerId(), OCTOBER);
        assertThat(slip.lineItems()).hasSize(3);
        assertThat(slip.totalPendingNet()).isEqualByComparingTo("0.00");
        // Released is the money credited; the month's round off joins it at Close fully (plan §18 AZ-13).
        assertThat(slip.totalReleasedNet()).isEqualByComparingTo(monthFigure(netOf(salary.workerId(), "RELEASED")));
        List<SalarySheetRowView> sheet = reports.salarySheet(company.id(), OCTOBER);
        assertThat(sheet).hasSize(2).allSatisfy(r -> {
            assertThat(r.pendingNet()).isEqualByComparingTo("0.00");
            assertThat(r.releasedNet()).isEqualByComparingTo(monthFigure(netOf(r.workerId(), "RELEASED")));
            assertThat(r.totalNet()).isEqualByComparingTo(r.netBeforeRounding().add(r.roundOff()));
        });
    }

    /**
     * "Close fully" (brief §2.2): refused while the month isn't released (and creates no close row), refused before
     * the month's billing day even once released, allowed from billing day 00:00 IST by the admin, touching no day's
     * credit (it freezes the month's figures and posts its ROUNDING credit, step 2c);
     * a day credited after that is paid in November, PENDING until November's release.
     */
    @Test
    void closeFully_needsTheReleaseAndTheBillingDay_touchesNoCredit_andALaterDayGoesToTheNextMonth() {
        Company company = fx.newCompany();
        Assignment salary = fx.assign(fx.newWorker(), company, VacancyType.SALARY, MONTHLY_SALARY, OCT_1, OCT_31,
                false, null, null, false);
        creditWorkedDay(salary, OCT_1);

        assertThatThrownBy(() -> monthCloses.closeFully(company.id(), OCTOBER, fx.adminId()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("October 2026 can't be fully closed yet: it hasn't been released. Release it first "
                        + "(\"Release last month\"): that closes its earnings and releases its Salary pay.");
        assertThat(closeRowCount(company.id())).as("close-fully never creates the row").isZero();

        assertThat(monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId()).creditsReleased()).isEqualTo(1);
        Map<UUID, Long> releasedVersions = versions(salary.applicationId());

        // The billing day in force (2 to 7; seeded 5): the last moment before it, then its first.
        int billingDay = settings.getNumber(PayrollSettingKey.BILLING_DAY, NOV_1).intValue();
        LocalDate billingDate = LocalDate.of(2026, 11, billingDay);
        Instant dayBefore = billingDate.minusDays(1).atTime(LocalTime.NOON).atZone(IST).toInstant();
        Instant billingDayStart = billingDate.atStartOfDay(IST).toInstant();

        assertThatThrownBy(() -> at(dayBefore, () -> monthCloses.closeFully(company.id(), OCTOBER, fx.adminId())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("October 2026 can't be fully closed before its billing day, " + DAY.format(billingDate)
                        + ": until then companies can still approve its attendance, and on billing day the system "
                        + "approves what is left.");
        assertThat(closeRow(company.id()).get("state")).isEqualTo("EARNINGS_CLOSED");

        PayrollMonthCloseView closed = at(billingDayStart,
                () -> monthCloses.closeFully(company.id(), OCTOBER, fx.adminId()));

        assertThat(closed.state()).isEqualTo(PayrollMonthCloseState.FULLY_CLOSED);
        assertThat(closed.changed()).isTrue();
        assertThat(closed.creditsReleased()).isZero();
        assertThat(closed.fullyClosedAt()).isEqualTo(billingDayStart);
        assertThat(closed.fullyClosedBy()).isEqualTo(new ActorRef(fx.adminId(), "Credit IT Actor", ActorType.ADMIN));
        Map<String, Object> row = closeRow(company.id());
        assertThat(row.get("state")).isEqualTo("FULLY_CLOSED");
        assertThat(row.get("fully_closed_by_admin_id")).isEqualTo(fx.adminId());
        assertThat(versions(salary.applicationId())).as("no day's credit is touched")
                .containsAllEntriesOf(releasedVersions);
        // Step 2c: Close fully freezes the month and posts its one ROUNDING credit (released, on the 31st), unless the
        // month's credits already add up to the net.
        List<CreditRow> rounding = fx.credits(salary.applicationId()).stream()
                .filter(c -> "ROUNDING".equals(c.type())).toList();
        assertThat(versions(salary.applicationId())).hasSize(releasedVersions.size() + rounding.size());
        assertThat(rounding).hasSizeLessThanOrEqualTo(1).allSatisfy(c -> {
            assertThat(c.date()).isEqualTo(OCT_31);
            assertThat(c.status()).isEqualTo("RELEASED");
            assertThat(c.releaseKind()).isEqualTo("MONTH_RELEASE");
        });
        assertThat(closed.figuresStatus()).isEqualTo(MonthFiguresStatus.FINAL);

        // Closing fully again is fine, whatever the day.
        PayrollMonthCloseView again = at(dayBefore, () -> monthCloses.closeFully(company.id(), OCTOBER, null));
        assertThat(again.changed()).isFalse();
        assertThat(again.fullyClosedBy().id()).isEqualTo(fx.adminId());

        // A day of October credited now is paid in November, PENDING there until November's release.
        CreditRow late = creditWorkedDay(salary, OCT_5);
        assertThat(late.payrollMonth()).isEqualTo(NOV_1);
        assertThat(late.status()).isEqualTo("PENDING");
        assertThat(late.releaseKind()).isNull();
        assertThat(monthCloses.get(company.id(), YearMonth.of(2026, 11)).pendingCredits()).isEqualTo(1);
    }

    /**
     * "Release last month" for every company: each company with October credits not released yet is released by the
     * admin in a transaction of its own - one with Salary pay (its credits released), one Daily-only (its month
     * released, nothing to move) - and the one released before is counted, not touched. Repeating it releases nothing.
     */
    @Test
    void theReleaseForEveryCompany_releasesEachUnreleasedCompany_andCountsTheOnesReleasedBefore() {
        // The release acts on the whole shared database's October 2026. Rows an earlier run left behind (a cleanup
        // that timed out, a killed run) are released first, so the exact counts below are this test's own.
        monthCloses.closeEarningsForAllCompanies(OCTOBER, null);

        Company withSalary = fx.newCompany();
        Company dailyOnly = fx.newCompany();
        Company releasedBefore = fx.newCompany();
        Assignment salary = fx.assign(fx.newWorker(), withSalary, VacancyType.SALARY, MONTHLY_SALARY, OCT_1, OCT_31,
                false, null, null, false);
        creditWorkedDay(salary, OCT_1);
        creditWorkedDay(salary, OCT_2);
        Assignment daily = fx.assign(fx.newWorker(), dailyOnly, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false,
                null, null, false);
        creditWorkedDay(daily, OCT_1);
        Assignment earlier = fx.assign(fx.newWorker(), releasedBefore, VacancyType.SALARY, MONTHLY_SALARY, OCT_1,
                OCT_31, false, null, null, false);
        creditWorkedDay(earlier, OCT_1);
        monthCloses.closeEarnings(releasedBefore.id(), OCTOBER, null);
        Map<String, Object> releasedBeforeRow = closeRow(releasedBefore.id());

        // The release acts on the whole shared database's October: only this test's companies may be waiting.
        assertThat(payrollCredits.findCompaniesWithUnreleasedMonth(OCT_1))
                .as("only this test's companies may have an unreleased October 2026 on the shared database")
                .containsExactlyInAnyOrder(withSalary.id(), dailyOnly.id());
        Integer releasedBeforeCount = jdbc.queryForObject("SELECT count(*) FROM payroll_month_close "
                + "WHERE period_month = ? AND state <> 'OPEN'", Integer.class, OCT_1);

        MonthReleaseAllView all = monthCloses.closeEarningsForAllCompanies(OCTOBER, fx.adminId());

        assertThat(all.yearMonth()).isEqualTo(OCTOBER);
        assertThat(all.companiesReleased()).isEqualTo(2);
        assertThat(all.companiesAlreadyReleased()).isEqualTo(releasedBeforeCount);
        assertThat(all.creditsReleased()).as("the Salary company's two days").isEqualTo(2);
        assertThat(all.failures()).isEmpty();

        assertThat(fx.credits(salary.applicationId())).allSatisfy(c -> {
            assertThat(c.status()).isEqualTo("RELEASED");
            assertThat(c.releaseKind()).isEqualTo("MONTH_RELEASE");
        });
        for (Company released : List.of(withSalary, dailyOnly)) {
            Map<String, Object> row = closeRow(released.id());
            assertThat(row.get("state")).isEqualTo("EARNINGS_CLOSED");
            assertThat(row.get("earnings_closed_by_admin_id")).isEqualTo(fx.adminId());
        }
        assertThat(closeRow(releasedBefore.id())).as("the company released before isn't touched")
                .isEqualTo(releasedBeforeRow);

        List<PayrollMonthOverviewRowView> overview = monthCloses.list(OCTOBER, PayrollMonthCloseState.EARNINGS_CLOSED,
                PageRequest.of(0, 500)).content();
        assertThat(overview).extracting(PayrollMonthOverviewRowView::companyId)
                .contains(withSalary.id(), dailyOnly.id(), releasedBefore.id());
        PayrollMonthOverviewRowView releasedBySystem = overview.stream()
                .filter(r -> r.companyId().equals(releasedBefore.id())).findFirst().orElseThrow();
        assertThat(releasedBySystem.earningsClosedBy()).isEqualTo(ActorRef.SYSTEM);
        assertThat(releasedBySystem.companyName()).isEqualTo(companyName(releasedBefore));

        MonthReleaseAllView repeat = monthCloses.closeEarningsForAllCompanies(OCTOBER, fx.adminId());
        assertThat(repeat.companiesReleased()).isZero();
        assertThat(repeat.companiesAlreadyReleased()).isEqualTo(releasedBeforeCount + 2);
        assertThat(repeat.creditsReleased()).isZero();
        assertThat(repeat.failures()).isEmpty();
    }

    // ============================================================================================= helpers

    /** A full 09:00-18:00 day on {@code date}, handed to payroll as attendance hands a final day; its one credit. */
    private CreditRow creditWorkedDay(Assignment a, LocalDate date) {
        UUID attendanceId = fx.present(a, date, SHIFT_START, SHIFT_END, null);
        assertThat(ingestion.ingestDay(fx.workedDay(a, date, attendanceId, SHIFT_START, SHIFT_END)))
                .as("credits made for %s", date).isEqualTo(1);
        List<CreditRow> found = fx.credits(a.applicationId()).stream().filter(c -> c.date().equals(date)).toList();
        assertThat(found).as("one credit on %s", date).hasSize(1);
        return found.get(0);
    }

    /** The month overview's row of the company shows the same state and figures as the month view. */
    private void assertSameOnTheOverview(Company company, PayrollMonthCloseView view) {
        List<PayrollMonthOverviewRowView> rows = monthCloses.list(OCTOBER, null, PageRequest.of(0, 500)).content()
                .stream().filter(r -> r.companyId().equals(company.id())).toList();
        assertThat(rows).as("the company's overview row").hasSize(1);
        PayrollMonthOverviewRowView row = rows.get(0);
        assertThat(row.companyName()).isEqualTo(companyName(company));
        assertThat(row.state()).isEqualTo(view.state());
        assertThat(row.earningsClosedAt()).isEqualTo(view.earningsClosedAt());
        assertThat(row.earningsClosedBy()).isEqualTo(view.earningsClosedBy());
        assertThat(row.pendingNet()).as("Pending: the same figure as the month view")
                .isEqualByComparingTo(view.pendingNet());
        assertThat(row.releasedNet()).as("Released: the same figure as the month view")
                .isEqualByComparingTo(view.releasedNet());
        assertThat(row.pendingCredits()).isEqualTo(view.pendingCredits());
    }

    /**
     * Runs {@code action} with the month close service's clock fixed at {@code now} (IST), then puts the real clock
     * back: "today" decides whether a month's billing day has come.
     */
    private <T> T at(Instant now, Supplier<T> action) {
        Object target = AopTestUtils.getUltimateTargetObject(monthCloses);
        Object realClock = ReflectionTestUtils.getField(target, "clock");
        ReflectionTestUtils.setField(target, "clock", Clock.fixed(now, IST));
        try {
            return action.get();
        } finally {
            ReflectionTestUtils.setField(target, "clock", realClock);
        }
    }

    /** The reports' month-end rule: 3 decimals first, then up to the paisa. */
    private static BigDecimal monthFigure(BigDecimal sum) {
        return sum.setScale(3, RoundingMode.HALF_UP).setScale(2, RoundingMode.CEILING);
    }

    /** The worker's net paid in October in one money state, 6 decimals. */
    private BigDecimal netOf(UUID workerId, String status) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(net_amount), 0) FROM payroll_credit WHERE worker_id = ? "
                + "AND payroll_month = ? AND status = ?", BigDecimal.class, workerId, OCT_1, status);
    }

    /** The assignment's credits' versions, by credit id. */
    private Map<UUID, Long> versions(UUID applicationId) {
        return jdbc.query("SELECT id, version FROM payroll_credit WHERE vacancy_application_id = ?",
                        (rs, n) -> Map.entry(rs.getObject("id", UUID.class), rs.getLong("version")), applicationId)
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private static Map<UUID, Long> plusOne(Map<UUID, Long> versions) {
        return versions.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue() + 1));
    }

    /** Who last wrote the assignment's credits ({@code updated_by}). */
    private Set<String> updatedBy(UUID applicationId) {
        return new HashSet<>(jdbc.queryForList("SELECT updated_by FROM payroll_credit WHERE vacancy_application_id = ?",
                String.class, applicationId));
    }

    /** The company's October close row, as stored. */
    private Map<String, Object> closeRow(UUID companyId) {
        return jdbc.queryForMap("SELECT state, earnings_closed_at, earnings_closed_by_admin_id, fully_closed_at, "
                + "fully_closed_by_admin_id, version FROM payroll_month_close WHERE company_id = ? AND period_month = ?",
                companyId, OCT_1);
    }

    private int closeRowCount(UUID companyId) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payroll_month_close WHERE company_id = ? "
                + "AND period_month = ?", Integer.class, companyId, OCT_1);
        return count == null ? 0 : count;
    }

    private String companyName(Company company) {
        return jdbc.queryForObject("SELECT name FROM company WHERE id = ?", String.class, company.id());
    }
}
