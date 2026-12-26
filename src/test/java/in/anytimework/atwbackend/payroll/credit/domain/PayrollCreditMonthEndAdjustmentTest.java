package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A month-end adjustment credit ({@link PayrollCredit#monthEndAdjustment}, payroll redesign step 2b, plan §18 AU): one
 * new credit carrying what Fixed Month days still changes in a Salary month. It is read from the month's latest saved
 * Salary day credit (assignment, worker, company, vacancy type and versions are copied from it, the attendance row is
 * not), dated in that credit's month, numbered from 1, never zero, and its net is its gross (no statutory, funds,
 * deductions or top-up yet). It starts HELD with the month's undecided unpaid trial, and its trial label follows that;
 * otherwise it is RELEASED at the exit when the exit covers its day, else PENDING. Only this factory makes one: the
 * public constructor refuses the type. Pure Java: no Spring, no database.
 *
 * <p>The month is January 2027 at ₹20,000 a month (645.161290 a day); the walk writes the adjustment at 01:00 IST on
 * 1 February.</p>
 */
class PayrollCreditMonthEndAdjustmentTest {

    private static final LocalDate JAN_31 = LocalDate.of(2027, 1, 31);
    private static final YearMonth DECEMBER = YearMonth.of(2026, 12);
    private static final YearMonth JANUARY = YearMonth.of(2027, 1);
    private static final YearMonth FEBRUARY = YearMonth.of(2027, 2);
    /** 01:00 IST on 1 February 2027. */
    private static final Instant WRITTEN_AT = Instant.parse("2027-01-31T19:30:00Z");
    private static final Instant RELEASED_AT = Instant.parse("2027-03-02T20:00:00Z");
    private static final String SNAPSHOT = "{\"kind\":\"MONTH_END_ADJUSTMENT\"}";
    /** Plan Example 4's adjustment. */
    private static final BigDecimal EXAMPLE_4 = new BigDecimal("-248.138958");

    // ---- fixtures ---------------------------------------------------------------------------------------------

    /** The credit as it is once saved: with its id. */
    private static PayrollCredit saved(PayrollCredit credit) {
        ReflectionTestUtils.setField(credit, "id", UUID.randomUUID());
        return credit;
    }

    /**
     * A day credit of {@code date} with its attendance row, worker PF and ESIC, a fund part, a deduction and a
     * minimum-wage top-up, so a copied amount would show.
     */
    private static PayrollCredit.Draft dayDraft(LocalDate date, CreditType type, PayStructureType vacancyType,
                                                boolean trial, boolean held) {
        return new PayrollCredit.Draft(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                date, YearMonth.from(date), type, trial, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "{\"facts\":{}}", new BigDecimal("645.16129"), new BigDecimal("77.42"), new BigDecimal("83.87"),
                new BigDecimal("24.81"), new BigDecimal("12"), new BigDecimal("5"), true, null, vacancyType, held,
                false, false, WRITTEN_AT);
    }

    /** A saved Salary day credit of {@code date}: a paid day, PENDING until its month's release. */
    private static PayrollCredit salaryDay(LocalDate date) {
        return saved(new PayrollCredit(dayDraft(date, CreditType.SALARY_DAY, PayStructureType.SALARY, false, false)));
    }

    /** A saved Salary day credit of 31 January in an unpaid trial not decided yet: HELD. */
    private static PayrollCredit unpaidTrialDay() {
        return saved(new PayrollCredit(dayDraft(JAN_31, CreditType.SALARY_DAY, PayStructureType.SALARY, true, true)));
    }

    /** An adjustment of {@code amount} read from {@code source}: dated 31 January, paid in January, number 1. */
    private static PayrollCredit adjustment(PayrollCredit source, String amount, boolean held, boolean exitReleased) {
        return PayrollCredit.monthEndAdjustment(source, JAN_31, JANUARY, new BigDecimal(amount), SNAPSHOT, held,
                exitReleased, WRITTEN_AT, 1);
    }

    // ---- what it copies, and what it is -----------------------------------------------------------------------

    @Test
    void anAdjustment_copiesTheAssignmentAndVersionsOfTheLatestSalaryDay_butNotItsAttendanceRow() {
        PayrollCredit source = salaryDay(JAN_31);

        PayrollCredit credit = PayrollCredit.monthEndAdjustment(source, JAN_31, JANUARY, EXAMPLE_4, SNAPSHOT, false,
                false, WRITTEN_AT, 1);

        assertThat(credit.getVacancyApplicationId()).isEqualTo(source.getVacancyApplicationId());
        assertThat(credit.getWorkerId()).isEqualTo(source.getWorkerId());
        assertThat(credit.getCompanyId()).isEqualTo(source.getCompanyId());
        assertThat(credit.getVacancyPayStructureId()).isEqualTo(source.getVacancyPayStructureId());
        assertThat(credit.getPayStructureVersionId()).isEqualTo(source.getPayStructureVersionId());
        assertThat(credit.getMinimumWageRateId()).isEqualTo(source.getMinimumWageRateId());
        assertThat(credit.getVacancyType()).isEqualTo(PayStructureType.SALARY);
        assertThat(source.getAttendanceId()).isNotNull();
        assertThat(credit.getAttendanceId()).isNull();
        assertThat(credit.getCreditDate()).isEqualTo(JAN_31);
        assertThat(credit.getPayrollYearMonth()).isEqualTo(JANUARY);
        assertThat(credit.getSettingsSnapshot()).isEqualTo(SNAPSHOT);
        assertThat(credit.getOvertimeMinutes()).isNull();
        assertThat(credit.getId()).isNull();
    }

    @Test
    void anAdjustment_isAMonthEndAdjustmentCredit_numberedWithinItsMonth_neverACorrection() {
        PayrollCredit first = adjustment(salaryDay(JAN_31), "-248.138958", false, false);
        PayrollCredit third = PayrollCredit.monthEndAdjustment(salaryDay(JAN_31), JAN_31, JANUARY,
                new BigDecimal("-124.069479"), SNAPSHOT, false, false, WRITTEN_AT, 3);

        assertThat(first.getCreditType()).isEqualTo(CreditType.MONTH_END_ADJUSTMENT);
        assertThat(first.isMonthEndAdjustment()).isTrue();
        assertThat(first.isCorrection()).isFalse();
        assertThat(first.getCorrectsCreditId()).isNull();
        assertThat(first.getPayrollCorrectionId()).isNull();
        assertThat(first.getAdjustmentSeq()).isEqualTo(1);
        assertThat(third.getAdjustmentSeq()).isEqualTo(3);
    }

    /**
     * A leaver's adjustment is dated their last employed day (here Saturday 10 April 2027, an absence), which comes
     * after their latest Salary day credit (Friday the 9th): only the month has to match.
     */
    @Test
    void anAdjustment_isDatedAnyDayOfTheSourcesMonth() {
        LocalDate lastEmployedDay = LocalDate.of(2027, 4, 10);
        Instant exitWalk = Instant.parse("2027-04-10T19:30:00Z");

        PayrollCredit credit = PayrollCredit.monthEndAdjustment(salaryDay(LocalDate.of(2027, 4, 9)), lastEmployedDay,
                YearMonth.of(2027, 4), new BigDecimal("-153.846154"), SNAPSHOT, false, true, exitWalk, 1);

        assertThat(credit.getCreditDate()).isEqualTo(lastEmployedDay);
        assertThat(credit.getPayrollYearMonth()).isEqualTo(YearMonth.of(2027, 4));
        assertThat(credit.getReleasedAt()).isEqualTo(exitWalk);
    }

    // ---- the money --------------------------------------------------------------------------------------------

    /**
     * Interim, until the CA confirms how statutory treats it: no statutory, fund, deduction or top-up, even though
     * the Salary day it is read from has all of them, so the net is the gross, either sign.
     */
    @Test
    void theNet_isTheGross_everyOtherAmountIsZero() {
        PayrollCredit cut = adjustment(salaryDay(JAN_31), "-248.138958", false, false);
        PayrollCredit raise = adjustment(salaryDay(JAN_31), "66.666667", false, false);

        assertThat(cut.getGrossAmount().toPlainString()).isEqualTo("-248.138958");
        assertThat(cut.getNetAmount().toPlainString()).isEqualTo("-248.138958");
        assertThat(cut.getWorkerStatutoryTotal().toPlainString()).isEqualTo("0.000000");
        assertThat(cut.getCompanyStatutoryTotal().toPlainString()).isEqualTo("0.000000");
        assertThat(cut.getFundTotal().toPlainString()).isEqualTo("0.000000");
        assertThat(cut.getTotalDeductionsApplied().toPlainString()).isEqualTo("0.000000");
        assertThat(cut.getMinWageTopUp().toPlainString()).isEqualTo("0.000000");
        assertThat(cut.isBelowMinimumWage()).isFalse();
        assertThat(raise.getGrossAmount().toPlainString()).isEqualTo("66.666667");
        assertThat(raise.getNetAmount().toPlainString()).isEqualTo("66.666667");
    }

    @Test
    void theAmount_isKeptToSixDecimals_roundedHalfUp() {
        assertThat(adjustment(salaryDay(JAN_31), "-248.1389575", false, false).getGrossAmount().toPlainString())
                .isEqualTo("-248.138958");
        assertThat(adjustment(salaryDay(JAN_31), "66.6666665", false, false).getGrossAmount().toPlainString())
                .isEqualTo("66.666667");
        assertThat(adjustment(salaryDay(JAN_31), "-0.0000005", false, false).getNetAmount().toPlainString())
                .isEqualTo("-0.000001");
    }

    /** A month whose figure doesn't change gets no new credit (R13), so a zero change is refused here. */
    @ParameterizedTest
    @ValueSource(strings = {"0", "0.000000", "0.0000004", "-0.0000004"})
    void anAdjustmentOfNoChange_isRefused(String amount) {
        assertThatThrownBy(() -> adjustment(salaryDay(JAN_31), amount, false, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A month-end adjustment carries a change, so it can't be zero");
    }

    // ---- the source: the month's latest saved Salary day credit ------------------------------------------------

    @Test
    void anUnsavedSource_isRefused() {
        PayrollCredit unsaved = new PayrollCredit(dayDraft(JAN_31, CreditType.SALARY_DAY, PayStructureType.SALARY,
                false, false));

        assertThatThrownBy(() -> adjustment(unsaved, "-248.138958", false, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A month-end adjustment is read from a saved Salary day credit: the credit has no id yet");
    }

    @ParameterizedTest
    @EnumSource(value = CreditType.class, names = {"DAY", "OVERTIME", "WEEK_OFF_WORK", "FESTIVAL_WORK"})
    void aSourceThatIsNotASalaryDayCredit_isRefused(CreditType type) {
        PayrollCredit other = saved(new PayrollCredit(dayDraft(JAN_31, type, PayStructureType.SALARY, false, false)));

        assertThatThrownBy(() -> adjustment(other, "-248.138958", false, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A month-end adjustment is read from a Salary day credit: credit " + other.getId() + " is "
                        + type);
    }

    @Test
    void aCorrectionOrAnotherAdjustment_isNeverTheSource() {
        PayrollCredit correction = saved(PayrollCredit.correction(salaryDay(JAN_31), UUID.randomUUID(), JANUARY,
                new PayrollCredit.CorrectionAmounts(new BigDecimal("-645.16129"), BigDecimal.ZERO, BigDecimal.ZERO,
                        BigDecimal.ZERO, BigDecimal.ZERO, false), "{}", false, false, WRITTEN_AT));
        PayrollCredit earlier = saved(adjustment(salaryDay(JAN_31), "-248.138958", false, false));

        assertThatThrownBy(() -> adjustment(correction, "-124.069479", false, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A month-end adjustment is read from a Salary day credit: credit " + correction.getId()
                        + " is CORRECTION");
        assertThatThrownBy(() -> adjustment(earlier, "-124.069479", false, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A month-end adjustment is read from a Salary day credit: credit " + earlier.getId()
                        + " is MONTH_END_ADJUSTMENT");
    }

    @Test
    void aForfeitedSource_isRefused() {
        PayrollCredit failedTrialDay = unpaidTrialDay();
        failedTrialDay.forfeit();

        assertThatThrownBy(() -> adjustment(failedTrialDay, "-248.138958", true, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A month-end adjustment is never read from a forfeited credit: credit "
                        + failedTrialDay.getId() + " belongs to a failed unpaid trial");
    }

    @Test
    void aSalaryDayCreditPaidUnderAnotherVacancyType_isRefused() {
        PayrollCredit daily = saved(new PayrollCredit(dayDraft(JAN_31, CreditType.SALARY_DAY, PayStructureType.DAILY,
                false, false)));

        assertThatThrownBy(() -> adjustment(daily, "-248.138958", false, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only a Salary vacancy has a month-end adjustment: credit " + daily.getId()
                        + " was paid under DAILY");
    }

    // ---- the date, the number and the payroll month ------------------------------------------------------------

    @Test
    void anAdjustmentDatedInAnotherMonthThanItsSource_isRefused() {
        PayrollCredit source = salaryDay(JAN_31);

        assertThatThrownBy(() -> PayrollCredit.monthEndAdjustment(source, LocalDate.of(2027, 2, 1), FEBRUARY,
                EXAMPLE_4, SNAPSHOT, false, false, WRITTEN_AT, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A month-end adjustment is dated in the month it adjusts: 2027-02-01 is not in the month"
                        + " of the Salary day credit of 2027-01-31");
        assertThatThrownBy(() -> PayrollCredit.monthEndAdjustment(source, LocalDate.of(2026, 12, 31), JANUARY,
                EXAMPLE_4, SNAPSHOT, false, false, WRITTEN_AT, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A month-end adjustment is dated in the month it adjusts: 2026-12-31 is not in the month"
                        + " of the Salary day credit of 2027-01-31");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void anAdjustmentNumberedBelowOne_isRefused(int adjustmentSeq) {
        assertThatThrownBy(() -> PayrollCredit.monthEndAdjustment(salaryDay(JAN_31), JAN_31, JANUARY, EXAMPLE_4,
                SNAPSHOT, false, false, WRITTEN_AT, adjustmentSeq))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A month-end adjustment is numbered from 1, not " + adjustmentSeq);
    }

    /** Once January is released, its adjustment is paid in February; it never counts in a month before January. */
    @Test
    void anAdjustment_isPaidInItsWorkMonthOrALaterOne_neverAnEarlierOne() {
        PayrollCredit later = PayrollCredit.monthEndAdjustment(salaryDay(JAN_31), JAN_31, FEBRUARY, EXAMPLE_4,
                SNAPSHOT, false, false, WRITTEN_AT, 1);

        assertThat(later.getCreditDate()).isEqualTo(JAN_31);
        assertThat(later.getPayrollYearMonth()).isEqualTo(FEBRUARY);
        assertThat(later.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
        assertThatThrownBy(() -> PayrollCredit.monthEndAdjustment(salaryDay(JAN_31), JAN_31, DECEMBER, EXAMPLE_4,
                SNAPSHOT, false, false, WRITTEN_AT, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A credit can't count in a month before the day was worked: credit date 2027-01-31,"
                        + " payroll month 2026-12");
    }

    // ---- the money state and the trial label ------------------------------------------------------------------

    /** Held with the month's undecided unpaid trial: the exit flag and the release time don't matter then. */
    @Test
    void aHeldAdjustment_startsHeld_labelledTrial_whateverTheExit() {
        PayrollCredit held = adjustment(unpaidTrialDay(), "-248.138958", true, false);
        PayrollCredit heldAtTheExit = PayrollCredit.monthEndAdjustment(unpaidTrialDay(), JAN_31, JANUARY, EXAMPLE_4,
                SNAPSHOT, true, true, null, 1);

        for (PayrollCredit credit : new PayrollCredit[] {held, heldAtTheExit}) {
            assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.HELD);
            assertThat(credit.isTrial()).isTrue();
            assertThat(credit.getReleaseKind()).isNull();
            assertThat(credit.getReleasedAt()).isNull();
        }
    }

    /** Never RELEASED with its month: the month it is paid in is never a released one. */
    @Test
    void anAdjustmentNotHeld_withNoExitCoveringItsDay_startsPending() {
        PayrollCredit credit = adjustment(salaryDay(JAN_31), "-248.138958", false, false);

        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
        assertThat(credit.isTrial()).isFalse();
        assertThat(credit.getReleaseKind()).isNull();
        assertThat(credit.getReleasedAt()).isNull();
    }

    /** A leaver: their pay was released at the exit, and so is the month's adjustment that comes after it. */
    @Test
    void anAdjustmentNotHeld_withTheExitCoveringItsDay_startsReleasedAtTheExit() {
        PayrollCredit credit = adjustment(salaryDay(JAN_31), "-153.846154", false, true);

        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(credit.getReleaseKind()).isEqualTo(ReleaseKind.EXIT);
        assertThat(credit.getReleasedAt()).isEqualTo(WRITTEN_AT);
        assertThat(credit.isTrial()).isFalse();
    }

    @Test
    void anAdjustmentReleasedAtTheExit_needsItsReleaseTime() {
        assertThatThrownBy(() -> PayrollCredit.monthEndAdjustment(salaryDay(JAN_31), JAN_31, JANUARY, EXAMPLE_4,
                SNAPSHOT, false, true, null, 1)).isInstanceOf(NullPointerException.class).hasMessage("at");

        PayrollCredit pending = PayrollCredit.monthEndAdjustment(salaryDay(JAN_31), JAN_31, JANUARY, EXAMPLE_4,
                SNAPSHOT, false, false, null, 1);

        assertThat(pending.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
    }

    /** The label says "saved HELD with the month's undecided trial days", not "read from a trial day". */
    @Test
    void theTrialLabel_followsHeld_notTheSourcesLabel() {
        PayrollCredit paidTrialDay = saved(new PayrollCredit(dayDraft(JAN_31, CreditType.SALARY_DAY,
                PayStructureType.SALARY, true, false)));

        assertThat(paidTrialDay.isTrial()).isTrue();
        assertThat(adjustment(paidTrialDay, "-248.138958", false, false).isTrial()).isFalse();
        assertThat(adjustment(salaryDay(JAN_31), "-248.138958", true, false).isTrial()).isTrue();
    }

    /** A held adjustment goes with its trial: released by the start rule when the trial passes, else forfeited. */
    @Test
    void aHeldAdjustment_isReleasedOrForfeitedWithItsTrial() {
        PayrollCredit pending = adjustment(unpaidTrialDay(), "-248.138958", true, false);
        PayrollCredit intoAReleasedMonth = adjustment(unpaidTrialDay(), "-248.138958", true, false);
        PayrollCredit atTheExit = adjustment(unpaidTrialDay(), "-248.138958", true, false);
        PayrollCredit forfeited = adjustment(unpaidTrialDay(), "-248.138958", true, false);

        pending.release(JANUARY, false, false, RELEASED_AT);
        intoAReleasedMonth.release(FEBRUARY, true, false, RELEASED_AT);
        atTheExit.release(JANUARY, false, true, RELEASED_AT);
        forfeited.forfeit();

        assertThat(pending.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
        assertThat(intoAReleasedMonth.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(intoAReleasedMonth.getReleaseKind()).isEqualTo(ReleaseKind.MONTH_RELEASE);
        assertThat(intoAReleasedMonth.getPayrollYearMonth()).isEqualTo(FEBRUARY);
        assertThat(atTheExit.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(atTheExit.getReleaseKind()).isEqualTo(ReleaseKind.EXIT);
        assertThat(atTheExit.getReleasedAt()).isEqualTo(RELEASED_AT);
        assertThat(forfeited.getStatus()).isEqualTo(PayrollCreditStatus.FORFEITED);
    }

    // ---- missing values, and the public constructor ------------------------------------------------------------

    @Test
    void aMissingValue_isRefused_namingIt() {
        PayrollCredit source = salaryDay(JAN_31);

        assertThatThrownBy(() -> PayrollCredit.monthEndAdjustment(null, JAN_31, JANUARY, EXAMPLE_4, SNAPSHOT, false,
                false, WRITTEN_AT, 1)).isInstanceOf(NullPointerException.class).hasMessage("latestSalaryDay");
        assertThatThrownBy(() -> PayrollCredit.monthEndAdjustment(source, null, JANUARY, EXAMPLE_4, SNAPSHOT, false,
                false, WRITTEN_AT, 1)).isInstanceOf(NullPointerException.class).hasMessage("creditDate");
        assertThatThrownBy(() -> PayrollCredit.monthEndAdjustment(source, JAN_31, JANUARY, null, SNAPSHOT, false,
                false, WRITTEN_AT, 1)).isInstanceOf(NullPointerException.class).hasMessage("amount");
        assertThatThrownBy(() -> PayrollCredit.monthEndAdjustment(source, JAN_31, null, EXAMPLE_4, SNAPSHOT, false,
                false, WRITTEN_AT, 1)).isInstanceOf(NullPointerException.class).hasMessage("payrollMonth");
        assertThatThrownBy(() -> PayrollCredit.monthEndAdjustment(source, JAN_31, JANUARY, EXAMPLE_4, null, false,
                false, WRITTEN_AT, 1)).isInstanceOf(NullPointerException.class).hasMessage("settingsSnapshot");
    }

    @Test
    void thePublicConstructor_refusesAMonthEndAdjustment() {
        assertThatThrownBy(() -> new PayrollCredit(dayDraft(JAN_31, CreditType.MONTH_END_ADJUSTMENT,
                PayStructureType.SALARY, false, false)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A month-end adjustment credit is made with PayrollCredit.monthEndAdjustment, which numbers"
                        + " it within its assignment and work month");
    }

    @Test
    void everyOtherCredit_hasNoAdjustmentNumber() {
        PayrollCredit day = salaryDay(JAN_31);
        PayrollCredit correction = PayrollCredit.correction(day, UUID.randomUUID(), JANUARY,
                new PayrollCredit.CorrectionAmounts(new BigDecimal("-645.16129"), BigDecimal.ZERO, BigDecimal.ZERO,
                        BigDecimal.ZERO, BigDecimal.ZERO, false), "{}", false, false, WRITTEN_AT);

        assertThat(day.getAdjustmentSeq()).isNull();
        assertThat(day.isMonthEndAdjustment()).isFalse();
        assertThat(correction.getAdjustmentSeq()).isNull();
        assertThat(correction.isMonthEndAdjustment()).isFalse();
    }
}
