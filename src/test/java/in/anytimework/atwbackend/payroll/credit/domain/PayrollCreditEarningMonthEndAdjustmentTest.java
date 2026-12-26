package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
 * A month-end adjustment credit's one earning line ({@link PayrollCreditEarning#monthEndAdjustment}, payroll redesign
 * step 2b, rule R2): the whole change, either sign, kept to 6 decimals like the column, with no component, inside the
 * pay rate in the Pay rate breakup section, not extra pay, paid to the wallet, and never zero. Its amount is the
 * credit's gross, so the credit's totals stay the sum of its lines. Pure Java: no Spring, no database.
 */
class PayrollCreditEarningMonthEndAdjustmentTest {

    private static final UUID CREDIT = UUID.randomUUID();

    private static PayrollCreditEarning line(String amount) {
        return PayrollCreditEarning.monthEndAdjustment(CREDIT, amount == null ? null : new BigDecimal(amount));
    }

    @Test
    void theLine_isTheWholeChange_insideThePayRate_paidToTheWallet_withNoComponent() {
        PayrollCreditEarning line = line("-248.138958");

        assertThat(line.getPayrollCreditId()).isEqualTo(CREDIT);
        assertThat(line.getPayComponentId()).isNull();
        assertThat(line.getLineKind()).isEqualTo(EarningLineKind.MONTH_END_ADJUSTMENT);
        assertThat(line.getSection()).isEqualTo(PaySection.PAY_RATE_BREAKUP);
        assertThat(line.isInsidePayRate()).isTrue();
        assertThat(line.isExtraPayPart()).isFalse();
        assertThat(line.getGoesTo()).isEqualTo(PayDestination.WALLET);
        assertThat(line.getAmount().toPlainString()).isEqualTo("-248.138958");
    }

    @Test
    void theLine_mayBePositiveOrNegative_keptToSixDecimals_roundedHalfUp() {
        assertThat(line("66.666667").getAmount().toPlainString()).isEqualTo("66.666667");
        assertThat(line("1600").getAmount().toPlainString()).isEqualTo("1600.000000");
        // A tie rounds away from zero, as PostgreSQL rounds a numeric.
        assertThat(line("-248.1389575").getAmount().toPlainString()).isEqualTo("-248.138958");
        assertThat(line("66.6666665").getAmount().toPlainString()).isEqualTo("66.666667");
        assertThat(line("-0.0000005").getAmount().toPlainString()).isEqualTo("-0.000001");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.000000", "0.0000004", "-0.0000004"})
    void aLineOfNoChange_isRefused(String amount) {
        assertThatThrownBy(() -> line(amount)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A month-end adjustment line carries a change, so it can't be zero (credit " + CREDIT
                        + ")");
    }

    @Test
    void aLine_alwaysNamesItsCreditAndItsAmount() {
        assertThatThrownBy(() -> line(null)).isInstanceOf(NullPointerException.class).hasMessage("amount");
        assertThatThrownBy(() -> PayrollCreditEarning.monthEndAdjustment(null, new BigDecimal("-248.138958")))
                .isInstanceOf(NullPointerException.class).hasMessage("payrollCreditId");
    }

    /** The credit and its line round the same 7-decimal figure the same way, so the gross is the sum of the lines. */
    @Test
    void theLinesAmount_isTheCreditsGross() {
        PayrollCredit source = new PayrollCredit(new PayrollCredit.Draft(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2027, 1, 31), YearMonth.of(2027, 1),
                CreditType.SALARY_DAY, false, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "{}",
                new BigDecimal("645.16129"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, false, null, PayStructureType.SALARY, false, false, false,
                Instant.parse("2027-01-31T19:30:00Z")));
        ReflectionTestUtils.setField(source, "id", UUID.randomUUID());
        BigDecimal change = new BigDecimal("-248.1389575");

        PayrollCredit credit = PayrollCredit.monthEndAdjustment(source, LocalDate.of(2027, 1, 31),
                YearMonth.of(2027, 1), change, "{}", false, false, Instant.parse("2027-01-31T19:30:00Z"), 1);
        ReflectionTestUtils.setField(credit, "id", UUID.randomUUID());
        PayrollCreditEarning line = PayrollCreditEarning.monthEndAdjustment(credit.getId(), change);

        assertThat(line.getPayrollCreditId()).isEqualTo(credit.getId());
        assertThat(line.getAmount()).isEqualTo(credit.getGrossAmount());
        assertThat(line.getAmount().toPlainString()).isEqualTo("-248.138958");
    }
}
