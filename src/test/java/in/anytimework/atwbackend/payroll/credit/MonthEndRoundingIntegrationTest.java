package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.EcrEsicRowView;
import in.anytimework.atwbackend.payroll.application.EarningAmountView;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseView;
import in.anytimework.atwbackend.payroll.application.PayrollReportService;
import in.anytimework.atwbackend.payroll.application.PayslipView;
import in.anytimework.atwbackend.payroll.application.SalarySheetRowView;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.payroll.monthend.application.MonthFiguresStatus;
import in.anytimework.atwbackend.payroll.monthend.domain.NetRounding;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Step 2c end to end on the local {@code atw_test} Postgres (plan §18 AZ): rule P on real credits. Before "Close fully"
 * the reports show the month PROVISIONAL, worked out live: each earnings row to the paisa adding up to the gross, the
 * statutory rows kept to the paisa (V98 set every row to NONE), and the net up to the rupee with its own Round off; the
 * pay slip, salary sheet and ECR agree. "Close fully" freezes those same figures and posts one ROUNDING credit per
 * worker (released, on the month's last day), so the month's credits add up to the net exactly; pressing it again
 * changes nothing. A day credited afterwards on the ROUNDING credit's own date still credits (the ROUNDING credit is a
 * month line, never a day) and is paid in the next month. A worker paid by two companies gets each company's month
 * rounded on its own, and a company month fully closed before step 2c keeps the old figures.
 *
 * <p>The data comes from {@link CreditTestFixture} (October 2026, its own companies); October's billing day has passed
 * by the real clock, so no clock is swapped. Not {@code @Transactional}: {@link CreditTestFixture#cleanUp()} deletes the
 * test's rows (frozen months first).</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MonthEndRoundingIntegrationTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final LocalDate OCT_2 = LocalDate.of(2026, 10, 2);
    private static final LocalDate OCT_3 = LocalDate.of(2026, 10, 3);
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    /** Odd amounts, so the day lines carry fractions of a paisa. */
    private static final BigDecimal DAILY_RATE = new BigDecimal("777.77");
    private static final BigDecimal OTHER_DAILY_RATE = new BigDecimal("555.55");
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");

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

    @Test
    void closeFully_freezesTheProvisionalFigures_andPostsOneRoundingCreditPerWorker_once() {
        Company company = fx.newCompany();
        Assignment daily = fx.assign(fx.newWorker(), company, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false,
                null, null, false);
        Assignment salary = fx.assign(fx.newWorker(), company, VacancyType.SALARY, MONTHLY_SALARY, OCT_1, OCT_31,
                false, null, null, false);
        for (LocalDate day : List.of(OCT_1, OCT_2, OCT_3)) {
            credit(daily, day);
            credit(salary, day);
        }

        // ---- Before Close fully: PROVISIONAL, worked out live, the same on every report.
        Map<UUID, SalarySheetRowView> before = sheetByWorker(company);
        assertThat(before).hasSize(2);
        for (SalarySheetRowView row : before.values()) {
            assertThat(row.figuresStatus()).isEqualTo(MonthFiguresStatus.PROVISIONAL);
            assertRuleP(row.workerId(), company.id(), row);
        }
        PayslipView dailySlip = reports.payslip(daily.workerId(), OCTOBER);
        assertThat(dailySlip.figuresStatus()).isEqualTo(MonthFiguresStatus.PROVISIONAL);
        assertSameAsTheSheet(dailySlip, before.get(daily.workerId()));
        assertThat(dailySlip.companies()).singleElement().satisfies(c -> {
            assertThat(c.companyId()).isEqualTo(company.id());
            assertThat(c.figuresStatus()).isEqualTo(MonthFiguresStatus.PROVISIONAL);
            assertThat(c.netRounding()).isEqualTo(NetRounding.UP_TO_RUPEE);
            assertThat(c.net()).isEqualTo(dailySlip.totalNet());
        });
        assertEcrMatchesTheSheet(company, before, MonthFiguresStatus.PROVISIONAL);
        assertThat(roundingCredits(company.id())).as("nothing is posted before Close fully").isEmpty();
        assertThat(monthCloses.get(company.id(), OCTOBER).figuresStatus()).isEqualTo(MonthFiguresStatus.PROVISIONAL);

        // ---- Release, then Close fully.
        monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId());
        PayrollMonthCloseView closed = monthCloses.closeFully(company.id(), OCTOBER, fx.adminId());

        assertThat(closed.state()).isEqualTo(PayrollMonthCloseState.FULLY_CLOSED);
        assertThat(closed.figuresStatus()).isEqualTo(MonthFiguresStatus.FINAL);
        Map<UUID, BigDecimal> roundOffByWorker = before.values().stream()
                .collect(java.util.stream.Collectors.toMap(SalarySheetRowView::workerId, SalarySheetRowView::roundOff));
        assertThat(closed.rounding()).isNotNull();
        assertThat(closed.rounding().workers()).isEqualTo(2);
        assertThat(closed.rounding().roundOff()).isEqualByComparingTo(roundOffByWorker.values().stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add));

        // Each worker: frozen with the provisional figures; the ROUNDING credit makes the credits add up to the net.
        List<Map<String, Object>> rounding = roundingCredits(company.id());
        assertThat(rounding).hasSize(closed.rounding().roundingCredits());
        for (SalarySheetRowView row : before.values()) {
            Map<String, Object> frozen = jdbc.queryForMap("SELECT net, net_before_rounding, round_off, gross, "
                    + "rounding_amount, rounding_credit_id, net_rounding FROM payroll_worker_month "
                    + "WHERE worker_id = ? AND company_id = ? AND payroll_month = ?", row.workerId(), company.id(),
                    OCT_1);
            assertThat((BigDecimal) frozen.get("net")).isEqualByComparingTo(row.totalNet());
            assertThat((BigDecimal) frozen.get("net_before_rounding")).isEqualByComparingTo(row.netBeforeRounding());
            assertThat((BigDecimal) frozen.get("round_off")).isEqualByComparingTo(row.roundOff());
            assertThat((BigDecimal) frozen.get("gross")).isEqualByComparingTo(row.totalGross());
            assertThat(frozen.get("net_rounding")).isEqualTo("UP_TO_RUPEE");
            assertThat(payableNet(row.workerId(), company.id(), OCT_1)).as("the credits add up to the net")
                    .isEqualByComparingTo(row.totalNet());
            BigDecimal amount = (BigDecimal) frozen.get("rounding_amount");
            assertThat(frozen.get("rounding_credit_id") != null).isEqualTo(amount.signum() != 0);
        }
        for (Map<String, Object> r : rounding) {
            assertThat(r.get("credit_date")).isEqualTo(java.sql.Date.valueOf(OCT_31));
            assertThat(r.get("payroll_month")).isEqualTo(java.sql.Date.valueOf(OCT_1));
            assertThat(r.get("status")).isEqualTo("RELEASED");
            assertThat(r.get("attendance_id")).isNull();
            assertThat((BigDecimal) r.get("gross_amount")).isEqualByComparingTo((BigDecimal) r.get("net_amount"));
            UUID applicationId = (UUID) r.get("vacancy_application_id");
            assertThat(r.get("release_kind")).as("the start rule: Salary with its month, the others at once")
                    .isEqualTo(applicationId.equals(salary.applicationId()) ? "MONTH_RELEASE" : "AT_ONCE");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM payroll_credit_earning WHERE payroll_credit_id = ?",
                    Integer.class, r.get("id"))).as("no lines").isZero();
        }

        // ---- After: FINAL, the same figures; the month view's Released money is the net.
        Map<UUID, SalarySheetRowView> after = sheetByWorker(company);
        for (SalarySheetRowView row : after.values()) {
            SalarySheetRowView was = before.get(row.workerId());
            assertThat(row.figuresStatus()).isEqualTo(MonthFiguresStatus.FINAL);
            assertThat(row.totalNet()).isEqualByComparingTo(was.totalNet());
            assertThat(row.totalGross()).isEqualByComparingTo(was.totalGross());
            assertThat(row.roundOff()).isEqualByComparingTo(was.roundOff());
            assertThat(row.earnings()).extracting(EarningAmountView::amount)
                    .usingElementComparator(BigDecimal::compareTo)
                    .containsExactlyElementsOf(was.earnings().stream().map(EarningAmountView::amount).toList());
            assertThat(row.statutory()).extracting(SalarySheetRowView.Statutory::amount)
                    .usingElementComparator(BigDecimal::compareTo)
                    .containsExactlyElementsOf(was.statutory().stream().map(SalarySheetRowView.Statutory::amount)
                            .toList());
            assertThat(row.releasedNet()).as("released money now holds the round off")
                    .isEqualByComparingTo(row.totalNet());
            assertThat(row.pendingNet()).isEqualByComparingTo("0.00");
        }
        PayslipView finalSlip = reports.payslip(daily.workerId(), OCTOBER);
        assertThat(finalSlip.figuresStatus()).isEqualTo(MonthFiguresStatus.FINAL);
        assertSameAsTheSheet(finalSlip, after.get(daily.workerId()));
        assertEcrMatchesTheSheet(company, after, MonthFiguresStatus.FINAL);
        PayrollMonthCloseView view = monthCloses.get(company.id(), OCTOBER);
        assertThat(view.releasedNet()).isEqualByComparingTo(after.values().stream().map(SalarySheetRowView::totalNet)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        assertThat(view.rounding()).isEqualTo(closed.rounding());

        // ---- A repeat changes nothing.
        PayrollMonthCloseView again = monthCloses.closeFully(company.id(), OCTOBER, null);
        assertThat(again.changed()).isFalse();
        assertThat(roundingCredits(company.id())).hasSize(rounding.size());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payroll_worker_month WHERE company_id = ?",
                Integer.class, company.id())).isEqualTo(2);

        // ---- A day credited now on the ROUNDING credit's own date credits (not a day), paid in November.
        CreditRow late = credit(daily, OCT_31);
        assertThat(late.payrollMonth()).isEqualTo(NOV_1);
        assertThat(sheetByWorker(company).get(daily.workerId()).totalNet())
                .as("October's frozen figures never change").isEqualByComparingTo(after.get(daily.workerId()).totalNet());
    }

    @Test
    void aWorkerOfTwoCompanies_getsEachCompanysMonthRoundedOnItsOwn_andAMonthClosedBeforeRoundingKeepsItsFigures() {
        Company first = fx.newCompany();
        Company second = fx.newCompany();
        UUID worker = fx.newWorker();
        Assignment atFirst = fx.assign(worker, first, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_2, false, null, null,
                false);
        Assignment atSecond = fx.assign(worker, second, VacancyType.DAILY, OTHER_DAILY_RATE, OCT_3, OCT_31, false, null,
                null, false);
        credit(atFirst, OCT_1);
        credit(atFirst, OCT_2);
        credit(atSecond, OCT_3);

        // The first company closes fully; the second was "fully closed before step 2c" (no frozen figures).
        monthCloses.closeEarnings(first.id(), OCTOBER, fx.adminId());
        monthCloses.closeFully(first.id(), OCTOBER, fx.adminId());
        monthCloses.closeEarnings(second.id(), OCTOBER, fx.adminId());
        jdbc.update("UPDATE payroll_month_close SET state = 'FULLY_CLOSED', fully_closed_at = now() "
                + "WHERE company_id = ? AND period_month = ?", second.id(), OCT_1);

        SalarySheetRowView firstRow = reports.salarySheet(first.id(), OCTOBER).get(0);
        SalarySheetRowView secondRow = reports.salarySheet(second.id(), OCTOBER).get(0);
        assertThat(firstRow.figuresStatus()).isEqualTo(MonthFiguresStatus.FINAL);
        assertThat(firstRow.totalNet().stripTrailingZeros().scale()).as("a whole rupee").isLessThanOrEqualTo(0);
        assertThat(secondRow.figuresStatus()).isEqualTo(MonthFiguresStatus.CLOSED_BEFORE_ROUNDING);
        assertThat(secondRow.netBeforeRounding()).isNull();
        assertThat(secondRow.roundOff()).isNull();
        assertThat(secondRow.totalNet()).as("the interim rule: up to the paisa")
                .isEqualByComparingTo(payableNet(worker, second.id(), OCT_1).setScale(3, RoundingMode.HALF_UP)
                        .setScale(2, RoundingMode.CEILING));
        assertThat(monthCloses.get(second.id(), OCTOBER).figuresStatus())
                .isEqualTo(MonthFiguresStatus.CLOSED_BEFORE_ROUNDING);
        assertThat(monthCloses.get(second.id(), OCTOBER).rounding()).isNull();

        PayslipView slip = reports.payslip(worker, OCTOBER);
        assertThat(slip.figuresStatus()).isEqualTo(MonthFiguresStatus.CLOSED_BEFORE_ROUNDING);
        assertThat(slip.companies()).hasSize(2);
        PayslipView.CompanyFigures firstFigures = slip.companies().stream()
                .filter(c -> c.companyId().equals(first.id())).findFirst().orElseThrow();
        PayslipView.CompanyFigures secondFigures = slip.companies().stream()
                .filter(c -> c.companyId().equals(second.id())).findFirst().orElseThrow();
        assertThat(firstFigures.figuresStatus()).isEqualTo(MonthFiguresStatus.FINAL);
        assertThat(firstFigures.net()).isEqualByComparingTo(firstRow.totalNet());
        assertThat(firstFigures.roundOff()).isEqualByComparingTo(firstRow.roundOff());
        assertThat(secondFigures.figuresStatus()).isEqualTo(MonthFiguresStatus.CLOSED_BEFORE_ROUNDING);
        assertThat(secondFigures.roundOff()).isNull();
        assertThat(secondFigures.net()).isEqualByComparingTo(secondRow.totalNet());
        assertThat(slip.totalNet()).as("the slip adds up its companies")
                .isEqualByComparingTo(firstRow.totalNet().add(secondRow.totalNet()));
        assertThat(slip.roundOff()).isEqualByComparingTo(firstRow.roundOff());
        assertThat(slip.totalGross()).isEqualByComparingTo(firstRow.totalGross().add(secondRow.totalGross()));
        assertThat(slip.lineItems()).filteredOn(c -> c.creditType() == CreditType.ROUNDING)
                .hasSizeLessThanOrEqualTo(1);
    }

    /**
     * A worker paid by two companies that both fully closed the month after step 2c: the pay slip reads both frozen
     * months (keyed by company, never by worker), so it is FINAL and each company's figures are the frozen ones.
     */
    @Test
    void aWorkerOfTwoCompaniesThatBothClosedFully_getsAFinalPaySlip_withEachCompanysFrozenFigures() {
        Company first = fx.newCompany();
        Company second = fx.newCompany();
        UUID worker = fx.newWorker();
        Assignment atFirst = fx.assign(worker, first, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_2, false, null, null,
                false);
        Assignment atSecond = fx.assign(worker, second, VacancyType.DAILY, OTHER_DAILY_RATE, OCT_3, OCT_31, false, null,
                null, false);
        credit(atFirst, OCT_1);
        credit(atSecond, OCT_3);
        for (Company company : List.of(first, second)) {
            monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId());
            monthCloses.closeFully(company.id(), OCTOBER, fx.adminId());
        }

        PayslipView slip = reports.payslip(worker, OCTOBER);

        assertThat(slip.figuresStatus()).isEqualTo(MonthFiguresStatus.FINAL);
        assertThat(slip.companies()).hasSize(2).allSatisfy(c -> {
            assertThat(c.figuresStatus()).isEqualTo(MonthFiguresStatus.FINAL);
            Map<String, Object> frozen = jdbc.queryForMap("SELECT net, round_off, gross FROM payroll_worker_month "
                    + "WHERE worker_id = ? AND company_id = ? AND payroll_month = ?", worker, c.companyId(), OCT_1);
            assertThat(c.net()).isEqualByComparingTo((BigDecimal) frozen.get("net"));
            assertThat(c.roundOff()).isEqualByComparingTo((BigDecimal) frozen.get("round_off"));
            assertThat(c.gross()).isEqualByComparingTo((BigDecimal) frozen.get("gross"));
        });
        assertThat(slip.totalNet()).isEqualByComparingTo(slip.companies().stream().map(PayslipView.CompanyFigures::net)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        assertThat(slip.totalReleasedNet()).as("both ROUNDING credits are released: Released is the net")
                .isEqualByComparingTo(slip.totalNet());
    }

    /**
     * A ROUNDING credit changes the worker's payable net, so "Close fully" checks MONTH_NET_NEGATIVE like every
     * posting (plan §18 AS-62): a stale open anomaly on a month whose net is above zero is resolved by it, not left
     * for the nightly re-check.
     */
    @Test
    void closeFully_checksTheMonthsNet_soAStaleNegativeNetAnomalyIsResolvedAtOnce() {
        Company company = fx.newCompany();
        Assignment daily = fx.assign(fx.newWorker(), company, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false,
                null, null, false);
        CreditRow day = credit(daily, OCT_1);
        jdbc.update("INSERT INTO payroll_anomaly (id, worker_id, company_id, payroll_credit_id, anomaly_type, "
                + "detected_at, details, resolved, period_month, created_at, updated_at, created_by, version) "
                + "VALUES (gen_random_uuid(), ?, ?, ?, 'MONTH_NET_NEGATIVE', now(), 'stale (test)', FALSE, ?, now(), "
                + "now(), 'system', 0)", daily.workerId(), company.id(), day.id(), OCT_1);
        monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId());
        assertThat(openMonthNetAnomalies(daily.workerId())).as("the release moves no Daily credit").isEqualTo(1);

        monthCloses.closeFully(company.id(), OCTOBER, fx.adminId());

        assertThat(roundingCredits(company.id())).as("a ROUNDING credit was posted").hasSize(1);
        assertThat(openMonthNetAnomalies(daily.workerId())).isZero();
    }

    /**
     * The database's own guard for ROUNDING credits (V98): one per worker, company and month, and only the rounding
     * shape (no statutory, fund or deduction amount, RELEASED, no attendance row), whatever the application does.
     */
    @Test
    void theDatabase_allowsOneRoundingCreditPerWorkerCompanyAndMonth_andOnlyItsShape() {
        Company company = fx.newCompany();
        Assignment daily = fx.assign(fx.newWorker(), company, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false,
                null, null, false);
        credit(daily, OCT_1);
        monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId());
        monthCloses.closeFully(company.id(), OCTOBER, fx.adminId());
        List<Map<String, Object>> rounding = roundingCredits(company.id());
        assertThat(rounding).as("₹777.77 less its EPF and ESIC isn't a whole rupee").hasSize(1);
        UUID roundingId = (UUID) rounding.get(0).get("id");

        // A copy dated a day earlier, so only the new unique index can refuse it.
        assertThatThrownBy(() -> jdbc.update("INSERT INTO payroll_credit SELECT (jsonb_populate_record("
                + "NULL::payroll_credit, to_jsonb(c) || jsonb_build_object('id', gen_random_uuid(), "
                + "'credit_date', '2026-10-30'))).* FROM payroll_credit c WHERE c.id = ?", roundingId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_payroll_credit_rounding_worker_company_month");
        assertThatThrownBy(() -> jdbc.update("UPDATE payroll_credit SET company_statutory_total = 1 WHERE id = ?",
                roundingId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_payroll_credit_rounding_shape");
        assertThatThrownBy(() -> jdbc.update("UPDATE payroll_worker_month SET round_off = round_off + 0.01 "
                + "WHERE rounding_credit_id = ?", roundingId))
                .as("net = net before rounding + round off")
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // =================================================================================================== checks

    /** Rule P on one sheet row, checked against the exact credit lines in the database. */
    private void assertRuleP(UUID workerId, UUID companyId, SalarySheetRowView row) {
        BigDecimal exactGross = jdbc.queryForObject("SELECT COALESCE(SUM(gross_amount), 0) FROM payroll_credit "
                + "WHERE worker_id = ? AND company_id = ? AND payroll_month = ? AND status IN ('PENDING', 'RELEASED')",
                BigDecimal.class, workerId, companyId, OCT_1);
        assertThat(row.totalGross()).as("the exact gross, half-up to the paisa")
                .isEqualByComparingTo(exactGross.setScale(2, RoundingMode.HALF_UP));
        assertThat(row.earnings().stream().map(EarningAmountView::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .as("the earnings rows add up to the gross").isEqualByComparingTo(row.totalGross());
        assertThat(row.netBeforeRounding()).isEqualByComparingTo(row.totalGross().subtract(row.totalWorkerStatutory())
                .subtract(row.totalToFunds()).subtract(row.totalDeductions()));
        assertThat(row.totalNet()).as("up to the next rupee")
                .isEqualByComparingTo(row.netBeforeRounding().setScale(0, RoundingMode.CEILING));
        assertThat(row.roundOff()).isEqualByComparingTo(row.totalNet().subtract(row.netBeforeRounding()));
        BigDecimal workerRows = row.statutory().stream().filter(s -> s.paidBy() == PaidBy.WORKER)
                .map(SalarySheetRowView.Statutory::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(workerRows).as("the statutory rows add up").isEqualByComparingTo(row.totalWorkerStatutory());
        assertThat(row.statutory()).as("statutory rows exist (EPF and ESIC apply)").isNotEmpty();
    }

    private static void assertSameAsTheSheet(PayslipView slip, SalarySheetRowView row) {
        assertThat(slip.totalGross()).isEqualByComparingTo(row.totalGross());
        assertThat(slip.totalWorkerStatutory()).isEqualByComparingTo(row.totalWorkerStatutory());
        assertThat(slip.totalCompanyStatutory()).isEqualByComparingTo(row.totalCompanyStatutory());
        assertThat(slip.totalDeductions()).isEqualByComparingTo(row.totalDeductions());
        assertThat(slip.totalToFunds()).isEqualByComparingTo(row.totalToFunds());
        assertThat(slip.netBeforeRounding()).isEqualByComparingTo(row.netBeforeRounding());
        assertThat(slip.roundOff()).isEqualByComparingTo(row.roundOff());
        assertThat(slip.totalNet()).isEqualByComparingTo(row.totalNet());
        assertThat(slip.earnings()).extracting(EarningAmountView::amount).usingElementComparator(BigDecimal::compareTo)
                .containsExactlyElementsOf(row.earnings().stream().map(EarningAmountView::amount).toList());
    }

    /** Each ECR field's amount is the sum of the sheet's rounded rows of that category and payer. */
    private void assertEcrMatchesTheSheet(Company company, Map<UUID, SalarySheetRowView> sheet,
                                          MonthFiguresStatus status) {
        List<EcrEsicRowView> ecr = reports.ecrEsicFile(company.id(), OCTOBER);
        assertThat(ecr).isNotEmpty();
        for (EcrEsicRowView row : ecr) {
            assertThat(row.figuresStatus()).isEqualTo(status);
            SalarySheetRowView sheetRow = sheet.get(row.workerId());
            for (String category : List.of("EPF", "ESIC")) {
                for (PaidBy paidBy : PaidBy.values()) {
                    BigDecimal fromEcr = row.fields().stream()
                            .filter(f -> category.equals(f.categoryCode()) && f.paidBy() == paidBy)
                            .map(EcrEsicRowView.Field::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
                    BigDecimal fromSheet = sheetRow.statutory().stream()
                            .filter(s -> category.equals(s.categoryCode()) && s.paidBy() == paidBy)
                            .map(SalarySheetRowView.Statutory::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
                    assertThat(fromEcr).as("%s %s", category, paidBy).isEqualByComparingTo(fromSheet);
                }
            }
        }
    }

    // ================================================================================================== helpers

    private CreditRow credit(Assignment a, LocalDate date) {
        UUID attendanceId = fx.present(a, date, SHIFT_START, SHIFT_END, null);
        assertThat(ingestion.ingestDay(fx.workedDay(a, date, attendanceId, SHIFT_START, SHIFT_END)))
                .as("credits made for %s", date).isGreaterThanOrEqualTo(1);
        return fx.credits(a.applicationId()).stream()
                .filter(c -> c.date().equals(date) && !"ROUNDING".equals(c.type()))
                .reduce((x, y) -> y).orElseThrow();
    }

    private Map<UUID, SalarySheetRowView> sheetByWorker(Company company) {
        return reports.salarySheet(company.id(), OCTOBER).stream()
                .collect(java.util.stream.Collectors.toMap(SalarySheetRowView::workerId, r -> r));
    }

    private List<Map<String, Object>> roundingCredits(UUID companyId) {
        return jdbc.queryForList("SELECT id, vacancy_application_id, credit_date, payroll_month, status, release_kind, "
                + "attendance_id, gross_amount, net_amount FROM payroll_credit WHERE company_id = ? "
                + "AND credit_type = 'ROUNDING'", companyId);
    }

    private int openMonthNetAnomalies(UUID workerId) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payroll_anomaly WHERE worker_id = ? "
                + "AND anomaly_type = 'MONTH_NET_NEGATIVE' AND period_month = ? AND resolved = FALSE", Integer.class,
                workerId, OCT_1);
        return count == null ? 0 : count;
    }

    /** The exact net of a worker's payable credits paid in a month at a company (6 decimals). */
    private BigDecimal payableNet(UUID workerId, UUID companyId, LocalDate payrollMonth) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(net_amount), 0) FROM payroll_credit WHERE worker_id = ? "
                + "AND company_id = ? AND payroll_month = ? AND status IN ('PENDING', 'RELEASED')", BigDecimal.class,
                workerId, companyId, payrollMonth);
    }
}
