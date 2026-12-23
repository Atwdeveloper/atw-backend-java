package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The impact preview's money sample (plan §4.2), worked by hand on the seeded rates. On a ₹10,000 base: Employee
 * PF 12% = ₹1,200 (worker); Employer EPF 3.67% = ₹367, Employer EPS 8.33% = ₹833, EDLI 0.5% = ₹50, Admin Charges
 * 0.5% = ₹50 (company, ₹1,300 in all).
 */
class StatutorySampleTest {

    private static final BigDecimal BASE = new BigDecimal("10000");

    private static final UUID EE_PF = UUID.randomUUID();
    private static final UUID ER_EPF = UUID.randomUUID();
    private static final UUID ER_EPS = UUID.randomUUID();
    private static final UUID EDLI = UUID.randomUUID();
    private static final UUID ADMIN = UUID.randomUUID();

    private static StatutorySnapshot.Row row(UUID id, String name, PaidBy paidBy, String rate, String ceiling,
                                             boolean active, StatutoryRounding rounding) {
        return new StatutorySnapshot.Row(id, name, paidBy, "Report", active, new BigDecimal(rate),
                ceiling == null ? null : new BigDecimal(ceiling), null, null, rounding);
    }

    private static List<StatutorySnapshot.Row> epfRows() {
        return List.of(
                row(EE_PF, "Employee PF", PaidBy.WORKER, "12", "15000", true, StatutoryRounding.UP),
                row(ER_EPF, "Employer EPF", PaidBy.COMPANY, "3.67", null, true, StatutoryRounding.UP),
                new StatutorySnapshot.Row(ER_EPS, "Employer EPS", PaidBy.COMPANY, "ECR: EPS", true, new BigDecimal("8.33"),
                        null, 58, ER_EPF, StatutoryRounding.UP),
                row(EDLI, "EDLI", PaidBy.COMPANY, "0.5", null, true, StatutoryRounding.UP),
                row(ADMIN, "Admin Charges", PaidBy.COMPANY, "0.5", null, true, StatutoryRounding.UP));
    }

    private static StatutorySnapshot epf(List<StatutorySnapshot.Row> rows) {
        return new StatutorySnapshot(true, EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH, true, rows);
    }

    private static List<StatutorySnapshot.Row> replace(UUID id, StatutorySnapshot.Row replacement) {
        List<StatutorySnapshot.Row> rows = new ArrayList<>();
        for (StatutorySnapshot.Row r : epfRows()) {
            rows.add(r.componentId().equals(id) ? replacement : r);
        }
        return rows;
    }

    private static StatutorySampleView.Row sampleRow(StatutorySampleView sample, UUID id) {
        return sample.rows().stream().filter(r -> id.equals(r.componentId())).findFirst().orElseThrow();
    }

    @Test
    void unchanged_givesTheHandWorkedTotals() {
        StatutorySampleView sample = StatutorySample.compute(epf(epfRows()), epf(epfRows()), BASE);

        assertThat(sample.monthlyBase()).isEqualByComparingTo("10000");
        assertThat(sample.workerDeductionBefore()).isEqualByComparingTo("1200");
        assertThat(sample.workerDeductionAfter()).isEqualByComparingTo("1200");
        assertThat(sample.companyCostBefore()).isEqualByComparingTo("1300");
        assertThat(sample.companyCostAfter()).isEqualByComparingTo("1300");
        assertThat(sampleRow(sample, ER_EPS).amountAfter()).isEqualByComparingTo("833");
        assertThat(sample.notes()).anyMatch(n -> n.contains("Age rules"));
    }

    @Test
    void switchingOffAdminCharges_savesTheCompany50() {
        List<StatutorySnapshot.Row> after = replace(ADMIN,
                row(ADMIN, "Admin Charges", PaidBy.COMPANY, "0.5", null, false, StatutoryRounding.UP));

        StatutorySampleView sample = StatutorySample.compute(epf(epfRows()), epf(after), BASE);

        assertThat(sample.companyCostBefore()).isEqualByComparingTo("1300");
        assertThat(sample.companyCostAfter()).isEqualByComparingTo("1250");
        assertThat(sample.workerDeductionAfter()).isEqualByComparingTo("1200");
        assertThat(sampleRow(sample, ADMIN).amountBefore()).isEqualByComparingTo("50");
        assertThat(sampleRow(sample, ADMIN).amountAfter()).isEqualByComparingTo("0");
    }

    @Test
    void movingEdliToTheWorker_moves50FromTheCompanyToTheWorker() {
        List<StatutorySnapshot.Row> after = replace(EDLI,
                row(EDLI, "EDLI", PaidBy.WORKER, "0.5", null, true, StatutoryRounding.UP));

        StatutorySampleView sample = StatutorySample.compute(epf(epfRows()), epf(after), BASE);

        assertThat(sample.workerDeductionAfter()).isEqualByComparingTo("1250");
        assertThat(sample.companyCostAfter()).isEqualByComparingTo("1250");
        StatutorySampleView.Row edli = sampleRow(sample, EDLI);
        assertThat(edli.paidByBefore()).isEqualTo(PaidBy.COMPANY);
        assertThat(edli.paidByAfter()).isEqualTo(PaidBy.WORKER);
    }

    @Test
    void theWageCeilingCapsTheBase() {
        StatutorySampleView sample = StatutorySample.compute(epf(epfRows()), epf(epfRows()), new BigDecimal("20000"));

        // Employee PF: 12% of the ₹15,000 ceiling, not of ₹20,000.
        assertThat(sampleRow(sample, EE_PF).amountAfter()).isEqualByComparingTo("1800");
        // Employer EPF has no ceiling: 3.67% of ₹20,000.
        assertThat(sampleRow(sample, ER_EPF).amountAfter()).isEqualByComparingTo("734");
    }

    @Test
    void eachRoundingMode_isApplied() {
        // 3.67% of ₹10,001 = ₹367.0367.
        StatutorySnapshot up = epf(List.of(row(ER_EPF, "Employer EPF", PaidBy.COMPANY, "3.67", null, true, StatutoryRounding.UP)));
        StatutorySnapshot nearest = epf(List.of(row(ER_EPF, "Employer EPF", PaidBy.COMPANY, "3.67", null, true, StatutoryRounding.NEAREST)));
        StatutorySnapshot none = epf(List.of(row(ER_EPF, "Employer EPF", PaidBy.COMPANY, "3.67", null, true, StatutoryRounding.NONE)));
        BigDecimal base = new BigDecimal("10001");

        assertThat(StatutorySample.compute(null, up, base).companyCostAfter()).isEqualByComparingTo("368");
        assertThat(StatutorySample.compute(null, nearest, base).companyCostAfter()).isEqualByComparingTo("367");
        assertThat(StatutorySample.compute(null, none, base).companyCostAfter()).isEqualByComparingTo("367.04");
    }

    @Test
    void aBaseAboveTheWageLimit_chargesNothing_andSaysWhy() {
        StatutorySnapshot esic = new StatutorySnapshot(true, EligibilityRule.WAGE_LIMIT, new BigDecimal("21000"),
                EligibilityPeriod.HALF_YEAR, true, List.of(
                row(EE_PF, "Employee ESIC", PaidBy.WORKER, "0.75", null, true, StatutoryRounding.UP),
                row(ER_EPF, "Employer ESIC", PaidBy.COMPANY, "3.25", null, true, StatutoryRounding.UP)));

        StatutorySampleView sample = StatutorySample.compute(esic, esic, new BigDecimal("25000"));

        assertThat(sample.workerDeductionAfter()).isEqualByComparingTo("0");
        assertThat(sample.companyCostAfter()).isEqualByComparingTo("0");
        assertThat(sample.notes()).anyMatch(n -> n.contains("above the wage limit of ₹21,000.00"));
    }

    @Test
    void makingTheWholeCategoryInactive_chargesNothingAfter() {
        StatutorySnapshot inactive = new StatutorySnapshot(false, EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH,
                true, epfRows());

        StatutorySampleView sample = StatutorySample.compute(epf(epfRows()), inactive, BASE);

        assertThat(sample.companyCostBefore()).isEqualByComparingTo("1300");
        assertThat(sample.companyCostAfter()).isEqualByComparingTo("0");
        assertThat(sample.workerDeductionAfter()).isEqualByComparingTo("0");
        assertThat(sample.notes()).anyMatch(n -> n.contains("the whole category is inactive"));
    }

    @Test
    void aNewRow_hasNothingBefore() {
        List<StatutorySnapshot.Row> after = new ArrayList<>(epfRows());
        after.add(row(null, "New Levy", PaidBy.COMPANY, "1", null, true, StatutoryRounding.UP));

        StatutorySampleView sample = StatutorySample.compute(epf(epfRows()), epf(after), BASE);

        StatutorySampleView.Row added = sample.rows().getLast();
        assertThat(added.componentId()).isNull();
        assertThat(added.paidByBefore()).isNull();
        assertThat(added.amountBefore()).isEqualByComparingTo("0");
        assertThat(added.amountAfter()).isEqualByComparingTo("100");
        assertThat(sample.companyCostAfter()).isEqualByComparingTo("1400");
    }
}
