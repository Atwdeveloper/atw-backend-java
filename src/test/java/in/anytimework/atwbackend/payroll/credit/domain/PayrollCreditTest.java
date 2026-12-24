package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The rules {@link PayrollCredit} keeps by itself (plan §5, §9.5, §18 AJ-17, AJ-19 to AJ-21, AR-1 to AR-3): the net is
 * worked out from the totals (never passed in), every amount is kept to 6 decimals like its column, a credit is never
 * paid in a month before its work month, a new credit starts by the start rule (HELD, RELEASED at once / with its month
 * / at the exit, or PENDING), and only a HELD credit can be released or forfeited. Pure Java: no Spring, no database.
 */
class PayrollCreditTest {

    private static final LocalDate DATE = LocalDate.of(2026, 11, 10);
    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final YearMonth DECEMBER = YearMonth.of(2026, 12);
    private static final Instant WRITTEN_AT = Instant.parse("2026-11-11T04:30:00Z");
    private static final Instant RELEASED_AT = Instant.parse("2026-12-02T20:00:00Z");

    /** The parts of a draft that decide its money state. */
    private record Start(PayStructureType vacancyType, boolean held, boolean monthEarningsClosed, boolean exitReleased,
                         Instant at) {

        static Start daily() {
            return new Start(PayStructureType.DAILY, false, false, false, WRITTEN_AT);
        }

        static Start salary(boolean monthEarningsClosed, boolean exitReleased) {
            return new Start(PayStructureType.SALARY, false, monthEarningsClosed, exitReleased, WRITTEN_AT);
        }

        static Start held(PayStructureType vacancyType) {
            return new Start(vacancyType, true, false, false, WRITTEN_AT);
        }
    }

    /** A draft with these totals: a day credit of {@link #DATE} that fits the vacancy type, the rest filled in. */
    private static PayrollCredit.Draft draft(String gross, String workerStatutory, String companyStatutory,
                                             String fund, String deductions, YearMonth payrollMonth, Start start) {
        CreditType type = start.vacancyType() == PayStructureType.SALARY ? CreditType.SALARY_DAY : CreditType.DAY;
        return new PayrollCredit.Draft(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                DATE, payrollMonth, type, false, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "{}", new BigDecimal(gross), new BigDecimal(workerStatutory), new BigDecimal(companyStatutory),
                new BigDecimal(fund), new BigDecimal(deductions), new BigDecimal("0"), false, null,
                start.vacancyType(), start.held(), start.monthEarningsClosed(), start.exitReleased(), start.at());
    }

    /** A credit of {@link #DATE} paid in {@code payrollMonth}. */
    private static PayrollCredit credit(YearMonth payrollMonth, Start start) {
        return new PayrollCredit(draft("700", "84", "25.69", "0", "0", payrollMonth, start));
    }

    private static PayrollCredit credit(Start start) {
        return credit(NOVEMBER, start);
    }

    /** A draft with one value left out (the rest filled in): {@code missing} names it. */
    private static PayrollCredit.Draft draftWithout(String missing) {
        return new PayrollCredit.Draft(UUID.randomUUID(), missing.equals("workerId") ? null : UUID.randomUUID(),
                UUID.randomUUID(), null, DATE, missing.equals("payrollMonth") ? null : NOVEMBER, CreditType.DAY, false,
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "{}",
                missing.equals("grossAmount") ? null : new BigDecimal("700"), BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, null,
                missing.equals("vacancyType") ? null : PayStructureType.DAILY, false, false, false,
                missing.equals("at") ? null : WRITTEN_AT);
    }

    // ---- the net and the money --------------------------------------------------------------------------------

    @Test
    void net_isGrossLessWorkerStatutoryLessTheFundPartLessDeductions() {
        // A Salary ₹9,000 day: ₹336.0739 gross, of which ₹36.0739 (Bonus and EL) goes into the funds, ₹36.21 of
        // worker PF and ESIC, and ₹17.00 of deductions (all the minimum-wage wall allows). The company's ₹20.1361 of
        // statutory is on its bill, not taken from the worker.
        PayrollCredit credit = new PayrollCredit(draft("336.0739", "36.21", "20.1361", "36.0739", "17.00", NOVEMBER,
                Start.salary(false, false)));

        assertThat(credit.getNetAmount()).isEqualByComparingTo("246.79");
        assertThat(credit.getNetAmount().scale()).isEqualTo(6);
    }

    @Test
    void everyAmount_isKeptToSixDecimals_roundedHalfUp() {
        PayrollCredit credit = new PayrollCredit(new PayrollCredit.Draft(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), null, DATE, NOVEMBER, CreditType.DAY, false, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "{}", new BigDecimal("100.1234565"), new BigDecimal("10.0000004"),
                new BigDecimal("3.25"), new BigDecimal("0"), new BigDecimal("0.0000005"), new BigDecimal("33"), true,
                null, PayStructureType.DAILY, false, false, false, WRITTEN_AT));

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
    void theDraftsFieldsAreKept() {
        PayrollCredit.Draft draft = new PayrollCredit.Draft(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                null, DATE, NOVEMBER, CreditType.OVERTIME, true, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "{\"facts\":{}}", new BigDecimal("75"), new BigDecimal("0"), new BigDecimal("0"),
                new BigDecimal("0"), new BigDecimal("0"), new BigDecimal("0"), false, 60, PayStructureType.HOURLY,
                false, false, false, WRITTEN_AT);

        PayrollCredit credit = new PayrollCredit(draft);

        assertThat(credit.getVacancyApplicationId()).isEqualTo(draft.vacancyApplicationId());
        assertThat(credit.getWorkerId()).isEqualTo(draft.workerId());
        assertThat(credit.getCompanyId()).isEqualTo(draft.companyId());
        assertThat(credit.getAttendanceId()).isNull();
        assertThat(credit.getCreditDate()).isEqualTo(DATE);
        assertThat(credit.getPayrollMonth()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(credit.getPayrollYearMonth()).isEqualTo(NOVEMBER);
        assertThat(credit.getCreditType()).isEqualTo(CreditType.OVERTIME);
        assertThat(credit.getVacancyType()).isEqualTo(PayStructureType.HOURLY);
        assertThat(credit.isTrial()).isTrue();
        assertThat(credit.getVacancyPayStructureId()).isEqualTo(draft.vacancyPayStructureId());
        assertThat(credit.getPayStructureVersionId()).isEqualTo(draft.payStructureVersionId());
        assertThat(credit.getMinimumWageRateId()).isEqualTo(draft.minimumWageRateId());
        assertThat(credit.getSettingsSnapshot()).isEqualTo("{\"facts\":{}}");
        assertThat(credit.getOvertimeMinutes()).isEqualTo(60);
        assertThat(credit.isBelowMinimumWage()).isFalse();
        assertThat(credit.getCorrectsCreditId()).isNull();
    }

    @Test
    void aMissingRequiredValue_isRefused() {
        for (String required : List.of("workerId", "grossAmount", "payrollMonth", "vacancyType")) {
            assertThatThrownBy(() -> new PayrollCredit(draftWithout(required)))
                    .isInstanceOf(NullPointerException.class).hasMessage(required);
        }
    }

    @Test
    void aCreditReleasedAtOnce_needsItsReleaseTime_butAPendingOrHeldOneDoesnt() {
        assertThatThrownBy(() -> new PayrollCredit(draftWithout("at"))).isInstanceOf(NullPointerException.class)
                .hasMessage("at");

        PayrollCredit pending = credit(new Start(PayStructureType.SALARY, false, false, false, null));
        PayrollCredit held = credit(new Start(PayStructureType.DAILY, true, false, false, null));

        assertThat(pending.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
        assertThat(held.getStatus()).isEqualTo(PayrollCreditStatus.HELD);
    }

    // ---- the payroll month (plan §18 AJ-17) ----------------------------------------------------------------------

    @Test
    void constructor_withALaterPayrollMonth_keepsTheWorkDate_andCountsInTheLaterMonth() {
        // A November day credited after November was fully closed is paid in December.
        PayrollCredit credit = credit(DECEMBER, Start.daily());

        assertThat(credit.getCreditDate()).isEqualTo(DATE);
        assertThat(credit.getPayrollMonth()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(credit.getPayrollYearMonth()).isEqualTo(DECEMBER);
    }

    @Test
    void constructor_withAPayrollMonthBeforeTheWorkMonth_isRefused() {
        assertThatThrownBy(() -> credit(OCTOBER, Start.daily())).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A credit can't count in a month before the day was worked: credit date 2026-11-10,"
                        + " payroll month 2026-10");
    }

    // ---- the start rule (plan §18 AJ-19 to AJ-21, AR-3) ---------------------------------------------------------

    /** Every vacancy type and both Salary facts: only Salary pay can wait, the month's release wins over the exit. */
    @ParameterizedTest(name = "{0}, month released {1}, exit covers the day {2} -> {3}")
    @CsvSource({
            "DAILY,      false, false, AT_ONCE",
            "DAILY,      true,  false, AT_ONCE",
            "DAILY,      false, true,  AT_ONCE",
            "DAILY,      true,  true,  AT_ONCE",
            "HOURLY,     false, false, AT_ONCE",
            "HOURLY,     true,  true,  AT_ONCE",
            "PIECE_RATE, false, false, AT_ONCE",
            "PIECE_RATE, true,  true,  AT_ONCE",
            "SALARY,     false, false, PENDING",
            "SALARY,     true,  false, MONTH_RELEASE",
            "SALARY,     false, true,  EXIT",
            "SALARY,     true,  true,  MONTH_RELEASE"
    })
    void releaseKindFor_isTheStartRule(PayStructureType vacancyType, boolean monthEarningsClosed,
                                       boolean exitReleased, String expected) {
        assertThat(PayrollCredit.releaseKindFor(vacancyType, monthEarningsClosed, exitReleased))
                .isEqualTo(expected.equals("PENDING") ? Optional.empty() : Optional.of(ReleaseKind.valueOf(expected)));
    }

    @ParameterizedTest(name = "{0}, month released {1}, exit covers the day {2} -> {3}")
    @CsvSource({
            "DAILY,      false, false, AT_ONCE",
            "HOURLY,     true,  false, AT_ONCE",
            "PIECE_RATE, false, true,  AT_ONCE",
            "SALARY,     false, false, PENDING",
            "SALARY,     true,  false, MONTH_RELEASE",
            "SALARY,     false, true,  EXIT",
            "SALARY,     true,  true,  MONTH_RELEASE"
    })
    void aNewPayableCredit_startsByTheStartRule(PayStructureType vacancyType, boolean monthEarningsClosed,
                                                boolean exitReleased, String expected) {
        PayrollCredit credit = credit(new Start(vacancyType, false, monthEarningsClosed, exitReleased, WRITTEN_AT));

        if (expected.equals("PENDING")) {
            assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
            assertThat(credit.getReleaseKind()).isNull();
            assertThat(credit.getReleasedAt()).isNull();
        } else {
            assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
            assertThat(credit.getReleaseKind()).isEqualTo(ReleaseKind.valueOf(expected));
            assertThat(credit.getReleasedAt()).isEqualTo(WRITTEN_AT);
        }
        assertThat(credit.getVacancyType()).isEqualTo(vacancyType);
        assertThat(credit.getPayrollYearMonth()).isEqualTo(NOVEMBER);
    }

    @Test
    void releaseKindFor_needsTheVacancyType() {
        assertThatThrownBy(() -> PayrollCredit.releaseKindFor(null, false, false))
                .isInstanceOf(NullPointerException.class).hasMessage("vacancyType");
    }

    /** A held draft ignores the month and exit flags: they are worked out again when the trial passes. */
    @ParameterizedTest
    @EnumSource(PayStructureType.class)
    void aCreditOfAnUnpaidTrial_startsHeld_whateverTheFlags(PayStructureType vacancyType) {
        PayrollCredit plain = credit(Start.held(vacancyType));
        PayrollCredit flagged = credit(new Start(vacancyType, true, true, true, WRITTEN_AT));

        for (PayrollCredit credit : List.of(plain, flagged)) {
            assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.HELD);
            assertThat(credit.getReleaseKind()).isNull();
            assertThat(credit.getReleasedAt()).isNull();
        }
    }

    // ---- trial: release, forfeit --------------------------------------------------------------------------------

    @Test
    void release_ofAHeldDailyCredit_releasesItAtOnce() {
        PayrollCredit credit = credit(Start.held(PayStructureType.DAILY));

        credit.release(NOVEMBER, false, false, RELEASED_AT);

        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(credit.getReleaseKind()).isEqualTo(ReleaseKind.AT_ONCE);
        assertThat(credit.getReleasedAt()).isEqualTo(RELEASED_AT);
        assertThat(credit.getPayrollYearMonth()).isEqualTo(NOVEMBER);
    }

    @Test
    void release_ofAHeldSalaryCredit_followsTheStartRule() {
        PayrollCredit pending = credit(Start.held(PayStructureType.SALARY));
        PayrollCredit withItsMonth = credit(Start.held(PayStructureType.SALARY));
        PayrollCredit atTheExit = credit(Start.held(PayStructureType.SALARY));
        PayrollCredit both = credit(Start.held(PayStructureType.SALARY));

        pending.release(NOVEMBER, false, false, RELEASED_AT);
        withItsMonth.release(NOVEMBER, true, false, RELEASED_AT);
        atTheExit.release(NOVEMBER, false, true, RELEASED_AT);
        both.release(NOVEMBER, true, true, RELEASED_AT);

        assertThat(pending.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
        assertThat(pending.getReleaseKind()).isNull();
        assertThat(pending.getReleasedAt()).isNull();
        assertThat(withItsMonth.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(withItsMonth.getReleaseKind()).isEqualTo(ReleaseKind.MONTH_RELEASE);
        assertThat(withItsMonth.getReleasedAt()).isEqualTo(RELEASED_AT);
        assertThat(atTheExit.getReleaseKind()).isEqualTo(ReleaseKind.EXIT);
        assertThat(both.getReleaseKind()).isEqualTo(ReleaseKind.MONTH_RELEASE);
    }

    @Test
    void release_ofAHeldSalaryCreditThatStaysPending_needsNoReleaseTime() {
        PayrollCredit credit = credit(Start.held(PayStructureType.SALARY));

        credit.release(NOVEMBER, false, false, null);

        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
    }

    @Test
    void release_intoALaterMonth_movesThePayrollMonth_andKeepsTheWorkDate() {
        // The trial passed after November was fully closed: the held November day is paid in December.
        PayrollCredit credit = credit(Start.held(PayStructureType.DAILY));

        credit.release(DECEMBER, false, false, RELEASED_AT);

        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(credit.getPayrollMonth()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(credit.getCreditDate()).isEqualTo(DATE);
    }

    @Test
    void release_withABadArgument_isRefused_andTheCreditStaysHeldInItsMonth() {
        PayrollCredit credit = credit(Start.held(PayStructureType.DAILY));

        assertThatThrownBy(() -> credit.release(OCTOBER, false, false, RELEASED_AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A credit can't count in a month before the day was worked: credit date 2026-11-10,"
                        + " payroll month 2026-10");
        assertThatThrownBy(() -> credit.release(null, false, false, RELEASED_AT))
                .isInstanceOf(NullPointerException.class).hasMessage("payrollMonth");
        // Released at once but no time given: nothing changes, not even the month.
        assertThatThrownBy(() -> credit.release(DECEMBER, false, false, null))
                .isInstanceOf(NullPointerException.class).hasMessage("at");
        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.HELD);
        assertThat(credit.getPayrollYearMonth()).isEqualTo(NOVEMBER);
        assertThat(credit.getReleaseKind()).isNull();
        assertThat(credit.getReleasedAt()).isNull();
    }

    @Test
    void forfeit_endsAHeldCredit() {
        PayrollCredit credit = credit(Start.held(PayStructureType.SALARY));

        credit.forfeit();

        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.FORFEITED);
        assertThat(credit.getReleaseKind()).isNull();
        assertThat(credit.getReleasedAt()).isNull();
    }

    @Test
    void releaseAndForfeit_onlyWorkOnAHeldCredit() {
        PayrollCredit released = credit(Start.daily());
        PayrollCredit pending = credit(Start.salary(false, false));
        PayrollCredit forfeited = credit(Start.held(PayStructureType.DAILY));
        forfeited.forfeit();

        assertThatThrownBy(() -> released.release(NOVEMBER, false, false, RELEASED_AT))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("is RELEASED, not HELD");
        assertThatThrownBy(released::forfeit).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is RELEASED, not HELD");
        assertThatThrownBy(() -> pending.release(NOVEMBER, true, false, RELEASED_AT))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("is PENDING, not HELD");
        assertThatThrownBy(pending::forfeit).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is PENDING, not HELD");
        assertThatThrownBy(() -> forfeited.release(NOVEMBER, false, false, RELEASED_AT))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("is FORFEITED, not HELD");
        assertThat(released.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(released.getReleasedAt()).isEqualTo(WRITTEN_AT);
        assertThat(pending.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
        assertThat(forfeited.getStatus()).isEqualTo(PayrollCreditStatus.FORFEITED);
    }

    @Test
    void aCreditReleasedFromHeld_cantBeReleasedOrForfeitedAgain() {
        PayrollCredit credit = credit(Start.held(PayStructureType.SALARY));
        credit.release(NOVEMBER, false, true, RELEASED_AT);

        assertThatThrownBy(() -> credit.release(NOVEMBER, false, false, RELEASED_AT))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(credit::forfeit).isInstanceOf(IllegalStateException.class);
        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(credit.getReleaseKind()).isEqualTo(ReleaseKind.EXIT);
    }

    // ---- what step 1i removed -----------------------------------------------------------------------------------

    @Test
    void theMoneyStatesAreHeldPendingReleasedAndForfeited() {
        assertThat(PayrollCreditStatus.values()).containsExactly(PayrollCreditStatus.HELD,
                PayrollCreditStatus.PENDING, PayrollCreditStatus.RELEASED, PayrollCreditStatus.FORFEITED);
        assertThat(ReleaseKind.values()).containsExactly(ReleaseKind.AT_ONCE, ReleaseKind.MONTH_RELEASE,
                ReleaseKind.EXIT);
    }

    @Test
    void theMonthCloseNoLongerMovesCredits() {
        List<String> methods = Arrays.stream(PayrollCredit.class.getDeclaredMethods()).map(Method::getName).toList();
        List<String> fields = Arrays.stream(PayrollCredit.class.getDeclaredFields()).map(Field::getName).toList();

        assertThat(methods).doesNotContain("markEarningsClosed", "markFullyClosed", "getPayrollMonthCloseId");
        assertThat(fields).doesNotContain("payrollMonthCloseId");
        assertThat(Arrays.stream(PayrollCredit.class.getDeclaredMethods())
                .filter(m -> m.getName().equals("payIn"))
                .flatMap(m -> Arrays.stream(m.getParameterTypes())))
                .doesNotContain(UUID.class);
        assertThat(Arrays.stream(PayrollCredit.Draft.class.getRecordComponents()).map(RecordComponent::getName)
                .toList())
                .doesNotContain("earningsCloseId")
                .endsWith("vacancyType", "held", "monthEarningsClosed", "exitReleased", "at");
    }
}
