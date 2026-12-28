package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository.CategoryBase;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository.ComponentMoney;
import in.anytimework.atwbackend.payroll.statutory.application.StatutorySnapshot;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponent;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponentRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests for {@link StatutoryMoneyEstimator} (payroll redesign step 2d, owner decision Q4): each rule that
 * turns last month's statutory lines into the change's monthly money, worked by hand on EPF-like rows. Last month (the
 * clock says 26 Dec 2026, so November) had, each row's lines worked out at its rate in the version the change follows:
 * Employee PF ₹1,200 at 12% (worker), Employer EPF ₹367 at 3.67%, Employer EPS ₹833 at 8.33%, EDLI ₹50 at 0.5% and
 * Admin Charges ₹50 at 0.5% (company), over 4 credits whose category base adds up to ₹10,000 (each row's lines carry
 * that base). Some tests price the lines at another rate than the version the change follows (a later version started
 * since November), split a row's lines over two rate rows (a month that crossed a law change), or price them at 0%.
 * The repositories are mocks; their queries run in the integration tests.
 */
class StatutoryMoneyEstimatorTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Clock CLOCK = Clock.fixed(LocalDate.of(2026, 12, 26).atTime(12, 0).atZone(IST).toInstant(),
            IST);
    private static final LocalDate FROM = LocalDate.of(2026, 11, 1);
    private static final LocalDate TO = LocalDate.of(2026, 11, 30);

    private static final UUID CATEGORY = UUID.randomUUID();
    private static final UUID EE_PF = UUID.randomUUID();
    private static final UUID ER_EPF = UUID.randomUUID();
    private static final UUID ER_EPS = UUID.randomUUID();
    private static final UUID EDLI = UUID.randomUUID();
    private static final UUID ADMIN = UUID.randomUUID();

    private final StatutoryComponentRepository components = mock(StatutoryComponentRepository.class);
    private final PayrollCreditStatutoryRepository lines = mock(PayrollCreditStatutoryRepository.class);
    private final StatutoryMoneyEstimator estimator = new StatutoryMoneyEstimator(components, lines, CLOCK);
    private final CategoryBase base = mock(CategoryBase.class);

    private List<ComponentMoney> lastMonth;

    @BeforeEach
    void lastMonthsLines() {
        List<StatutoryComponent> rows = new ArrayList<>();
        for (UUID id : List.of(EE_PF, ER_EPF, ER_EPS, EDLI, ADMIN)) {
            StatutoryComponent component = mock(StatutoryComponent.class);
            when(component.getId()).thenReturn(id);
            rows.add(component);
        }
        when(components.findByStatutoryCategoryId(CATEGORY)).thenReturn(rows);
        lastMonth = new ArrayList<>(List.of(line(EE_PF, PaidBy.WORKER, "1200", "12"),
                line(ER_EPF, PaidBy.COMPANY, "367", "3.67"), line(ER_EPS, PaidBy.COMPANY, "833", "8.33"),
                line(EDLI, PaidBy.COMPANY, "50", "0.5"), line(ADMIN, PaidBy.COMPANY, "50", "0.5")));
        when(lines.sumByComponentAndPayer(anyCollection(), eq(FROM), eq(TO))).thenAnswer(call -> lastMonth);
        when(base.getCredits()).thenReturn(4L);
        when(base.getCategoryBase()).thenReturn(new BigDecimal("10000"));
        when(lines.sumCategoryBase(anyCollection(), eq(FROM), eq(TO))).thenReturn(base);
    }

    // ================================================================================================= helpers

    /** One group of last month's lines: a row's lines for one payer, worked out at one rate row. */
    private static ComponentMoney line(UUID componentId, PaidBy paidBy, String amount, String ratePercent,
                                       String calculatedBase) {
        ComponentMoney line = mock(ComponentMoney.class);
        when(line.getStatutoryComponentId()).thenReturn(componentId);
        when(line.getPaidBy()).thenReturn(paidBy);
        when(line.getStatutoryComponentRateId()).thenReturn(UUID.randomUUID());
        when(line.getRatePercent()).thenReturn(new BigDecimal(ratePercent));
        when(line.getAmount()).thenReturn(new BigDecimal(amount));
        when(line.getCalculatedBase()).thenReturn(new BigDecimal(calculatedBase));
        return line;
    }

    /** A group over all 4 credits, whose category base adds up to ₹10,000. */
    private static ComponentMoney line(UUID componentId, PaidBy paidBy, String amount, String ratePercent) {
        return line(componentId, paidBy, amount, ratePercent, "10000");
    }

    /** Replaces the row's lines of last month with {@code groups} (none: the row had no line). */
    private void linesOf(UUID componentId, ComponentMoney... groups) {
        lastMonth.removeIf(l -> l.getStatutoryComponentId().equals(componentId));
        lastMonth.addAll(List.of(groups));
    }

    private static StatutorySnapshot.Row row(UUID id, String name, PaidBy paidBy, String rate) {
        return new StatutorySnapshot.Row(id, name, paidBy, "Report", true, new BigDecimal(rate), null, null, null,
                StatutoryRounding.UP);
    }

    private static List<StatutorySnapshot.Row> epfRows() {
        return List.of(
                new StatutorySnapshot.Row(EE_PF, "Employee PF", PaidBy.WORKER, "ECR: EPF", true, new BigDecimal("12"),
                        new BigDecimal("15000"), null, null, StatutoryRounding.UP),
                row(ER_EPF, "Employer EPF", PaidBy.COMPANY, "3.67"),
                new StatutorySnapshot.Row(ER_EPS, "Employer EPS", PaidBy.COMPANY, "ECR: EPS", true,
                        new BigDecimal("8.33"), null, 58, ER_EPF, StatutoryRounding.UP),
                row(EDLI, "EDLI", PaidBy.COMPANY, "0.5"),
                row(ADMIN, "Admin Charges", PaidBy.COMPANY, "0.5"));
    }

    private static StatutorySnapshot epf(List<StatutorySnapshot.Row> rows) {
        return new StatutorySnapshot(true, EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH, true, rows);
    }

    private static StatutorySnapshot off(List<StatutorySnapshot.Row> rows) {
        return new StatutorySnapshot(false, EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH, true, rows);
    }

    /** The EPF rows with the one of {@code id} changed by {@code edit}. */
    private static List<StatutorySnapshot.Row> change(UUID id, UnaryOperator<StatutorySnapshot.Row> edit) {
        List<StatutorySnapshot.Row> rows = new ArrayList<>();
        for (StatutorySnapshot.Row r : epfRows()) {
            rows.add(r.componentId().equals(id) ? edit.apply(r) : r);
        }
        return rows;
    }

    private static StatutorySnapshot.Row withRate(StatutorySnapshot.Row r, String rate) {
        return new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), r.active(),
                new BigDecimal(rate), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }

    private static StatutorySnapshot.Row paidBy(StatutorySnapshot.Row r, PaidBy paidBy) {
        return new StatutorySnapshot.Row(r.componentId(), r.name(), paidBy, r.reportField(), r.active(),
                r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }

    private static StatutorySnapshot.Row active(StatutorySnapshot.Row r, boolean active) {
        return new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), active,
                r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }

    private ChangeImpactView.StatutoryMoney estimate(StatutorySnapshot previous, StatutorySnapshot proposed) {
        return estimator.estimate(CATEGORY, previous, proposed);
    }

    // =================================================================================== lines at previous's rates

    @Test
    void theMonth_isLastFullMonth_andNothingChanging_givesZero() {
        ChangeImpactView.StatutoryMoney money = estimate(epf(epfRows()), epf(epfRows()));

        assertThat(money.basedOn()).isEqualTo(YearMonth.of(2026, 11));
        assertThat(money.from()).isEqualTo(FROM);
        assertThat(money.to()).isEqualTo(TO);
        assertThat(money.credits()).isEqualTo(4);
        assertThat(money.workerDeductionChange()).isEqualByComparingTo("0").hasScaleOf(2);
        assertThat(money.companyCostChange()).isEqualByComparingTo("0").hasScaleOf(2);
        assertThat(money.notEstimated()).isEmpty();
        verify(lines).sumByComponentAndPayer(List.of(EE_PF, ER_EPF, ER_EPS, EDLI, ADMIN), FROM, TO);
    }

    /** EDLI 0.5% → 0.75%: ₹50 × 0.75 ÷ 0.5 = ₹75, so the companies pay ₹25 more. */
    @Test
    void aRateChange_scalesTheRowsAmount_onItsSide() {
        ChangeImpactView.StatutoryMoney money = estimate(epf(epfRows()), epf(change(EDLI, r -> withRate(r, "0.75"))));

        assertThat(money.companyCostChange()).isEqualByComparingTo("25.00");
        assertThat(money.workerDeductionChange()).isEqualByComparingTo("0");
    }

    /** Employee PF 12% → 10%: ₹1,200 becomes ₹1,000, so the workers have ₹200 less deducted. */
    @Test
    void aRateCut_onTheWorkerSide_lowersTheDeductions() {
        ChangeImpactView.StatutoryMoney money = estimate(epf(epfRows()), epf(change(EE_PF, r -> withRate(r, "10"))));

        assertThat(money.workerDeductionChange()).isEqualByComparingTo("-200.00");
        assertThat(money.companyCostChange()).isEqualByComparingTo("0");
    }

    /** Admin Charges moves from the company to the worker at the same rate: ₹50 leaves one side and lands on the other. */
    @Test
    void aPaidByChange_movesTheAmountToTheOtherSide() {
        ChangeImpactView.StatutoryMoney money = estimate(epf(epfRows()),
                epf(change(ADMIN, r -> paidBy(r, PaidBy.WORKER))));

        assertThat(money.companyCostChange()).isEqualByComparingTo("-50.00");
        assertThat(money.workerDeductionChange()).isEqualByComparingTo("50.00");
    }

    /** Employee PF moves to the company at 10%: the workers lose the ₹1,200, the companies take ₹1,000. */
    @Test
    void aPaidByAndRateChange_takesTheOldAmountAway_andAddsTheNewOne() {
        ChangeImpactView.StatutoryMoney money = estimate(epf(epfRows()),
                epf(change(EE_PF, r -> withRate(paidBy(r, PaidBy.COMPANY), "10"))));

        assertThat(money.workerDeductionChange()).isEqualByComparingTo("-1200.00");
        assertThat(money.companyCostChange()).isEqualByComparingTo("1000.00");
    }

    @Test
    void aRowSwitchedOff_takesItsAmountAway() {
        ChangeImpactView.StatutoryMoney money = estimate(epf(epfRows()), epf(change(ADMIN, r -> active(r, false))));

        assertThat(money.companyCostChange()).isEqualByComparingTo("-50.00");
        assertThat(money.workerDeductionChange()).isEqualByComparingTo("0");
        assertThat(money.notEstimated()).isEmpty();
    }

    @Test
    void aRowLeftOut_takesItsAmountAway() {
        List<StatutorySnapshot.Row> withoutEdli = epfRows().stream().filter(r -> !r.componentId().equals(EDLI)).toList();

        ChangeImpactView.StatutoryMoney money = estimate(epf(epfRows()), epf(withoutEdli));

        assertThat(money.companyCostChange()).isEqualByComparingTo("-50.00");
    }

    /**
     * Admin Charges was off, so last month has no line of it: switched back on at 0.5% it is 0.5% of the ₹10,000
     * category base, ₹50, and a note says it is estimated without its own ceiling.
     */
    @Test
    void aRowSwitchedOn_isItsRateOfTheCategoryBase_withANote() {
        linesOf(ADMIN);

        ChangeImpactView.StatutoryMoney money = estimate(epf(change(ADMIN, r -> active(r, false))), epf(epfRows()));

        assertThat(money.companyCostChange()).isEqualByComparingTo("50.00");
        assertThat(money.notEstimated()).singleElement().asString()
                .startsWith("Admin Charges has no amount from last month to start from")
                .contains("0.5% of each credit's base");
    }

    /** A new worker row at 1% is 1% of the ₹10,000 category base: ₹100 more deducted. */
    @Test
    void aNewRow_isItsRateOfTheCategoryBase() {
        List<StatutorySnapshot.Row> rows = new ArrayList<>(epfRows());
        rows.add(row(null, "State Welfare Share", PaidBy.WORKER, "1"));

        ChangeImpactView.StatutoryMoney money = estimate(epf(epfRows()), epf(rows));

        assertThat(money.workerDeductionChange()).isEqualByComparingTo("100.00");
        assertThat(money.companyCostChange()).isEqualByComparingTo("0");
        assertThat(money.notEstimated()).singleElement().asString().startsWith("State Welfare Share has no amount");
    }

    /**
     * EDLI was 0% last month, so its lines are ₹0 and can't be scaled: raised to 0.5% it is 0.5% of its credits'
     * ₹10,000 base, ₹50, with the note.
     */
    @Test
    void aRowWorkedOutAtZeroPercent_isItsNewRateOfItsCreditsBase() {
        linesOf(EDLI, line(EDLI, PaidBy.COMPANY, "0", "0"));

        ChangeImpactView.StatutoryMoney money = estimate(epf(change(EDLI, r -> withRate(r, "0"))), epf(epfRows()));

        assertThat(money.companyCostChange()).isEqualByComparingTo("50.00");
        assertThat(money.notEstimated()).singleElement().asString().startsWith("EDLI has no amount")
                .contains("0.5% of each credit's base");
    }

    @Test
    void theCategorySwitchedOff_takesEveryLineAway() {
        ChangeImpactView.StatutoryMoney money = estimate(epf(epfRows()), off(epfRows()));

        assertThat(money.workerDeductionChange()).isEqualByComparingTo("-1200.00");
        assertThat(money.companyCostChange()).isEqualByComparingTo("-1300.00");
        assertThat(money.notEstimated()).isEmpty();
    }

    @Test
    void theCategorySwitchedOnFromOff_isNotEstimated() {
        lastMonth.clear();

        ChangeImpactView.StatutoryMoney money = estimate(off(epfRows()), epf(epfRows()));

        assertThat(money.workerDeductionChange()).isEqualByComparingTo("0");
        assertThat(money.companyCostChange()).isEqualByComparingTo("0");
        assertThat(money.notEstimated()).containsExactly(StatutoryMoneyEstimator.SWITCHED_ON);
    }

    /** Changes the figure can't follow are each named, and change no money. */
    @Test
    void ceilingAgeMoveToRoundingAndTheCategoryRules_areNamedAsNotEstimated() {
        List<StatutorySnapshot.Row> rows = new ArrayList<>();
        for (StatutorySnapshot.Row r : epfRows()) {
            if (r.componentId().equals(EE_PF)) {
                rows.add(new StatutorySnapshot.Row(EE_PF, r.name(), r.paidBy(), r.reportField(), true,
                        r.ratePercent(), new BigDecimal("21000"), r.stopAtAge(), r.moveToComponentId(),
                        r.rounding()));
            } else if (r.componentId().equals(ER_EPS)) {
                rows.add(new StatutorySnapshot.Row(ER_EPS, r.name(), r.paidBy(), r.reportField(), true,
                        r.ratePercent(), r.wageCeiling(), 60, EDLI, StatutoryRounding.NEAREST));
            } else {
                rows.add(r);
            }
        }
        StatutorySnapshot proposed = new StatutorySnapshot(true, EligibilityRule.WAGE_LIMIT, new BigDecimal("15000"),
                EligibilityPeriod.HALF_YEAR, false, rows);

        ChangeImpactView.StatutoryMoney money = estimate(epf(epfRows()), proposed);

        assertThat(money.workerDeductionChange()).isEqualByComparingTo("0");
        assertThat(money.companyCostChange()).isEqualByComparingTo("0");
        assertThat(money.notEstimated()).containsExactlyInAnyOrder(
                StatutoryMoneyEstimator.ELIGIBILITY_RULE,
                StatutoryMoneyEstimator.WAGE_LIMIT,
                StatutoryMoneyEstimator.ELIGIBILITY_PERIOD,
                StatutoryMoneyEstimator.FIFTY_PERCENT_RULE,
                "Employee PF: a wage ceiling change isn't in this figure.",
                "Employer EPS: a stop-at-age change isn't in this figure.",
                "Employer EPS: a change of the row it moves to at that age isn't in this figure.",
                "Employer EPS: a rounding change isn't in this figure.");
    }

    /** The two sides are added up unrounded and rounded once, half up: ₹33.333333 × 0.6 ÷ 0.5 − ₹33.333333 = ₹6.67. */
    @Test
    void theSides_areRoundedOnceAtTheEnd_halfUp() {
        linesOf(EDLI, line(EDLI, PaidBy.COMPANY, "33.333333", "0.5"));

        ChangeImpactView.StatutoryMoney money = estimate(epf(epfRows()), epf(change(EDLI, r -> withRate(r, "0.6"))));

        assertThat(money.companyCostChange()).isEqualByComparingTo("6.67").hasScaleOf(2);
    }

    @Test
    void noEarlierVersion_givesNoMoney_andReadsNothing() {
        ChangeImpactView.StatutoryMoney money = estimate(null, epf(epfRows()));

        assertThat(money.basedOn()).isEqualTo(YearMonth.of(2026, 11));
        assertThat(money.credits()).isZero();
        assertThat(money.workerDeductionChange()).isEqualByComparingTo("0");
        assertThat(money.companyCostChange()).isEqualByComparingTo("0");
        assertThat(money.notEstimated()).containsExactly(StatutoryMoneyEstimator.NO_EARLIER_VERSION);
        verifyNoInteractions(lines);
    }

    // ========================================================================= lines at another rate than previous's

    /**
     * November was worked out at 12% (₹1,200), a later version cut Employee PF to 10%, and the proposal sets 11%: the
     * change is 10% → 11% on November's base, ₹1,200 × (11 − 10) ÷ 12 = ₹100 more deducted (not ₹1,200 × 11 ÷ 10 −
     * ₹1,200 = ₹120).
     */
    @Test
    void linesWorkedOutAtAnotherRate_changeByTheRatesBeforeAndAfter_onTheirOwnBase() {
        ChangeImpactView.StatutoryMoney money = estimate(epf(change(EE_PF, r -> withRate(r, "10"))),
                epf(change(EE_PF, r -> withRate(r, "11"))));

        assertThat(money.workerDeductionChange()).isEqualByComparingTo("100.00");
        assertThat(money.companyCostChange()).isEqualByComparingTo("0");
        assertThat(money.notEstimated()).isEmpty();
    }

    /**
     * The same lines at 12%, while the version before has 10% paid by the worker and the proposal 11% paid by the
     * company: the workers lose ₹1,200 × 10 ÷ 12 = ₹1,000, the companies take ₹1,200 × 11 ÷ 12 = ₹1,100.
     */
    @Test
    void aPaidByMove_takesTheAmountAtTheRateBefore_andAddsTheAmountAtTheNewRate() {
        ChangeImpactView.StatutoryMoney money = estimate(epf(change(EE_PF, r -> withRate(r, "10"))),
                epf(change(EE_PF, r -> withRate(paidBy(r, PaidBy.COMPANY), "11"))));

        assertThat(money.workerDeductionChange()).isEqualByComparingTo("-1000.00");
        assertThat(money.companyCostChange()).isEqualByComparingTo("1100.00");
    }

    /**
     * The sides come from the two versions, not from the lines: Admin Charges was paid by the company in November, the
     * version before has the worker pay it at 0.5% and the proposal at 0.75%, so only the workers pay more (₹25).
     */
    @Test
    void theSides_comeFromTheVersions_notFromTheLines() {
        StatutorySnapshot workerPays = epf(change(ADMIN, r -> paidBy(r, PaidBy.WORKER)));

        ChangeImpactView.StatutoryMoney money = estimate(workerPays,
                epf(change(ADMIN, r -> withRate(paidBy(r, PaidBy.WORKER), "0.75"))));

        assertThat(money.workerDeductionChange()).isEqualByComparingTo("25.00");
        assertThat(money.companyCostChange()).isEqualByComparingTo("0");
    }

    /**
     * A month that crossed a law change: EDLI's lines are ₹30 at 0.5% (₹6,000 of base) and ₹40 at 1% (₹4,000), the
     * version before has 1% and the proposal 1.5%. Each rate row's lines are scaled from their own rate: before
     * ₹30 × 1 ÷ 0.5 + ₹40 = ₹100, after ₹30 × 1.5 ÷ 0.5 + ₹40 × 1.5 = ₹150, so ₹50 more.
     */
    @Test
    void aMonthAcrossALawChange_scalesEachRateRowsLinesFromItsOwnRate() {
        linesOf(EDLI, line(EDLI, PaidBy.COMPANY, "30", "0.5", "6000"), line(EDLI, PaidBy.COMPANY, "40", "1", "4000"));

        ChangeImpactView.StatutoryMoney money = estimate(epf(change(EDLI, r -> withRate(r, "1"))),
                epf(change(EDLI, r -> withRate(r, "1.5"))));

        assertThat(money.companyCostChange()).isEqualByComparingTo("50.00");
        assertThat(money.notEstimated()).isEmpty();
    }

    /**
     * EDLI's lines are ₹0 at 0% over ₹6,000 of base and ₹20 at 0.5% over ₹4,000; 0.5% → 0.75%. The 0% part can't be
     * scaled, so its own credits' base stands in: before ₹6,000 × 0.5% + ₹20 = ₹50, after ₹6,000 × 0.75% + ₹30 = ₹75,
     * so ₹25 more (the whole ₹10,000 category base would count the 0.5% part twice), with the note.
     */
    @Test
    void aGroupWorkedOutAtZeroPercent_usesItsOwnCreditsBase() {
        linesOf(EDLI, line(EDLI, PaidBy.COMPANY, "0", "0", "6000"), line(EDLI, PaidBy.COMPANY, "20", "0.5", "4000"));

        ChangeImpactView.StatutoryMoney money = estimate(epf(epfRows()), epf(change(EDLI, r -> withRate(r, "0.75"))));

        assertThat(money.companyCostChange()).isEqualByComparingTo("25.00");
        assertThat(money.notEstimated()).singleElement().asString().startsWith("EDLI has no amount")
                .contains("0.75% of each credit's base");
    }

    /**
     * Admin Charges is active in the version before (switched on by a version that started after November) but has no
     * line in November, while the category has: its change from 0.5% to 0.75% can't be worked out, so it adds nothing
     * and is named.
     */
    @Test
    void aRowWithNoLinesLastMonth_addsNothing_andIsNamed() {
        linesOf(ADMIN);

        ChangeImpactView.StatutoryMoney money = estimate(epf(epfRows()), epf(change(ADMIN, r -> withRate(r, "0.75"))));

        assertThat(money.companyCostChange()).isEqualByComparingTo("0");
        assertThat(money.workerDeductionChange()).isEqualByComparingTo("0");
        assertThat(money.notEstimated()).containsExactly(StatutoryMoneyEstimator.noLinesNote("Admin Charges"))
                .containsExactly("Admin Charges: no lines last month, so its change isn't in this figure.");
    }

    /** Switching off a row with no line in November takes nothing away, and the row is named. */
    @Test
    void aRowSwitchedOff_withNoLinesLastMonth_takesNothingAway_andIsNamed() {
        linesOf(ADMIN);

        ChangeImpactView.StatutoryMoney money = estimate(epf(epfRows()), epf(change(ADMIN, r -> active(r, false))));

        assertThat(money.companyCostChange()).isEqualByComparingTo("0");
        assertThat(money.notEstimated()).containsExactly(StatutoryMoneyEstimator.noLinesNote("Admin Charges"));
    }

    /**
     * No line of the category at all in November (nobody was credited): a month like it changes by nothing, so a
     * changed row gets no "no lines" note.
     */
    @Test
    void withNoLinesOfTheCategoryLastMonth_aChangedRowAddsNothing_andIsNotNamed() {
        lastMonth.clear();
        when(base.getCredits()).thenReturn(0L);
        when(base.getCategoryBase()).thenReturn(BigDecimal.ZERO);

        ChangeImpactView.StatutoryMoney money = estimate(epf(epfRows()), epf(change(EDLI, r -> withRate(r, "0.75"))));

        assertThat(money.credits()).isZero();
        assertThat(money.companyCostChange()).isEqualByComparingTo("0");
        assertThat(money.workerDeductionChange()).isEqualByComparingTo("0");
        assertThat(money.notEstimated()).isEmpty();
    }

    /**
     * Admin Charges is off in the version before but has November lines (₹50 at 0.5%, an older version had it on):
     * switched back on at 0.75% it is ₹50 × 0.75 ÷ 0.5 = ₹75, scaled from its own lines, so no note.
     */
    @Test
    void aRowSwitchedBackOn_withLinesFromAnOlderVersion_isScaledFromThem() {
        ChangeImpactView.StatutoryMoney money = estimate(epf(change(ADMIN, r -> active(r, false))),
                epf(change(ADMIN, r -> withRate(r, "0.75"))));

        assertThat(money.companyCostChange()).isEqualByComparingTo("75.00");
        assertThat(money.notEstimated()).isEmpty();
    }

    /**
     * The category switched off takes away each row's amount at the rate before: with November's Employee PF at 12%
     * and the version before at 10%, the workers lose ₹1,200 × 10 ÷ 12 = ₹1,000; the companies lose their ₹1,300.
     */
    @Test
    void theCategorySwitchedOff_takesAwayEachRowsAmountAtTheRateBefore() {
        ChangeImpactView.StatutoryMoney money = estimate(epf(change(EE_PF, r -> withRate(r, "10"))), off(epfRows()));

        assertThat(money.workerDeductionChange()).isEqualByComparingTo("-1000.00");
        assertThat(money.companyCostChange()).isEqualByComparingTo("-1300.00");
        assertThat(money.notEstimated()).isEmpty();
    }
}
