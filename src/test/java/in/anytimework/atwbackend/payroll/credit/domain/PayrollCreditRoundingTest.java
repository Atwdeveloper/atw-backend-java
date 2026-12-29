package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A month-end rounding credit ({@link PayrollCredit#rounding}, payroll redesign step 2c, plan §18 AZ-11): posted at
 * "Close fully" so a worker's month credits at one company add up to the rounded net. It is read from the worker's
 * latest payable credit of that month (assignment, worker, company, vacancy type and versions copied, the attendance row
 * not), dated on the month's last day, never zero, and its net is its gross. It is RELEASED at once by the start rule
 * of a released month: MONTH_RELEASE under Salary, AT_ONCE otherwise. One below zero is "to recover". Only this factory
 * makes one: the public constructor refuses the type. Pure Java: no Spring, no database.
 */
class PayrollCreditRoundingTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate OCT_31 = LocalDate.of(2026, 10, 31);
    /** 00:00 IST on 5 November 2026, the billing day. */
    private static final Instant CLOSED_AT = Instant.parse("2026-11-04T18:30:00Z");
    private static final Instant WRITTEN_AT = Instant.parse("2026-10-05T13:00:00Z");
    private static final String SNAPSHOT = "{\"rule\":\"MONTH_END_ROUNDING\"}";

    // ---- fixtures ---------------------------------------------------------------------------------------------

    private static PayrollCredit saved(PayrollCredit credit) {
        ReflectionTestUtils.setField(credit, "id", UUID.randomUUID());
        return credit;
    }

    /** A day credit with every amount set, so a copied amount would show. */
    private static PayrollCredit.Draft dayDraft(CreditType type, PayStructureType vacancyType, boolean trial,
                                                boolean held, boolean monthEarningsClosed) {
        return new PayrollCredit.Draft(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                OCT_5, OCTOBER, type, trial, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "{\"facts\":{}}", new BigDecimal("645.16129"), new BigDecimal("77.42"), new BigDecimal("83.87"),
                new BigDecimal("24.81"), new BigDecimal("12"), new BigDecimal("5"), true, null, vacancyType, held,
                monthEarningsClosed, false, WRITTEN_AT);
    }

    private static PayrollCredit salaryDay() {
        return saved(new PayrollCredit(dayDraft(CreditType.SALARY_DAY, PayStructureType.SALARY, false, false, false)));
    }

    private static PayrollCredit dailyDay() {
        return saved(new PayrollCredit(dayDraft(CreditType.DAY, PayStructureType.DAILY, false, false, false)));
    }

    private static PayrollCredit rounding(PayrollCredit source, String amount) {
        return PayrollCredit.rounding(source, OCTOBER, new BigDecimal(amount), SNAPSHOT, CLOSED_AT);
    }

    // ---- what it copies, and what it is -----------------------------------------------------------------------

    @Test
    void aRounding_copiesTheAssignmentAndVersionsOfItsSource_butNotItsAttendanceRow_andIsDatedOnTheMonthsLastDay() {
        PayrollCredit source = salaryDay();

        PayrollCredit credit = rounding(source, "0.375");

        assertThat(credit.getCreditType()).isEqualTo(CreditType.ROUNDING);
        assertThat(credit.isRounding()).isTrue();
        assertThat(credit.isCorrection()).isFalse();
        assertThat(credit.isMonthEndAdjustment()).isFalse();
        assertThat(credit.getVacancyApplicationId()).isEqualTo(source.getVacancyApplicationId());
        assertThat(credit.getWorkerId()).isEqualTo(source.getWorkerId());
        assertThat(credit.getCompanyId()).isEqualTo(source.getCompanyId());
        assertThat(credit.getVacancyPayStructureId()).isEqualTo(source.getVacancyPayStructureId());
        assertThat(credit.getPayStructureVersionId()).isEqualTo(source.getPayStructureVersionId());
        assertThat(credit.getMinimumWageRateId()).isEqualTo(source.getMinimumWageRateId());
        assertThat(credit.getVacancyType()).isEqualTo(PayStructureType.SALARY);
        assertThat(credit.getAttendanceId()).isNull();
        assertThat(credit.getCreditDate()).isEqualTo(OCT_31);
        assertThat(credit.getPayrollYearMonth()).isEqualTo(OCTOBER);
        assertThat(credit.getSettingsSnapshot()).isEqualTo(SNAPSHOT);
        assertThat(credit.getOvertimeMinutes()).isNull();
        assertThat(credit.isTrial()).isFalse();
        assertThat(credit.getId()).isNull();
    }

    @Test
    void aRounding_isItsOwnGrossAndNet_withNoStatutoryFundDeductionOrTopUp() {
        PayrollCredit credit = rounding(salaryDay(), "0.375");

        assertThat(credit.getGrossAmount()).isEqualByComparingTo("0.375");
        assertThat(credit.getNetAmount()).isEqualByComparingTo("0.375");
        assertThat(credit.getWorkerStatutoryTotal()).isZero();
        assertThat(credit.getCompanyStatutoryTotal()).isZero();
        assertThat(credit.getFundTotal()).isZero();
        assertThat(credit.getTotalDeductionsApplied()).isZero();
        assertThat(credit.getMinWageTopUp()).isZero();
        assertThat(credit.isBelowMinimumWage()).isFalse();
    }

    @Test
    void aRounding_isReleasedAtOnce_withItsMonthUnderSalary() {
        PayrollCredit credit = rounding(salaryDay(), "0.375");

        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(credit.getReleaseKind()).isEqualTo(ReleaseKind.MONTH_RELEASE);
        assertThat(credit.getReleasedAt()).isEqualTo(CLOSED_AT);
    }

    @Test
    void aRounding_isReleasedAtOnce_underDailyPay() {
        PayrollCredit credit = rounding(dailyDay(), "0.62");

        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(credit.getReleaseKind()).isEqualTo(ReleaseKind.AT_ONCE);
        assertThat(credit.getVacancyType()).isEqualTo(PayStructureType.DAILY);
    }

    @Test
    void aRoundingBelowZero_isToRecover_andOneAboveZeroIsNot() {
        PayrollCredit below = saved(rounding(salaryDay(), "-0.005"));
        PayrollCredit above = saved(rounding(salaryDay(), "0.375"));

        assertThat(PayrollCreditView.isToRecover(below)).isTrue();
        assertThat(PayrollCreditView.isToRecover(above)).isFalse();
    }

    // ---- what it refuses --------------------------------------------------------------------------------------

    @Test
    void aZeroRounding_isRefused_atSixDecimals() {
        assertThatThrownBy(() -> rounding(salaryDay(), "0.0000004"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("can't be zero");
    }

    @Test
    void anUnsavedSource_isRefused() {
        PayrollCredit unsaved = new PayrollCredit(dayDraft(CreditType.SALARY_DAY, PayStructureType.SALARY, false,
                false, false));

        assertThatThrownBy(() -> rounding(unsaved, "0.375")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no id yet");
    }

    @Test
    void aRoundingSource_isRefused() {
        PayrollCredit first = saved(rounding(salaryDay(), "0.375"));

        assertThatThrownBy(() -> rounding(first, "0.10")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("never read from another rounding credit");
    }

    @Test
    void aHeldSource_isRefused() {
        PayrollCredit held = saved(new PayrollCredit(dayDraft(CreditType.SALARY_DAY, PayStructureType.SALARY, true,
                true, false)));

        assertThatThrownBy(() -> rounding(held, "0.375")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("payable credit");
    }

    @Test
    void aSourcePaidInAnotherMonth_isRefused() {
        assertThatThrownBy(() -> PayrollCredit.rounding(salaryDay(), YearMonth.of(2026, 11), new BigDecimal("0.375"),
                SNAPSHOT, CLOSED_AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("paid in 2026-10, not 2026-11");
    }

    @ParameterizedTest
    @EnumSource(value = PayStructureType.class, names = {"SALARY", "DAILY"})
    void thePublicConstructor_refusesARoundingDraft(PayStructureType vacancyType) {
        assertThatThrownBy(() -> new PayrollCredit(dayDraft(CreditType.ROUNDING, vacancyType, false, false, true)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("PayrollCredit.rounding");
    }
}
