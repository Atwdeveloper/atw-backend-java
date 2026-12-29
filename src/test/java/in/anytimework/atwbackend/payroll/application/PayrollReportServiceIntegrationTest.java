package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditDeductionRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository;
import in.anytimework.atwbackend.payroll.monthend.domain.PayrollWorkerMonthLineRepository;
import in.anytimework.atwbackend.payroll.monthend.domain.PayrollWorkerMonthRepository;
import in.anytimework.atwbackend.payroll.paystructure.application.PayComponentNameReader;
import in.anytimework.atwbackend.payroll.paystructure.application.PayComponentNameReader.ComponentName;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the reports' own queries against the real {@code atw_test} schema (design §20.4): the database-side sums of the
 * salary sheet and the ECR / ESIC file and the pay slip's credits, all by payroll month ({@code payroll_month}, plan
 * §18 AJ-17), the earning calendar's credits by work date, the pay slip's batched line reads, and the Pay Structure
 * name reader (whose query, unlike a repository's {@code @Query}, is not checked when the application starts). Random
 * ids match nothing on the shared database, so these prove the queries are valid SQL on PostgreSQL and map back, never
 * any count; the name reader is checked against the V69 seeded Pay Structures. The month close's and the Salary
 * release's queries (step 1i) are run the same way. {@code @Transactional}, so the one bulk UPDATE (on a random
 * company, matching nothing) is rolled back too. The reports' figures on real swept credits are checked by
 * {@code in.anytimework.atwbackend.payroll.credit.PayrollReportsOnSweptCreditsIntegrationTest}, and the month close's
 * queries on real credits by {@code in.anytimework.atwbackend.payroll.credit.SalaryReleaseIntegrationTest}.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PayrollReportServiceIntegrationTest {

    /** The pay slip, salary sheet and ECR read by payroll month, given as its 1st. */
    private static final LocalDate OCTOBER = LocalDate.of(2026, 10, 1);
    /** The earning calendar reads by work date. */
    private static final LocalDate FROM = LocalDate.of(2026, 10, 1);
    private static final LocalDate TO = LocalDate.of(2026, 10, 31);

    @Autowired
    private PayrollCreditRepository payrollCredits;
    @Autowired
    private PayrollCreditEarningRepository earningLines;
    @Autowired
    private PayrollCreditStatutoryRepository statutoryLines;
    @Autowired
    private PayComponentNameReader componentNames;
    @Autowired
    private PayrollMonthCloseRepository monthCloses;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PayrollCreditDeductionRepository deductionLines;
    @Autowired
    private PayrollWorkerMonthRepository workerMonths;
    @Autowired
    private PayrollWorkerMonthLineRepository workerMonthLines;

    @Test
    void theReportQueries_runOnTheRealSchema() {
        UUID company = UUID.randomUUID();
        UUID worker = UUID.randomUUID();

        assertThat(payrollCredits.findByWorkerIdAndPayrollMonthAndStatusInOrderByCreditDateAsc(worker, OCTOBER,
                PayrollReportService.PAYABLE)).isEmpty();
        assertThat(payrollCredits.findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(worker, FROM, TO)).isEmpty();
        assertThat(payrollCredits.sumByWorker(company, OCTOBER, PayrollReportService.PAYABLE)).isEmpty();
        assertThat(payrollCredits.findPayStructureVersionIds(company, OCTOBER, PayrollReportService.PAYABLE))
                .isEmpty();
        assertThat(earningLines.sumByWorkerAndComponent(company, OCTOBER, PayrollReportService.PAYABLE)).isEmpty();
        assertThat(statutoryLines.sumByWorkerAndRate(company, OCTOBER, PayrollReportService.PAYABLE)).isEmpty();
        assertThat(statutoryLines.sumByWorkerAndReportField(company, OCTOBER, PayrollReportService.PAYABLE,
                PayrollReportService.ECR_CATEGORY_CODES)).isEmpty();
        assertThat(statutoryLines.findByPayrollCreditIdInAndPaidBy(List.of(UUID.randomUUID()), PaidBy.WORKER))
                .isEmpty();
    }

    /**
     * Step 2c's month-end rounding queries (the native earnings rows by work month, the deduction rows, each worker's
     * latest payable credit, the frozen months and their summary) are valid SQL on PostgreSQL and map back; random ids
     * match nothing.
     */
    @Test
    void theMonthEndRoundingQueries_runOnTheRealSchema() {
        UUID company = UUID.randomUUID();
        UUID worker = UUID.randomUUID();
        UUID close = UUID.randomUUID();

        assertThat(earningLines.sumPayableForMonthEnd(company, OCTOBER)).isEmpty();
        assertThat(deductionLines.sumPayableByWorkerAndDeduction(company, OCTOBER)).isEmpty();
        assertThat(payrollCredits.findLatestPayableCreditIdPerWorker(company, OCTOBER)).isEmpty();
        assertThat(workerMonths.findByCompanyIdAndPayrollMonth(company, OCTOBER)).isEmpty();
        assertThat(workerMonths.findByWorkerIdAndPayrollMonthAndCompanyIdIn(worker, OCTOBER, List.of(company)))
                .isEmpty();
        assertThat(workerMonths.existsByPayrollMonthCloseId(close)).isFalse();
        PayrollWorkerMonthRepository.RoundingSummary summary = workerMonths.summarize(close);
        assertThat(summary.getWorkers()).isZero();
        assertThat(summary.getRoundOff()).isEqualByComparingTo("0");
        assertThat(summary.getRoundingCredits()).isEqualByComparingTo("0");
        assertThat(summary.getCreditsPosted()).isZero();
        assertThat(workerMonthLines.findByPayrollWorkerMonthIdInOrderByDisplayOrderAsc(List.of(UUID.randomUUID())))
                .isEmpty();
    }

    /**
     * Step 1i's native queries (the month overview and its count, the all-companies and nightly release lists, the
     * bulk release) are valid SQL on PostgreSQL. A month no test uses (2099) has nothing; the nightly list up to a far
     * month reads whatever the shared database holds, so each of its rows proves the projection maps back.
     */
    @Test
    void theMonthCloseQueries_runOnTheRealSchema() {
        LocalDate farMonth = LocalDate.of(2099, 1, 1);

        assertThat(payrollCredits.findMonthOverview(farMonth, null, PageRequest.of(0, 20))).isEmpty();
        assertThat(payrollCredits.findMonthOverview(farMonth, "EARNINGS_CLOSED", PageRequest.of(1, 5))
                .getTotalElements()).isZero();
        assertThat(payrollCredits.findCompaniesWithUnreleasedMonth(farMonth)).isEmpty();
        assertThat(payrollCredits.findCompanyMonthsDueForRelease(LocalDate.of(2000, 1, 1))).isEmpty();
        assertThat(payrollCredits.findCompanyMonthsDueForRelease(farMonth)).allSatisfy(due -> {
            assertThat(due.getCompanyId()).isNotNull();
            assertThat(due.getPayrollMonth().getDayOfMonth()).as("a month's 1st").isEqualTo(1);
        });
        assertThat(monthCloses.countReleasedInMonth(farMonth)).isZero();
        assertThat(payrollCredits.releasePendingOfMonth(UUID.randomUUID(), OCTOBER, Instant.now(), "system"))
                .isZero();
    }

    @Test
    void theNameReader_readsASeededVersionsComponents_asTheTableHasThem() {
        UUID versionId = jdbc.queryForObject(
                "SELECT pay_structure_version_id FROM pay_structure_component ORDER BY pay_structure_version_id LIMIT 1",
                UUID.class);
        Integer versionNo = jdbc.queryForObject("SELECT version_no FROM pay_structure_version WHERE id = ?",
                Integer.class, versionId);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT pay_component_id, name, payslip_name, display_order FROM pay_structure_component "
                        + "WHERE pay_structure_version_id = ?", versionId);

        PayComponentNameReader.Names names = componentNames.read(List.of(versionId));

        assertThat(names.versionNo(versionId)).contains(versionNo);
        assertThat(rows).isNotEmpty();
        for (Map<String, Object> row : rows) {
            UUID componentId = (UUID) row.get("pay_component_id");
            assertThat(names.of(versionId, componentId)).hasValueSatisfying(name -> {
                assertThat(name.versionNo()).isEqualTo(versionNo);
                assertThat(name.name()).isEqualTo(row.get("name"));
                assertThat(name.payslipName()).isEqualTo(row.get("payslip_name"));
                assertThat(name.displayOrder()).isEqualTo(((Number) row.get("display_order")).intValue());
                assertThat(name.kind()).isNotNull();
                assertThat(name.section()).isNotNull();
            });
            assertThat(names.newest(componentId)).map(ComponentName::payComponentId).contains(componentId);
        }
    }

    @Test
    void theNameReader_findsNothingForAnUnknownVersion() {
        UUID unknown = UUID.randomUUID();

        PayComponentNameReader.Names names = componentNames.read(List.of(unknown));

        assertThat(names.versionNo(unknown)).isEmpty();
        assertThat(names.of(unknown, UUID.randomUUID())).isEmpty();
    }
}
