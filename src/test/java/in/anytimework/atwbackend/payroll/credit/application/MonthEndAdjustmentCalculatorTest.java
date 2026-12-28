package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.credit.application.MonthEndAdjustmentCalculator.Input;
import in.anytimework.atwbackend.payroll.credit.application.MonthEndAdjustmentCalculator.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.math.RoundingMode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link MonthEndAdjustmentCalculator}: the arithmetic of a Salary month's Fixed-mode month-end adjustment (payroll
 * redesign step 2b, rules R3 and R6; plan Example 4). The target is the Salary month formula's adjustment (E − L salary
 * days, U unpaid absences, M = N in Fixed mode or the days in the month in Calendar mode), never below minus what the
 * month's Salary days paid to the wallet; what a new credit carries is the target minus what the month's earlier
 * adjustments already posted. Above both floors the target is U × salary × (1 ÷ days in month − 1 ÷ M), so an absence
 * costs salary ÷ N instead of what its Salary day credit was worth.
 *
 * <p>Pure Java. Every expected figure was worked out separately with exact decimals the way the code works (34
 * significant digits half up, then 6 decimals half up). A paid salary is what the stored Salary day credits add up to:
 * each stores salary ÷ days in month to 6 decimals, so ₹20,000 in January is 645.161290 a day.</p>
 */
class MonthEndAdjustmentCalculatorTest {

    private static final BigDecimal NOTHING_POSTED = new BigDecimal("0.000000");

    /** What {@code paidDays} Salary day credits of {@code salary} paid: each stores salary ÷ days in month. */
    private static BigDecimal paid(String salary, int daysInMonth, int paidDays) {
        return new BigDecimal(salary).divide(BigDecimal.valueOf(daysInMonth), 6, RoundingMode.HALF_UP)
                .multiply(BigDecimal.valueOf(paidDays));
    }

    private static Result calculate(String salary, int daysInMonth, int absenceDivisor, int employedDays,
                                    int unpaidAbsences, int paidLeaveDays, BigDecimal paidSalary,
                                    BigDecimal postedBefore) {
        return MonthEndAdjustmentCalculator.calculate(new Input(new BigDecimal(salary), daysInMonth, absenceDivisor,
                employedDays, unpaidAbsences, paidLeaveDays, paidSalary, postedBefore));
    }

    /**
     * Example 4's month: January 2027, ₹20,000, all 31 days employed, no paid leave, {@code unpaid} absences, every
     * other day paid by its Salary day credit.
     */
    private static Result january(int absenceDivisor, int unpaid, BigDecimal postedBefore) {
        return calculate("20000", 31, absenceDivisor, 31, unpaid, 0, paid("20000", 31, 31 - unpaid), postedBefore);
    }

    private static void assertAdjustment(Result result, String formulaAdjustment, boolean floorApplied, String target,
                                         String difference) {
        assertThat(result.formulaAdjustment()).as("formula adjustment").isEqualByComparingTo(formulaAdjustment);
        assertThat(result.floorApplied()).as("floor applied").isEqualTo(floorApplied);
        assertThat(result.target()).as("target").isEqualByComparingTo(target);
        assertThat(result.difference()).as("difference").isEqualByComparingTo(difference);
    }

    // ---- the formula (R3) --------------------------------------------------------------------------------------

    /**
     * Plan Example 4: ₹20,000, a 31-day month, 2 unpaid absences, Fixed 26. Each absence costs ₹20,000 ÷ 26 =
     * 769.230769 instead of the 645.161290 its Salary day credit was worth, so the adjustment is 2 × −124.069479 =
     * −248.138958. The 29 Salary day credits paid 18,709.677410, so the month is 18,461.538452 (18,461.54 on the pay
     * slip).
     */
    @Test
    void example4_twoUnpaidAbsencesOfA20000Salary_fixed26_giveMinus248_138958() {
        BigDecimal paidSalary = paid("20000", 31, 29);

        Result result = calculate("20000", 31, 26, 31, 2, 0, paidSalary, NOTHING_POSTED);

        assertAdjustment(result, "-248.138958", false, "-248.138958", "-248.138958");
        assertThat(paidSalary).isEqualByComparingTo("18709.677410");
        assertThat(paidSalary.add(result.target())).isEqualByComparingTo("18461.538452");
    }

    /** Calendar mode: M is the days in the month, so the Salary day credits already make the month. */
    @Test
    void calendarMode_givesNoAdjustment() {
        assertAdjustment(january(31, 2, NOTHING_POSTED), "0", false, "0", "0");
    }

    /** Fixed N equal to the month's days cuts an absence at exactly what its Salary day credit is worth. */
    @ParameterizedTest(name = "Fixed {1} in a {1}-day month, salary {0}, {2} unpaid")
    @CsvSource({
            "20000, 31, 2",
            "30000, 30, 1",
            "28000, 28, 3"
    })
    void fixedNEqualToTheDaysInTheMonth_givesNoAdjustment(String salary, int days, int unpaid) {
        Result result = calculate(salary, days, days, days, unpaid, 0, paid(salary, days, days - unpaid),
                NOTHING_POSTED);

        assertAdjustment(result, "0", false, "0", "0");
    }

    /** Only an unpaid absence is cut differently: a full month and a joiner's part month without one get nothing. */
    @Test
    void aMonthWithNoUnpaidAbsence_givesNoAdjustment_inFixedMode() {
        assertAdjustment(january(26, 0, NOTHING_POSTED), "0", false, "0", "0");
        // Joined on 15 January: 17 employed days, all paid.
        assertAdjustment(calculate("20000", 31, 26, 17, 0, 0, paid("20000", 31, 17), NOTHING_POSTED), "0", false,
                "0", "0");
    }

    /**
     * A leaver: ₹30,000, April (30 days), last day 10 April, 1 unpaid absence, Fixed 26. The window is the 10 employed
     * days; the absence costs ₹30,000 ÷ 26 = 1,153.846154 instead of 1,000.000000, so −153.846154.
     */
    @Test
    void aLeaver_30000InApril_leavingOnThe10th_oneUnpaidAbsence_fixed26_givesMinus153_846154() {
        Result result = calculate("30000", 30, 26, 10, 1, 0, paid("30000", 30, 9), NOTHING_POSTED);

        assertAdjustment(result, "-153.846154", false, "-153.846154", "-153.846154");
    }

    /** N above the month's days pays back part of each absence: ₹28,000 ÷ 30 = 933.333333 instead of 1,000. */
    @Test
    void fixed30InFebruary_oneUnpaidAbsenceOfA28000Salary_givesPlus66_666667() {
        Result result = calculate("28000", 28, 30, 28, 1, 0, paid("28000", 28, 27), NOTHING_POSTED);

        assertAdjustment(result, "66.666667", false, "66.666667", "66.666667");
    }

    /**
     * February 2027 with Fixed 30 and leave without Earned Leave on all 24 working days (critique finding 2): the 4
     * Sundays are paid days off (4 × 1,000), and the formula gives 28,000 − 24 × 28,000 ÷ 30 = 5,600, so the
     * adjustment is +1,600 and the month 5,600 where Calendar pays 4,000. The approved formula has no "no paid day"
     * cap.
     */
    @Test
    void fixed30InFebruary_24UnpaidWorkingDaysAndFourPaidSundays_givesPlus1600_withNoCap() {
        BigDecimal paidSalary = paid("28000", 28, 4);

        Result result = calculate("28000", 28, 30, 28, 24, 0, paidSalary, NOTHING_POSTED);

        assertAdjustment(result, "1600.000000", false, "1600.000000", "1600.000000");
        assertThat(paidSalary.add(result.target())).isEqualByComparingTo("5600");
    }

    /**
     * Example 4's month with 5 unpaid absences and 2 days paid as Earned Leave: only the 5 absences are cut at ÷ 26
     * (5 × −124.069479); the leave days are paid from the EL fund, never cut.
     */
    @Test
    void fiveUnpaidAbsencesAndTwoPaidLeaveDays_giveMinus620_347395_theLeaveDaysAreNotCut() {
        Result result = calculate("20000", 31, 26, 31, 5, 2, paid("20000", 31, 24), NOTHING_POSTED);

        assertAdjustment(result, "-620.347395", false, "-620.347395", "-620.347395");
    }

    /**
     * The raise example: the latest Salary day credit saved ₹24,000 (raised from ₹20,000 on the 16th), 2 unpaid
     * absences, Fixed 26. Both absences are cut at the salary used, 2 × 24,000 × (1 ÷ 31 − 1 ÷ 26) = −297.766749 (a
     * rate per day would have given −272.952854).
     */
    @Test
    void theRaiseExample_24000_twoUnpaidAbsences_fixed26_givesMinus297_766749() {
        BigDecimal paidSalary = paid("20000", 31, 14).add(paid("24000", 31, 15));

        Result result = calculate("24000", 31, 26, 31, 2, 0, paidSalary, NOTHING_POSTED);

        assertAdjustment(result, "-297.766749", false, "-297.766749", "-297.766749");
    }

    // ---- the floors (R6) ---------------------------------------------------------------------------------------

    /**
     * January, Fixed 26, ₹20,000, all 26 working days unpaid and the 5 Sundays paid days off: the formula's own floor
     * (the month never pays below 0) makes the adjustment take back the 5 paid week-offs, −3,225.806452. When the paid
     * salary covers that, the second floor doesn't apply.
     */
    @Test
    void theFloorMonth_26UnpaidWorkingDaysAndFivePaidWeekOffs_takesBackTheWeekOffs_minus3225_806452() {
        Result result = calculate("20000", 31, 26, 31, 26, 0, new BigDecimal("3225.806452"), NOTHING_POSTED);

        assertAdjustment(result, "-3225.806452", false, "-3225.806452", "-3225.806452");
    }

    /**
     * The same month as its 5 Salary day credits really paid it: 5 × 645.161290 = 3,225.806450, two millionths less
     * than the formula takes back. The adjustment never takes back more than was paid, so the month ends at exactly 0,
     * not at −0.000002.
     */
    @Test
    void theFloorMonth_neverTakesBackMoreThanItsSalaryDaysPaid_toTheMillionth() {
        BigDecimal paidSalary = paid("20000", 31, 5);

        Result result = calculate("20000", 31, 26, 31, 26, 0, paidSalary, NOTHING_POSTED);

        assertAdjustment(result, "-3225.806452", true, "-3225.806450", "-3225.806450");
        assertThat(paidSalary.add(result.target())).isEqualByComparingTo("0");
    }

    /** When a part day paid less (here half a day), the floor takes back exactly what was paid. */
    @Test
    void theFloorMonth_withAPartDay_takesBackExactlyWhatWasPaid() {
        BigDecimal paidSalary = paid("20000", 31, 4).add(new BigDecimal("322.580645"));

        Result result = calculate("20000", 31, 26, 31, 26, 0, paidSalary, NOTHING_POSTED);

        assertAdjustment(result, "-3225.806452", true, "-2903.225805", "-2903.225805");
    }

    @Test
    void aPaidSalaryBelowZero_countsAsZero_soANegativeAdjustmentIsLiftedTo0() {
        Result nothingPaid = calculate("20000", 31, 26, 31, 2, 0, new BigDecimal("0"), NOTHING_POSTED);
        Result belowZero = calculate("20000", 31, 26, 31, 2, 0, new BigDecimal("-5"), NOTHING_POSTED);

        assertAdjustment(nothingPaid, "-248.138958", true, "0", "0");
        assertAdjustment(belowZero, "-248.138958", true, "0", "0");
    }

    /** The floor only stops taking back too much: an adjustment that pays more is never limited by it. */
    @Test
    void theFloor_neverLimitsAPositiveAdjustment() {
        Result result = calculate("28000", 28, 30, 28, 1, 0, new BigDecimal("0"), NOTHING_POSTED);

        assertAdjustment(result, "66.666667", false, "66.666667", "66.666667");
    }

    // ---- what is posted: the target minus what is already posted (R3, R13) -------------------------------------

    /** Example 4 was posted (−248.138958); a correction then makes a third day an absence: only its cut is posted. */
    @Test
    void aThirdAbsenceAfterExample4WasPosted_postsOnlyTheDifference_minus124_069479() {
        Result result = january(26, 3, new BigDecimal("-248.138958"));

        assertAdjustment(result, "-372.208437", false, "-372.208437", "-124.069479");
    }

    /** The walk passing the month end again, or a resent event, finds the same target: nothing to post. */
    @Test
    void aRepeatWithTheSameFacts_postsNothing() {
        Result result = january(26, 2, new BigDecimal("-248.138958"));

        assertAdjustment(result, "-248.138958", false, "-248.138958", "0");
    }

    /** Earned Leave drawn later for one of 3 posted absences: it is paid leave now, so its cut is given back. */
    @Test
    void anElDrawAfterThePosting_postsThePositiveDifference() {
        Result result = calculate("20000", 31, 26, 31, 2, 1, paid("20000", 31, 28), new BigDecimal("-372.208437"));

        assertAdjustment(result, "-248.138958", false, "-248.138958", "124.069479");
    }

    /** Worked out with M = the days in the month (Calendar), the target is 0, so what was posted is reversed. */
    @Test
    void inCalendarMode_whatEarlierAdjustmentsPostedIsReversed() {
        Result result = january(31, 2, new BigDecimal("-248.138958"));

        assertAdjustment(result, "0", false, "0", "248.138958");
    }

    // ---- the amounts and the inputs ----------------------------------------------------------------------------

    @Test
    void everyAmount_isKeptToSixDecimals() {
        Result cut = january(26, 2, NOTHING_POSTED);
        Result none = january(31, 2, NOTHING_POSTED);

        assertThat(cut.formulaAdjustment().toPlainString()).isEqualTo("-248.138958");
        assertThat(cut.target().toPlainString()).isEqualTo("-248.138958");
        assertThat(cut.difference().toPlainString()).isEqualTo("-248.138958");
        assertThat(none.formulaAdjustment().toPlainString()).isEqualTo("0.000000");
        assertThat(none.target().toPlainString()).isEqualTo("0.000000");
        assertThat(none.difference().toPlainString()).isEqualTo("0.000000");
    }

    @Test
    void paidLeaveDaysOutsideZeroToTheEmployedDays_areRefused() {
        assertThatThrownBy(() -> calculate("20000", 31, 26, 31, 0, -1, NOTHING_POSTED, NOTHING_POSTED))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("paidLeaveDays must be 0-31, not -1");
        assertThatThrownBy(() -> calculate("20000", 31, 26, 10, 0, 11, NOTHING_POSTED, NOTHING_POSTED))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("paidLeaveDays must be 0-10, not 11");
    }

    /** The formula sees E − L salary days, so 30 absences next to 2 leave days in 31 days can't happen. */
    @Test
    void moreUnpaidAbsencesThanSalaryDays_areRefusedByTheFormula() {
        assertThatThrownBy(() -> calculate("20000", 31, 26, 31, 30, 2, NOTHING_POSTED, NOTHING_POSTED))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("unpaidAbsences must be 0-29, not 30");
    }

    @Test
    void aMissingAmount_isRefused_namingIt() {
        BigDecimal zero = BigDecimal.ZERO;

        assertThatThrownBy(() -> new Input(null, 31, 26, 31, 2, 0, zero, zero))
                .isInstanceOf(NullPointerException.class).hasMessage("salary");
        assertThatThrownBy(() -> new Input(new BigDecimal("20000"), 31, 26, 31, 2, 0, null, zero))
                .isInstanceOf(NullPointerException.class).hasMessage("paidSalary");
        assertThatThrownBy(() -> new Input(new BigDecimal("20000"), 31, 26, 31, 2, 0, zero, null))
                .isInstanceOf(NullPointerException.class).hasMessage("postedBefore");
        assertThatThrownBy(() -> MonthEndAdjustmentCalculator.calculate(null))
                .isInstanceOf(NullPointerException.class).hasMessage("input");
    }
}
