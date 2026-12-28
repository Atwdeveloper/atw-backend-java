package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The three kinds of statutory line ({@link StatutoryLineKind}, plan §18 AS): a line the engine worked out for an
 * original credit is CALCULATED and kept as given; a correction's line is CORRECTION, either sign, kept to 6 decimals
 * like the columns; a late notice's arrears line (step 2a-3, plan §18 AT-3) is ARREARS, with a base of 0 and an amount
 * of either sign, its note cut to the column. Pure Java: no Spring, no database.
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

    // =================================================================================================================
    // Arrears lines (step 2a-3)
    // =================================================================================================================

    /**
     * Plan Example 9's line: ₹25.00 of Employee ESIC arrears on the notice's rate row. Arrears pay no new wages, so the
     * base is always 0 (the V85 CHECK holds the same), at the column's 6 decimals; the amount is kept to 6 decimals.
     */
    @Test
    void anArrearsLine_hasABaseOfZero_andItsAmountToSixDecimals() {
        PayrollCreditStatutory line = PayrollCreditStatutory.arrears(CREDIT, EMPLOYEE_PF, RATE, PaidBy.WORKER,
                new BigDecimal("25"), "Arrears: ₹10,000.00 × (1.00% − 0.75%), late government notice of 20-May-2026");

        assertThat(line.getLineKind()).isEqualTo(StatutoryLineKind.ARREARS);
        assertThat(line.getPayrollCreditId()).isEqualTo(CREDIT);
        assertThat(line.getStatutoryComponentId()).isEqualTo(EMPLOYEE_PF);
        assertThat(line.getStatutoryComponentRateId()).isEqualTo(RATE);
        assertThat(line.getPaidBy()).isEqualTo(PaidBy.WORKER);
        assertThat(line.getBaseAmount().toPlainString()).isEqualTo("0.000000");
        assertThat(line.getAmount().toPlainString()).isEqualTo("25.000000");
        assertThat(line.getNote())
                .isEqualTo("Arrears: ₹10,000.00 × (1.00% − 0.75%), late government notice of 20-May-2026");
    }

    /** A rate that went down gives a negative amount (a refund); a tie rounds away from zero, as PostgreSQL does. */
    @Test
    void anArrearsLine_mayBeNegative() {
        PayrollCreditStatutory refund = PayrollCreditStatutory.arrears(CREDIT, EMPLOYEE_PF, RATE, PaidBy.COMPANY,
                new BigDecimal("-25.0000005"), null);

        assertThat(refund.getAmount().toPlainString()).isEqualTo("-25.000001");
        assertThat(refund.getBaseAmount()).isZero();
        assertThat(refund.getNote()).isNull();
    }

    /**
     * A note longer than the column's 300 characters (the working with a ceiling's note appended) is cut to 300, the
     * last one "…"; one of exactly 300 is kept whole.
     */
    @Test
    void anArrearsLinesNote_isCutToTheColumn() {
        String fits = "n".repeat(300);
        String tooLong = "m".repeat(301);

        assertThat(PayrollCreditStatutory.arrears(CREDIT, EMPLOYEE_PF, RATE, PaidBy.WORKER, BigDecimal.ONE, fits)
                .getNote()).isEqualTo(fits);
        assertThat(PayrollCreditStatutory.arrears(CREDIT, EMPLOYEE_PF, RATE, PaidBy.WORKER, BigDecimal.ONE, tooLong)
                .getNote()).hasSize(300).isEqualTo("m".repeat(299) + "…");
    }

    @Test
    void anArrearsLine_missingAValue_isRefused_namingIt() {
        assertThatThrownBy(() -> PayrollCreditStatutory.arrears(CREDIT, EMPLOYEE_PF, RATE, PaidBy.WORKER, null,
                "note")).isInstanceOf(NullPointerException.class).hasMessage("amount");
        assertThatThrownBy(() -> PayrollCreditStatutory.arrears(CREDIT, EMPLOYEE_PF, null, PaidBy.WORKER,
                BigDecimal.ONE, "note")).isInstanceOf(NullPointerException.class)
                .hasMessage("statutoryComponentRateId");
        assertThatThrownBy(() -> PayrollCreditStatutory.arrears(CREDIT, EMPLOYEE_PF, RATE, null, BigDecimal.ONE,
                "note")).isInstanceOf(NullPointerException.class).hasMessage("paidBy");
    }
}
