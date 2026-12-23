package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The "what changes" list of the impact preview. */
class StatutoryChangeDescriberTest {

    private static final UUID EDLI = UUID.randomUUID();
    private static final UUID ADMIN = UUID.randomUUID();

    private static StatutorySnapshot.Row row(UUID id, String name, PaidBy paidBy, String rate, boolean active) {
        return new StatutorySnapshot.Row(id, name, paidBy, "ECR: " + name, active, new BigDecimal(rate), null, null, null,
                StatutoryRounding.UP);
    }

    private static StatutorySnapshot snapshot(EligibilityRule rule, String wageLimit, List<StatutorySnapshot.Row> rows) {
        return new StatutorySnapshot(true, rule, wageLimit == null ? null : new BigDecimal(wageLimit),
                EligibilityPeriod.MONTH, true, rows);
    }

    private static final StatutorySnapshot BEFORE = snapshot(EligibilityRule.EVERYONE, null, List.of(
            row(EDLI, "EDLI", PaidBy.COMPANY, "0.5", true),
            row(ADMIN, "Admin Charges", PaidBy.COMPANY, "0.5", true)));

    @Test
    void nothingChanged_givesAnEmptyList() {
        assertThat(StatutoryChangeDescriber.describe(BEFORE, BEFORE)).isEmpty();
    }

    @Test
    void sameNumbersWithMoreTrailingZeros_isNotAChange() {
        StatutorySnapshot after = snapshot(EligibilityRule.EVERYONE, null, List.of(
                row(EDLI, "EDLI", PaidBy.COMPANY, "0.5000", true),
                row(ADMIN, "Admin Charges", PaidBy.COMPANY, "0.50", true)));

        assertThat(StatutoryChangeDescriber.describe(BEFORE, after)).isEmpty();
    }

    @Test
    void rowChanges_areListedInPlainWords() {
        StatutorySnapshot after = snapshot(EligibilityRule.EVERYONE, null, List.of(
                row(EDLI, "EDLI", PaidBy.WORKER, "0.75", true),
                row(ADMIN, "PF Admin Charges", PaidBy.COMPANY, "0.5", false),
                row(null, "New Levy", PaidBy.COMPANY, "1", true)));

        assertThat(StatutoryChangeDescriber.describe(BEFORE, after)).containsExactly(
                "Rate of EDLI: 0.5% → 0.75%.",
                "Paid by of EDLI: Company → Worker.",
                "Renamed: Admin Charges → PF Admin Charges.",
                "PF Admin Charges is switched off.",
                "Report field of PF Admin Charges: ECR: Admin Charges → ECR: PF Admin Charges.",
                "New row: New Levy (paid by Company, 1%).");
    }

    @Test
    void categoryRuleChanges_areListed() {
        StatutorySnapshot before = snapshot(EligibilityRule.WAGE_LIMIT, "21000", BEFORE.rows());
        StatutorySnapshot after = new StatutorySnapshot(false, EligibilityRule.WAGE_LIMIT, new BigDecimal("25000"),
                EligibilityPeriod.HALF_YEAR, false, BEFORE.rows());

        assertThat(StatutoryChangeDescriber.describe(before, after)).containsExactly(
                "The whole category is inactive from this date: nothing in it is charged.",
                "Who is eligible: wages up to ₹21,000.00 a month → wages up to ₹25,000.00 a month.",
                "Eligibility is decided per month → per half-year (Apr-Sep, Oct-Mar).",
                "The 50% wage rule is off from this date.");
    }

    @Test
    void withoutAnEarlierVersion_everyRowIsNew() {
        assertThat(StatutoryChangeDescriber.describe(null, BEFORE)).containsExactly(
                "New row: EDLI (paid by Company, 0.5%).",
                "New row: Admin Charges (paid by Company, 0.5%).");
    }
}
