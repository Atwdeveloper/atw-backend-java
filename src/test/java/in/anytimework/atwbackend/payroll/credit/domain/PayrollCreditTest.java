package in.anytimework.atwbackend.payroll.credit.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The rules {@link PayrollCredit} keeps by itself (plan §5, §9.5; design §20.1): the net is worked out from the totals
 * (never passed in), every amount is kept to 6 decimals like its column, only a HELD credit can be released or
 * forfeited, a credit is never paid in a month before its work month (plan §18 AJ-17), and the month close moves a
 * credit only from the statuses it may leave. Pure Java: no Spring, no database.
 */
class PayrollCreditTest {

    private static final LocalDate DATE = LocalDate.of(2026, 11, 10);
    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final YearMonth DECEMBER = YearMonth.of(2026, 12);
    private static final UUID CLOSE = UUID.randomUUID();

    /**
     * A credit with these totals (a Daily DAY credit of {@link #DATE}, paid in its work month; everything else filled
     * in).
     *
     * @param held whether to save it HELD (an unpaid trial) instead of OPEN
     */
    private static PayrollCredit.Draft draft(String gross, String workerStatutory, String companyStatutory,
                                             String fund, String deductions, boolean held) {
        return draft(gross, workerStatutory, companyStatutory, fund, deductions, NOVEMBER, held, null);
    }

    /** As above, paid in {@code payrollMonth}, joining {@code earningsCloseId} when the month's earnings are closed. */
    private static PayrollCredit.Draft draft(String gross, String workerStatutory, String companyStatutory,
                                             String fund, String deductions, YearMonth payrollMonth, boolean held,
                                             UUID earningsCloseId) {
        return new PayrollCredit.Draft(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                DATE, payrollMonth, CreditType.DAY, false, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "{}", new BigDecimal(gross), new BigDecimal(workerStatutory), new BigDecimal(companyStatutory),
                new BigDecimal(fund), new BigDecimal(deductions), new BigDecimal("0"), false, null, held,
                earningsCloseId);
    }

    private static PayrollCredit credit(boolean held) {
        return new PayrollCredit(draft("700", "84", "25.69", "0", "0", held));
    }

    /** A credit of {@link #DATE} paid in {@code payrollMonth}. */
    private static PayrollCredit credit(YearMonth payrollMonth, boolean held, UUID earningsCloseId) {
        return new PayrollCredit(draft("700", "84", "25.69", "0", "0", payrollMonth, held, earningsCloseId));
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
                UUID.randomUUID(), null, DATE, NOVEMBER, CreditType.DAY, false, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "{}", new BigDecimal("100.1234565"), new BigDecimal("10.0000004"),
                new BigDecimal("3.25"), new BigDecimal("0"), new BigDecimal("0.0000005"), new BigDecimal("33"), true,
                null, false, null));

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
                null, DATE, NOVEMBER, CreditType.OVERTIME, true, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "{\"facts\":{}}", new BigDecimal("75"), new BigDecimal("0"), new BigDecimal("0"),
                new BigDecimal("0"), new BigDecimal("0"), new BigDecimal("0"), false, 60, false, null);

        PayrollCredit credit = new PayrollCredit(draft);

        assertThat(credit.getVacancyApplicationId()).isEqualTo(draft.vacancyApplicationId());
        assertThat(credit.getWorkerId()).isEqualTo(draft.workerId());
        assertThat(credit.getCompanyId()).isEqualTo(draft.companyId());
        assertThat(credit.getAttendanceId()).isNull();
        assertThat(credit.getCreditDate()).isEqualTo(DATE);
        assertThat(credit.getPayrollMonth()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(credit.getPayrollYearMonth()).isEqualTo(NOVEMBER);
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
                NOVEMBER, CreditType.DAY, false, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "{}",
                new BigDecimal("700"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, false, null, false, null);
        PayrollCredit.Draft noGross = new PayrollCredit.Draft(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                null, DATE, NOVEMBER, CreditType.DAY, false, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "{}", null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false,
                null, false, null);
        PayrollCredit.Draft noPayrollMonth = new PayrollCredit.Draft(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), null, DATE, null, CreditType.DAY, false, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "{}", new BigDecimal("700"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, false, null, false, null);

        assertThatThrownBy(() -> new PayrollCredit(noWorker)).isInstanceOf(NullPointerException.class)
                .hasMessage("workerId");
        assertThatThrownBy(() -> new PayrollCredit(noGross)).isInstanceOf(NullPointerException.class)
                .hasMessage("grossAmount");
        assertThatThrownBy(() -> new PayrollCredit(noPayrollMonth)).isInstanceOf(NullPointerException.class)
                .hasMessage("payrollMonth");
    }

    // ---- the payroll month (plan §18 AJ-17) ----------------------------------------------------------------------

    @Test
    void constructor_withALaterPayrollMonth_keepsTheWorkDate_andCountsInTheLaterMonth() {
        // A November day credited after November was fully closed is paid in December.
        PayrollCredit credit = credit(DECEMBER, false, null);

        assertThat(credit.getCreditDate()).isEqualTo(DATE);
        assertThat(credit.getPayrollMonth()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(credit.getPayrollYearMonth()).isEqualTo(DECEMBER);
        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.OPEN);
        assertThat(credit.getPayrollMonthCloseId()).isNull();
    }

    @Test
    void constructor_withAPayrollMonthBeforeTheWorkMonth_isRefused() {
        assertThatThrownBy(() -> credit(OCTOBER, false, null)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A credit can't count in a month before the day was worked: credit date 2026-11-10,"
                        + " payroll month 2026-10");
    }

    @Test
    void constructor_withAnEarningsClose_startsEarningsClosedInThatClose() {
        // Made between the 1st and the billing day: it still counts in the month whose earnings are closed.
        PayrollCredit credit = credit(NOVEMBER, false, CLOSE);

        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.EARNINGS_CLOSED);
        assertThat(credit.getPayrollMonthCloseId()).isEqualTo(CLOSE);
        assertThat(credit.getPayrollYearMonth()).isEqualTo(NOVEMBER);
    }

    @Test
    void constructor_heldWithAnEarningsClose_isRefused() {
        assertThatThrownBy(() -> credit(NOVEMBER, true, CLOSE)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("A HELD credit can't join a month's earnings close");
    }

    // ---- trial: HELD, release, forfeit --------------------------------------------------------------------------

    @Test
    void aCreditOfAnUnpaidTrial_startsHeld() {
        assertThat(credit(true).getStatus()).isEqualTo(PayrollCreditStatus.HELD);
    }

    @Test
    void release_makesAHeldCreditPayable() {
        PayrollCredit credit = credit(true);

        credit.release(NOVEMBER, null);

        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.OPEN);
        assertThat(credit.getPayrollYearMonth()).isEqualTo(NOVEMBER);
        assertThat(credit.getPayrollMonthCloseId()).isNull();
    }

    @Test
    void release_intoALaterMonth_movesThePayrollMonth_andKeepsTheWorkDate() {
        // The trial passed after November was fully closed: the held November day is paid in December.
        PayrollCredit credit = credit(true);

        credit.release(DECEMBER, null);

        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.OPEN);
        assertThat(credit.getPayrollMonth()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(credit.getCreditDate()).isEqualTo(DATE);
    }

    @Test
    void release_intoAMonthWhoseEarningsAreClosed_startsEarningsClosedWithItsClose() {
        PayrollCredit credit = credit(true);

        credit.release(NOVEMBER, CLOSE);

        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.EARNINGS_CLOSED);
        assertThat(credit.getPayrollMonthCloseId()).isEqualTo(CLOSE);
    }

    @Test
    void release_intoAMonthBeforeTheWorkMonth_isRefused_andTheCreditStaysHeld() {
        PayrollCredit credit = credit(true);

        assertThatThrownBy(() -> credit.release(OCTOBER, null)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A credit can't count in a month before the day was worked: credit date 2026-11-10,"
                        + " payroll month 2026-10");
        assertThatThrownBy(() -> credit.release(null, null)).isInstanceOf(NullPointerException.class)
                .hasMessage("payrollMonth");
        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.HELD);
        assertThat(credit.getPayrollYearMonth()).isEqualTo(NOVEMBER);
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

        assertThatThrownBy(() -> open.release(NOVEMBER, null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is OPEN, not HELD");
        assertThatThrownBy(open::forfeit).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is OPEN, not HELD");
        assertThatThrownBy(() -> forfeited.release(NOVEMBER, null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is FORFEITED, not HELD");
        assertThat(open.getStatus()).isEqualTo(PayrollCreditStatus.OPEN);
        assertThat(forfeited.getStatus()).isEqualTo(PayrollCreditStatus.FORFEITED);
    }

    @Test
    void aReleasedCredit_cantBeReleasedOrForfeitedAgain() {
        PayrollCredit credit = credit(true);
        credit.release(NOVEMBER, null);

        assertThatThrownBy(() -> credit.release(NOVEMBER, null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(credit::forfeit).isInstanceOf(IllegalStateException.class);
        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.OPEN);
    }

    // ---- the month close ----------------------------------------------------------------------------------------

    @Test
    void markEarningsClosed_movesAnOpenCredit_intoTheClose() {
        PayrollCredit credit = credit(false);

        credit.markEarningsClosed(CLOSE);

        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.EARNINGS_CLOSED);
        assertThat(credit.getPayrollMonthCloseId()).isEqualTo(CLOSE);
    }

    @Test
    void markEarningsClosed_onACreditThatIsntOpen_isRefused() {
        PayrollCredit held = credit(true);
        PayrollCredit earningsClosed = credit(NOVEMBER, false, CLOSE);

        assertThatThrownBy(() -> held.markEarningsClosed(CLOSE)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is HELD, not OPEN");
        assertThatThrownBy(() -> earningsClosed.markEarningsClosed(UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("is EARNINGS_CLOSED, not OPEN");
        assertThat(held.getStatus()).isEqualTo(PayrollCreditStatus.HELD);
        assertThat(earningsClosed.getPayrollMonthCloseId()).isEqualTo(CLOSE);
    }

    @Test
    void markFullyClosed_movesAnOpenOrEarningsClosedCredit_toPendingWalletCredit() {
        PayrollCredit open = credit(false);
        PayrollCredit earningsClosed = credit(NOVEMBER, false, CLOSE);

        open.markFullyClosed(CLOSE);
        earningsClosed.markFullyClosed(CLOSE);

        assertThat(open.getStatus()).isEqualTo(PayrollCreditStatus.PENDING_WALLET_CREDIT);
        assertThat(open.getPayrollMonthCloseId()).isEqualTo(CLOSE);
        assertThat(earningsClosed.getStatus()).isEqualTo(PayrollCreditStatus.PENDING_WALLET_CREDIT);
    }

    @Test
    void markFullyClosed_onAHeldForfeitedOrClosedCredit_isRefused() {
        PayrollCredit held = credit(true);
        PayrollCredit forfeited = credit(true);
        forfeited.forfeit();
        PayrollCredit closed = credit(false);
        closed.markFullyClosed(CLOSE);

        assertThatThrownBy(() -> held.markFullyClosed(CLOSE)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is HELD, not OPEN or EARNINGS_CLOSED");
        assertThatThrownBy(() -> forfeited.markFullyClosed(CLOSE)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is FORFEITED, not OPEN or EARNINGS_CLOSED");
        assertThatThrownBy(() -> closed.markFullyClosed(CLOSE)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is PENDING_WALLET_CREDIT, not OPEN or EARNINGS_CLOSED");
        assertThat(held.getStatus()).isEqualTo(PayrollCreditStatus.HELD);
        assertThat(forfeited.getStatus()).isEqualTo(PayrollCreditStatus.FORFEITED);
    }
}
