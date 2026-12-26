package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.ReleaseKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link PayrollCreditView#isToRecover}, the "to recover" rule the credit detail and the pay slip share (plan §18
 * AS-10, AS-65; payroll redesign step 2b, R14): a RELEASED credit whose net is below zero and that lowers pay released
 * before it. A correction always does. A month-end adjustment only when some of its month's Salary day pay was released
 * before it was: a leaver's adjustment posted after the exit, or a difference paid after its month's release. One
 * released in the same batch as the month's Salary days (each release stamps one time on everything it releases) was
 * netted there. Pure Java: no Spring, no database.
 *
 * <p>The month is January 2027; the leaver's adjustment is the calculator's (−153.846154).</p>
 */
class PayrollCreditViewTest {

    private static final LocalDate JAN_31 = LocalDate.of(2027, 1, 31);
    private static final YearMonth JANUARY = YearMonth.of(2027, 1);
    private static final YearMonth FEBRUARY = YearMonth.of(2027, 2);
    private static final Instant WRITTEN_AT = Instant.parse("2027-01-31T19:30:00Z");
    /** When January's Salary days were released (at the exit, or with January). */
    private static final Instant SALARY_RELEASED_AT = Instant.parse("2027-02-02T20:00:00Z");
    private static final Instant RELEASED_AT = Instant.parse("2027-03-02T20:00:00Z");

    private static PayrollCredit saved(PayrollCredit credit) {
        ReflectionTestUtils.setField(credit, "id", UUID.randomUUID());
        return credit;
    }

    /** A saved Salary day credit of 31 January: HELD in an undecided unpaid trial, else PENDING or exit-released. */
    private static PayrollCredit salaryDay(boolean held, boolean exitReleased) {
        return saved(new PayrollCredit(new PayrollCredit.Draft(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), JAN_31, JANUARY, CreditType.SALARY_DAY, held, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "{}", new BigDecimal("645.16129"), new BigDecimal("77.42"), new BigDecimal("83.87"),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, null, PayStructureType.SALARY, held, false,
                exitReleased, WRITTEN_AT)));
    }

    private static PayrollCredit adjustment(String amount, boolean held, boolean exitReleased) {
        return saved(PayrollCredit.monthEndAdjustment(salaryDay(held, exitReleased), JAN_31, JANUARY,
                new BigDecimal(amount), "{}", held, exitReleased, WRITTEN_AT, 1));
    }

    /** What a month release's or an exit's bulk UPDATE does to a PENDING credit: one time on all it releases. */
    private static void releasedInABatch(PayrollCredit credit, ReleaseKind kind, Instant at) {
        ReflectionTestUtils.setField(credit, "status", PayrollCreditStatus.RELEASED);
        ReflectionTestUtils.setField(credit, "releaseKind", kind);
        ReflectionTestUtils.setField(credit, "releasedAt", at);
    }

    /** A month whose first Salary day was released at {@code at} ({@code null}: none released yet). */
    private static Supplier<Instant> salaryFirstReleasedAt(Instant at) {
        return () -> at;
    }

    // ---- month-end adjustments (R14) --------------------------------------------------------------------------

    /** The leaver: their January was released at the exit, then the adjustment was posted (released at once). */
    @Test
    void aNegativeAdjustmentPostedAfterTheExitReleasedTheMonth_isToRecover() {
        PayrollCredit leaver = adjustment("-153.846154", false, true);

        assertThat(leaver.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(leaver.getReleaseKind()).isEqualTo(ReleaseKind.EXIT);
        assertThat(leaver.getReleasedAt()).isEqualTo(WRITTEN_AT);
        assertThat(PayrollCreditView.isToRecover(leaver, salaryFirstReleasedAt(WRITTEN_AT.minusSeconds(3600))))
                .isTrue();
    }

    /** A difference posted after January's release is paid in February: it lowers pay January already released. */
    @Test
    void aNegativeDifferencePaidInALaterMonth_isToRecover_onceReleased() {
        PayrollCredit late = saved(PayrollCredit.monthEndAdjustment(salaryDay(false, false), JAN_31, FEBRUARY,
                new BigDecimal("-124.069479"), "{}", false, false, WRITTEN_AT, 2));
        assertThat(PayrollCreditView.isToRecover(late, salaryFirstReleasedAt(SALARY_RELEASED_AT)))
                .as("still PENDING in February").isFalse();

        releasedInABatch(late, ReleaseKind.MONTH_RELEASE, RELEASED_AT);

        assertThat(PayrollCreditView.isToRecover(late, salaryFirstReleasedAt(SALARY_RELEASED_AT))).isTrue();
    }

    /**
     * Released in the same batch as the month's Salary days, it was netted there: the month's own release, an exit
     * that released a PENDING month, or a trial's release into a later month.
     */
    @Test
    void aNegativeAdjustmentReleasedWithItsMonthsSalaryDays_isNotToRecover() {
        PayrollCredit withItsMonth = adjustment("-248.138958", false, false);
        releasedInABatch(withItsMonth, ReleaseKind.MONTH_RELEASE, SALARY_RELEASED_AT);
        PayrollCredit atTheExit = adjustment("-248.138958", false, false);
        releasedInABatch(atTheExit, ReleaseKind.EXIT, SALARY_RELEASED_AT);
        PayrollCredit withItsTrial = adjustment("-248.138958", true, false);
        withItsTrial.release(FEBRUARY, true, false, SALARY_RELEASED_AT);

        assertThat(withItsTrial.getReleaseKind()).isEqualTo(ReleaseKind.MONTH_RELEASE);
        assertThat(withItsTrial.getPayrollYearMonth()).as("moved into a later month").isEqualTo(FEBRUARY);
        for (PayrollCredit adjustment : new PayrollCredit[] {withItsMonth, atTheExit, withItsTrial}) {
            assertThat(PayrollCreditView.isToRecover(adjustment, salaryFirstReleasedAt(SALARY_RELEASED_AT)))
                    .as(adjustment.getReleaseKind().name()).isFalse();
        }
    }

    /** A released adjustment whose month has no released Salary day (all forfeited, say) lowers nothing released. */
    @Test
    void aNegativeAdjustmentOfAMonthWithNoReleasedSalaryDay_isNotToRecover() {
        PayrollCredit leaver = adjustment("-153.846154", false, true);

        assertThat(PayrollCreditView.isToRecover(leaver, salaryFirstReleasedAt(null))).isFalse();
    }

    /** Nothing is released yet, so nothing is owed back: the cut comes off the month's pay when it is released. */
    @Test
    void aNegativeAdjustmentNotReleased_isNotToRecover_andTheMonthIsNeverRead() {
        PayrollCredit pending = adjustment("-248.138958", false, false);
        PayrollCredit held = adjustment("-248.138958", true, false);
        PayrollCredit forfeited = adjustment("-248.138958", true, false);
        forfeited.forfeit();
        Supplier<Instant> neverRead = () -> {
            throw new AssertionError("the month's Salary days are read only for a RELEASED adjustment below zero");
        };

        assertThat(pending.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
        assertThat(PayrollCreditView.isToRecover(pending, neverRead)).isFalse();
        assertThat(PayrollCreditView.isToRecover(held, neverRead)).isFalse();
        assertThat(PayrollCreditView.isToRecover(forfeited, neverRead)).isFalse();
    }

    @Test
    void aPositiveAdjustmentReleasedAtTheExit_isNotToRecover() {
        PayrollCredit raise = adjustment("66.666667", false, true);

        assertThat(raise.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(PayrollCreditView.isToRecover(raise, salaryFirstReleasedAt(SALARY_RELEASED_AT))).isFalse();
    }

    /** The one-argument form is for credits that can't be adjustments: it refuses one rather than guess. */
    @Test
    void theOneArgumentForm_refusesAMonthEndAdjustment() {
        PayrollCredit leaver = adjustment("-153.846154", false, true);

        assertThatThrownBy(() -> PayrollCreditView.isToRecover(leaver))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("month's Salary day credits");
    }

    // ---- the other credits ------------------------------------------------------------------------------------

    @Test
    void aNegativeCorrectionReleasedAtTheExit_isToRecover_butAReleasedOriginalNeverIs() {
        PayrollCredit original = salaryDay(false, true);
        PayrollCredit correction = PayrollCredit.correction(original, UUID.randomUUID(), JANUARY,
                new PayrollCredit.CorrectionAmounts(new BigDecimal("-645.16129"), new BigDecimal("-77.42"),
                        new BigDecimal("-83.87"), BigDecimal.ZERO, BigDecimal.ZERO, false), "{}", false, true,
                WRITTEN_AT);

        assertThat(original.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(PayrollCreditView.isToRecover(original)).isFalse();
        assertThat(correction.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(correction.getNetAmount()).isNegative();
        assertThat(PayrollCreditView.isToRecover(correction)).isTrue();
    }
}
