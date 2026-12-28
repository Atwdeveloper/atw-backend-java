package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A correction's arrears line ({@link PayrollCreditEarning#arrears}, plan §18 AS): the change on one component, either
 * sign, kept to 6 decimals like the column, always naming its component, and never zero (a component whose amount
 * doesn't change gets no line). Pure Java: no Spring, no database.
 */
class PayrollCreditEarningTest {

    private static final UUID CREDIT = UUID.randomUUID();
    private static final UUID COMPONENT = UUID.randomUUID();

    private static PayrollCreditEarning arrears(String amount) {
        return PayrollCreditEarning.arrears(CREDIT, COMPONENT, PaySection.BENEFITS, true, false, PayDestination.FUND,
                amount == null ? null : new BigDecimal(amount));
    }

    @Test
    void arrears_keepsTheComponentLinesPlace_withTheChange() {
        PayrollCreditEarning line = arrears("-12.5");

        assertThat(line.getPayrollCreditId()).isEqualTo(CREDIT);
        assertThat(line.getPayComponentId()).isEqualTo(COMPONENT);
        assertThat(line.getLineKind()).isEqualTo(EarningLineKind.ARREARS);
        assertThat(line.getSection()).isEqualTo(PaySection.BENEFITS);
        assertThat(line.isInsidePayRate()).isTrue();
        assertThat(line.isExtraPayPart()).isFalse();
        assertThat(line.getGoesTo()).isEqualTo(PayDestination.FUND);
        assertThat(line.getAmount().toPlainString()).isEqualTo("-12.500000");
    }

    @Test
    void arrears_mayBePositiveOrNegative_keptToSixDecimals_roundedHalfUp() {
        assertThat(arrears("87.5000005").getAmount().toPlainString()).isEqualTo("87.500001");
        // A tie rounds away from zero, as PostgreSQL rounds a numeric.
        assertThat(arrears("-87.5000005").getAmount().toPlainString()).isEqualTo("-87.500001");
        assertThat(arrears("-0.000001").getAmount().toPlainString()).isEqualTo("-0.000001");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.000000", "-0.0000004", "0.0000004"})
    void anArrearsLineOfNoChange_isRefused(String amount) {
        assertThatThrownBy(() -> arrears(amount)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("An arrears line carries a change, so it can't be zero (component " + COMPONENT + ")");
    }

    @Test
    void anArrearsLine_alwaysNamesItsComponent_andItsAmount() {
        assertThatThrownBy(() -> PayrollCreditEarning.arrears(CREDIT, null, PaySection.PAY_RATE_BREAKUP, true, false,
                PayDestination.WALLET, BigDecimal.TEN)).isInstanceOf(NullPointerException.class)
                .hasMessage("payComponentId");
        assertThatThrownBy(() -> arrears(null)).isInstanceOf(NullPointerException.class).hasMessage("amount");
        assertThatThrownBy(() -> PayrollCreditEarning.arrears(null, COMPONENT, PaySection.PAY_RATE_BREAKUP, true,
                false, PayDestination.WALLET, BigDecimal.TEN)).isInstanceOf(NullPointerException.class)
                .hasMessage("payrollCreditId");
    }
}
