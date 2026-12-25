package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The two kinds of statutory line ({@link StatutoryLineKind}, plan §18 AS): a line the engine worked out for an
 * original credit is CALCULATED and kept as given; a correction's line is CORRECTION, either sign, kept to 6 decimals
 * like the columns. Pure Java: no Spring, no database.
 */
class PayrollCreditStatutoryTest {

    private static final UUID CREDIT = UUID.randomUUID();
    private static final UUID EMPLOYEE_PF = UUID.randomUUID();
    private static final UUID RATE = UUID.randomUUID();

    @Test
    void theEnginesLine_isCalculated_andKeptAsGiven() {
        PayrollCreditStatutory line = new PayrollCreditStatutory(CREDIT, EMPLOYEE_PF, RATE, PaidBy.WORKER,
                new BigDecimal("700.000000"), new BigDecimal("84.000000"), null);

        assertThat(line.getLineKind()).isEqualTo(StatutoryLineKind.CALCULATED);
        assertThat(line.getPayrollCreditId()).isEqualTo(CREDIT);
        assertThat(line.getStatutoryComponentId()).isEqualTo(EMPLOYEE_PF);
        assertThat(line.getStatutoryComponentRateId()).isEqualTo(RATE);
        assertThat(line.getPaidBy()).isEqualTo(PaidBy.WORKER);
        assertThat(line.getBaseAmount().toPlainString()).isEqualTo("700.000000");
        assertThat(line.getAmount().toPlainString()).isEqualTo("84.000000");
        assertThat(line.getNote()).isNull();
    }

    @Test
    void aCorrectionLine_isSigned_keptToSixDecimals_andKeepsItsNote() {
        PayrollCreditStatutory line = PayrollCreditStatutory.correction(CREDIT, EMPLOYEE_PF, RATE, PaidBy.WORKER,
                new BigDecimal("-87.5"), new BigDecimal("-10.5000005"), "₹2.10 not deducted: the month's wage ceiling");

        assertThat(line.getLineKind()).isEqualTo(StatutoryLineKind.CORRECTION);
        assertThat(line.getPayrollCreditId()).isEqualTo(CREDIT);
        assertThat(line.getStatutoryComponentId()).isEqualTo(EMPLOYEE_PF);
        assertThat(line.getStatutoryComponentRateId()).isEqualTo(RATE);
        assertThat(line.getPaidBy()).isEqualTo(PaidBy.WORKER);
        assertThat(line.getBaseAmount().toPlainString()).isEqualTo("-87.500000");
        // A tie rounds away from zero, as PostgreSQL rounds a numeric.
        assertThat(line.getAmount().toPlainString()).isEqualTo("-10.500001");
        assertThat(line.getNote()).isEqualTo("₹2.10 not deducted: the month's wage ceiling");
    }

    @Test
    void aCorrectionLine_mayRaiseTheRow_orChangeNothingButItsBase() {
        PayrollCreditStatutory raised = PayrollCreditStatutory.correction(CREDIT, EMPLOYEE_PF, RATE, PaidBy.COMPANY,
                new BigDecimal("125"), new BigDecimal("15"), null);
        PayrollCreditStatutory capped = PayrollCreditStatutory.correction(CREDIT, EMPLOYEE_PF, RATE, PaidBy.WORKER,
                new BigDecimal("125"), BigDecimal.ZERO, "capped");

        assertThat(raised.getAmount().toPlainString()).isEqualTo("15.000000");
        assertThat(capped.getBaseAmount().toPlainString()).isEqualTo("125.000000");
        assertThat(capped.getAmount().toPlainString()).isEqualTo("0.000000");
    }

    @Test
    void aMissingValue_isRefused_namingIt() {
        assertThatThrownBy(() -> PayrollCreditStatutory.correction(CREDIT, EMPLOYEE_PF, RATE, PaidBy.WORKER, null,
                BigDecimal.ONE, null)).isInstanceOf(NullPointerException.class).hasMessage("baseAmount");
        assertThatThrownBy(() -> PayrollCreditStatutory.correction(CREDIT, EMPLOYEE_PF, RATE, PaidBy.WORKER,
                BigDecimal.ONE, null, null)).isInstanceOf(NullPointerException.class).hasMessage("amount");
        assertThatThrownBy(() -> PayrollCreditStatutory.correction(null, EMPLOYEE_PF, RATE, PaidBy.WORKER,
                BigDecimal.ONE, BigDecimal.ONE, null)).isInstanceOf(NullPointerException.class)
                .hasMessage("payrollCreditId");
        assertThatThrownBy(() -> PayrollCreditStatutory.correction(CREDIT, EMPLOYEE_PF, null, PaidBy.WORKER,
                BigDecimal.ONE, BigDecimal.ONE, null)).isInstanceOf(NullPointerException.class)
                .hasMessage("statutoryComponentRateId");
        assertThatThrownBy(() -> new PayrollCreditStatutory(CREDIT, EMPLOYEE_PF, RATE, PaidBy.WORKER, null,
                BigDecimal.ONE, null)).isInstanceOf(NullPointerException.class).hasMessage("baseAmount");
    }
}
