package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.paystructure.application.PayComponentNameReader;
import in.anytimework.atwbackend.payroll.paystructure.application.PayComponentNameReader.ComponentName;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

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
 * any count; the name reader is checked against the V69 seeded Pay Structures. Read-only, and {@code @Transactional}
 * anyway. The reports' figures on real swept credits are checked by
 * {@code in.anytimework.atwbackend.payroll.credit.PayrollReportsOnSweptCreditsIntegrationTest}.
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
    private JdbcTemplate jdbc;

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
