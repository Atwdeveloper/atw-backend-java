package in.anytimework.atwbackend.payroll.credit.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The rules {@link PayrollCredit} keeps by itself (plan §5, §9.5; design §20.1): the net is worked out from the totals
 * (never passed in), every amount is kept to 6 decimals like its column, and only a HELD credit can be released or
 * forfeited. Pure Java: no Spring, no database.
 */
class PayrollCreditTest {

    private static final LocalDate DATE = LocalDate.of(2026, 11, 10);

    /**
     * A credit with these totals (a Daily DAY credit; everything else filled in).
     *
     * @param held whether to save it HELD (an unpaid trial) instead of OPEN
     */
    private static PayrollCredit.Draft draft(String gross, String workerStatutory, String companyStatutory,
                                             String fund, String deductions, boolean held) {
        return new PayrollCredit.Draft(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                DATE, CreditType.DAY, false, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "{}",
                new BigDecimal(gross), new BigDecimal(workerStatutory), new BigDecimal(companyStatutory),
                new BigDecimal(fund), new BigDecimal(deductions), new BigDecimal("0"), false, null, held);
    }

    private static PayrollCredit credit(boolean held) {
        return new PayrollCredit(draft("700", "84", "25.69", "0", "0", held));
    }

    // ---- the net and the money --------------------------------------------------------------------------------

    @Test
    void net_isGrossLessWorkerStatutoryLessTheFundPartLessDeductions() {
        // A Salary ₹9,000 day: ₹336.0739 gross, of which ₹36.0739 (Bonus and EL) goes into the funds, ₹36.21 of
        // worker PF and ESIC, and ₹17.00 of deductions (all the minimum-wage wall allows). The company's ₹20.1361 of
        // statutory is on its bill, not taken from the worker.
        PayrollCredit credit = new PayrollCredit(draft("336.0739", "36.21", "20.1361", "36.0739", "17.00", false));

        assertThat(credit.getNetAmount()).isEqualByComparingTo("246.79");
        assertThat(credit.getNetAmount().scale()).isEqualTo(6);
    }

    @Test
    void everyAmount_isKeptToSixDecimals_roundedHalfUp() {
        PayrollCredit credit = new PayrollCredit(new PayrollCredit.Draft(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), null, DATE, CreditType.DAY, false, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "{}", new BigDecimal("100.1234565"), new BigDecimal("10.0000004"),
                new BigDecimal("3.25"), new BigDecimal("0"), new BigDecimal("0.0000005"), new BigDecimal("33"), true,
                null, false));

        assertThat(credit.getGrossAmount().toPlainString()).isEqualTo("100.123457");
        assertThat(credit.getWorkerStatutoryTotal().toPlainString()).isEqualTo("10.000000");
        assertThat(credit.getCompanyStatutoryTotal().toPlainString()).isEqualTo("3.250000");
        assertThat(credit.getFundTotal().toPlainString()).isEqualTo("0.000000");
        assertThat(credit.getTotalDeductionsApplied().toPlainString()).isEqualTo("0.000001");
        assertThat(credit.getMinWageTopUp().toPlainString()).isEqualTo("33.000000");
        // The net is worked out from the rounded values, so it is exactly what the database CHECK
        // (net = gross - worker statutory - fund - deductions) sees: 100.123457 - 10.000000 - 0 - 0.000001.
        assertThat(credit.getNetAmount().toPlainString()).isEqualTo("90.123456");
    }

    @Test
    void theDraftsFieldsAreKept_andANewCreditIsOpen() {
        PayrollCredit.Draft draft = new PayrollCredit.Draft(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                null, DATE, CreditType.OVERTIME, true, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "{\"facts\":{}}", new BigDecimal("75"), new BigDecimal("0"), new BigDecimal("0"), new BigDecimal("0"),
                new BigDecimal("0"), new BigDecimal("0"), false, 60, false);

        PayrollCredit credit = new PayrollCredit(draft);

        assertThat(credit.getVacancyApplicationId()).isEqualTo(draft.vacancyApplicationId());
        assertThat(credit.getWorkerId()).isEqualTo(draft.workerId());
        assertThat(credit.getCompanyId()).isEqualTo(draft.companyId());
        assertThat(credit.getAttendanceId()).isNull();
        assertThat(credit.getCreditDate()).isEqualTo(DATE);
        assertThat(credit.getCreditType()).isEqualTo(CreditType.OVERTIME);
        assertThat(credit.isTrial()).isTrue();
        assertThat(credit.getVacancyPayStructureId()).isEqualTo(draft.vacancyPayStructureId());
        assertThat(credit.getPayStructureVersionId()).isEqualTo(draft.payStructureVersionId());
        assertThat(credit.getMinimumWageRateId()).isEqualTo(draft.minimumWageRateId());
        assertThat(credit.getSettingsSnapshot()).isEqualTo("{\"facts\":{}}");
        assertThat(credit.getOvertimeMinutes()).isEqualTo(60);
        assertThat(credit.isBelowMinimumWage()).isFalse();
        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.OPEN);
        assertThat(credit.getPayrollMonthCloseId()).isNull();
        assertThat(credit.getCorrectsCreditId()).isNull();
    }

    @Test
    void aMissingRequiredValue_isRefused() {
        PayrollCredit.Draft noWorker = new PayrollCredit.Draft(UUID.randomUUID(), null, UUID.randomUUID(), null, DATE,
                CreditType.DAY, false, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "{}",
                new BigDecimal("700"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, false, null, false);
        PayrollCredit.Draft noGross = new PayrollCredit.Draft(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                null, DATE, CreditType.DAY, false, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "{}", null,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, null, false);

        assertThatThrownBy(() -> new PayrollCredit(noWorker)).isInstanceOf(NullPointerException.class)
                .hasMessage("workerId");
        assertThatThrownBy(() -> new PayrollCredit(noGross)).isInstanceOf(NullPointerException.class)
                .hasMessage("grossAmount");
    }

    // ---- trial: HELD, release, forfeit --------------------------------------------------------------------------

    @Test
    void aCreditOfAnUnpaidTrial_startsHeld() {
        assertThat(credit(true).getStatus()).isEqualTo(PayrollCreditStatus.HELD);
    }

    @Test
    void release_makesAHeldCreditPayable() {
        PayrollCredit credit = credit(true);

        credit.release();

        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.OPEN);
    }

    @Test
    void forfeit_endsAHeldCredit() {
        PayrollCredit credit = credit(true);

        credit.forfeit();

        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.FORFEITED);
    }

    @Test
    void releaseAndForfeit_onlyWorkOnAHeldCredit() {
        PayrollCredit open = credit(false);
        PayrollCredit forfeited = credit(true);
        forfeited.forfeit();

        assertThatThrownBy(open::release).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is OPEN, not HELD");
        assertThatThrownBy(open::forfeit).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is OPEN, not HELD");
        assertThatThrownBy(forfeited::release).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is FORFEITED, not HELD");
        assertThat(open.getStatus()).isEqualTo(PayrollCreditStatus.OPEN);
        assertThat(forfeited.getStatus()).isEqualTo(PayrollCreditStatus.FORFEITED);
    }

    @Test
    void aReleasedCredit_cantBeReleasedOrForfeitedAgain() {
        PayrollCredit credit = credit(true);
        credit.release();

        assertThatThrownBy(credit::release).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(credit::forfeit).isInstanceOf(IllegalStateException.class);
        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.OPEN);
    }
}
