package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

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
 * The rules {@link PayrollCredit} keeps by itself (plan §5, §9.5, §18 AJ-17, AJ-19 to AJ-21, AR-1 to AR-3, AS): the net
 * is worked out from the totals (never passed in), every amount is kept to 6 decimals like its column, a credit is
 * never paid in a month before its work month, a new credit starts by the start rule (HELD, RELEASED at once / with its
 * month / at the exit, or PENDING), and only a HELD credit can be released or forfeited. A correction copies its
 * original's day and versions, links to it and to its header, carries signed changes without deductions, and starts by
 * the same rule (HELD exactly when its original is). Pure Java: no Spring, no database.
 */
class PayrollCreditTest {

    private static final LocalDate DATE = LocalDate.of(2026, 11, 10);
    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final YearMonth DECEMBER = YearMonth.of(2026, 12);
    private static final Instant WRITTEN_AT = Instant.parse("2026-11-11T04:30:00Z");
    private static final Instant RELEASED_AT = Instant.parse("2026-12-02T20:00:00Z");
    private static final Instant CORRECTED_AT = Instant.parse("2026-11-20T06:00:00Z");
    private static final UUID HEADER_ID = UUID.randomUUID();

    /** A corrected day that pays less: ₹87.50 less gross, ₹10.50 less worker PF, ₹3.2112 less company PF. */
    private static final PayrollCredit.CorrectionAmounts LESS = new PayrollCredit.CorrectionAmounts(
            new BigDecimal("-87.5"), new BigDecimal("-10.5"), new BigDecimal("-3.2112"), BigDecimal.ZERO,
            BigDecimal.ZERO, false);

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
        assertThat(credit.isCorrection()).isFalse();
        assertThat(credit.getCorrectsCreditId()).isNull();
        assertThat(credit.getPayrollCorrectionId()).isNull();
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

    // ---- corrections (plan §18 AS) ------------------------------------------------------------------------------

    /** The credit as it is once saved: with its id. */
    private static PayrollCredit saved(PayrollCredit credit) {
        ReflectionTestUtils.setField(credit, "id", UUID.randomUUID());
        return credit;
    }

    /** A correction of {@code original} that pays {@link #LESS}, paid in November, HELD exactly when it is, no exit. */
    private static PayrollCredit correctionOf(PayrollCredit original) {
        return PayrollCredit.correction(original, HEADER_ID, NOVEMBER, LESS, "{\"correction\":{}}",
                original.getStatus() == PayrollCreditStatus.HELD, false, CORRECTED_AT);
    }

    @Test
    void correction_copiesTheOriginalsDayAndVersions_andLinksToTheOriginalAndItsHeader() {
        // A paid-trial Hourly overtime credit that took a deduction. The correction keeps what says which day and
        // which inputs; it takes no deduction and has no overtime minutes of its own (they are in its snapshot).
        PayrollCredit original = saved(new PayrollCredit(new PayrollCredit.Draft(UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), DATE, NOVEMBER, CreditType.OVERTIME, true,
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "{\"facts\":{}}", new BigDecimal("150"),
                new BigDecimal("18"), new BigDecimal("5"), BigDecimal.ZERO, new BigDecimal("12"), BigDecimal.ZERO,
                false, 120, PayStructureType.HOURLY, false, false, false, WRITTEN_AT)));

        PayrollCredit correction = PayrollCredit.correction(original, HEADER_ID, NOVEMBER,
                new PayrollCredit.CorrectionAmounts(new BigDecimal("25"), new BigDecimal("3"),
                        new BigDecimal("0.8125"), BigDecimal.ZERO, BigDecimal.ZERO, false),
                "{\"correction\":{}}", false, false, CORRECTED_AT);

        assertThat(correction.getVacancyApplicationId()).isEqualTo(original.getVacancyApplicationId());
        assertThat(correction.getWorkerId()).isEqualTo(original.getWorkerId());
        assertThat(correction.getCompanyId()).isEqualTo(original.getCompanyId());
        assertThat(correction.getAttendanceId()).isEqualTo(original.getAttendanceId()).isNotNull();
        assertThat(correction.getCreditDate()).isEqualTo(DATE);
        assertThat(correction.isTrial()).isTrue();
        assertThat(correction.getVacancyPayStructureId()).isEqualTo(original.getVacancyPayStructureId());
        assertThat(correction.getPayStructureVersionId()).isEqualTo(original.getPayStructureVersionId());
        assertThat(correction.getMinimumWageRateId()).isEqualTo(original.getMinimumWageRateId());
        assertThat(correction.getVacancyType()).isEqualTo(PayStructureType.HOURLY);
        assertThat(correction.getCreditType()).isEqualTo(CreditType.CORRECTION);
        assertThat(correction.isCorrection()).isTrue();
        assertThat(correction.getCorrectsCreditId()).isEqualTo(original.getId());
        assertThat(correction.getPayrollCorrectionId()).isEqualTo(HEADER_ID);
        assertThat(correction.getSettingsSnapshot()).isEqualTo("{\"correction\":{}}");
        assertThat(correction.getPayrollYearMonth()).isEqualTo(NOVEMBER);
        assertThat(correction.getTotalDeductionsApplied().toPlainString()).isEqualTo("0.000000");
        assertThat(correction.getOvertimeMinutes()).isNull();
        assertThat(correction.getNetAmount()).isEqualByComparingTo("22");
        assertThat(correction.getId()).isNull();
        // The original is left as it was.
        assertThat(original.isCorrection()).isFalse();
        assertThat(original.getCorrectsCreditId()).isNull();
        assertThat(original.getPayrollCorrectionId()).isNull();
        assertThat(original.getTotalDeductionsApplied()).isEqualByComparingTo("12");
        assertThat(original.getOvertimeMinutes()).isEqualTo(120);
    }

    @Test
    void correction_amountsAreSignedChanges_keptToSixDecimals_andTheNetIsWorkedOutFromThem() {
        PayrollCredit original = saved(credit(Start.daily()));

        PayrollCredit correction = PayrollCredit.correction(original, HEADER_ID, NOVEMBER,
                new PayrollCredit.CorrectionAmounts(new BigDecimal("-87.5000004"), new BigDecimal("-10.5"),
                        new BigDecimal("-3.2112"), new BigDecimal("-12.0000005"), new BigDecimal("-4.25"), true),
                "{}", false, false, CORRECTED_AT);

        assertThat(correction.getGrossAmount().toPlainString()).isEqualTo("-87.500000");
        assertThat(correction.getWorkerStatutoryTotal().toPlainString()).isEqualTo("-10.500000");
        assertThat(correction.getCompanyStatutoryTotal().toPlainString()).isEqualTo("-3.211200");
        // A tie rounds away from zero, as PostgreSQL rounds a numeric.
        assertThat(correction.getFundTotal().toPlainString()).isEqualTo("-12.000001");
        assertThat(correction.getMinWageTopUp().toPlainString()).isEqualTo("-4.250000");
        assertThat(correction.isBelowMinimumWage()).isTrue();
        // Gross - worker statutory - funds, from the rounded values (no deductions): -87.5 + 10.5 + 12.000001.
        assertThat(correction.getNetAmount().toPlainString()).isEqualTo("-64.999999");
    }

    /** A payable correction starts by the start rule, whatever its original's money state. */
    @ParameterizedTest(name = "{0}, exit covers the day {1} -> {2}")
    @CsvSource({
            "DAILY,      false, AT_ONCE",
            "HOURLY,     true,  AT_ONCE",
            "PIECE_RATE, false, AT_ONCE",
            "SALARY,     false, PENDING",
            "SALARY,     true,  EXIT"
    })
    void aPayableCorrection_startsByTheStartRule(PayStructureType vacancyType, boolean exitReleased,
                                                 String expected) {
        PayrollCredit original = saved(credit(new Start(vacancyType, false, false, false, WRITTEN_AT)));

        PayrollCredit correction = PayrollCredit.correction(original, HEADER_ID, NOVEMBER, LESS, "{}", false,
                exitReleased, CORRECTED_AT);

        if (expected.equals("PENDING")) {
            assertThat(correction.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
            assertThat(correction.getReleaseKind()).isNull();
            assertThat(correction.getReleasedAt()).isNull();
        } else {
            assertThat(correction.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
            assertThat(correction.getReleaseKind()).isEqualTo(ReleaseKind.valueOf(expected));
            assertThat(correction.getReleasedAt()).isEqualTo(CORRECTED_AT);
        }
        assertThat(correction.getVacancyType()).isEqualTo(vacancyType);
    }

    @Test
    void aCorrectionOfSalaryPayReleasedWithItsMonth_waitsInALaterMonth_andIsNeverReleasedWithItsMonth() {
        // November was released, and the original went out with it; the correction is paid in December, not released.
        PayrollCredit original = saved(credit(Start.salary(true, false)));
        assertThat(original.getReleaseKind()).isEqualTo(ReleaseKind.MONTH_RELEASE);

        PayrollCredit correction = PayrollCredit.correction(original, HEADER_ID, DECEMBER, LESS, "{}", false, false,
                CORRECTED_AT);

        assertThat(correction.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
        assertThat(correction.getReleaseKind()).isNull();
        assertThat(correction.getPayrollYearMonth()).isEqualTo(DECEMBER);
        assertThat(correction.getCreditDate()).isEqualTo(DATE);
    }

    @Test
    void aCorrectionOfAHeldCredit_isHeld_andIsReleasedOrForfeitedWithTheTrial() {
        PayrollCredit original = saved(credit(Start.held(PayStructureType.DAILY)));

        PayrollCredit kept = correctionOf(original);
        PayrollCredit lost = correctionOf(original);

        assertThat(kept.getStatus()).isEqualTo(PayrollCreditStatus.HELD);
        assertThat(kept.getReleaseKind()).isNull();
        assertThat(kept.getReleasedAt()).isNull();
        kept.release(NOVEMBER, false, false, RELEASED_AT);
        lost.forfeit();
        assertThat(kept.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(kept.getReleaseKind()).isEqualTo(ReleaseKind.AT_ONCE);
        assertThat(kept.getReleasedAt()).isEqualTo(RELEASED_AT);
        assertThat(lost.getStatus()).isEqualTo(PayrollCreditStatus.FORFEITED);
    }

    @Test
    void correction_isHeldExactlyWhenTheOriginalIs() {
        PayrollCredit released = saved(credit(Start.daily()));
        PayrollCredit held = saved(credit(Start.held(PayStructureType.DAILY)));

        assertThatThrownBy(() -> PayrollCredit.correction(released, HEADER_ID, NOVEMBER, LESS, "{}", true, false,
                CORRECTED_AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A correction is HELD exactly when the credit it corrects is: credit " + released.getId()
                        + " is RELEASED");
        assertThatThrownBy(() -> PayrollCredit.correction(held, HEADER_ID, NOVEMBER, LESS, "{}", false, false,
                CORRECTED_AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A correction is HELD exactly when the credit it corrects is: credit " + held.getId()
                        + " is HELD");
    }

    @Test
    void onlyASavedOriginalThatIsntForfeited_canBeCorrected() {
        PayrollCredit unsaved = credit(Start.daily());
        PayrollCredit correction = saved(correctionOf(saved(credit(Start.daily()))));
        PayrollCredit forfeited = saved(credit(Start.held(PayStructureType.DAILY)));
        forfeited.forfeit();

        assertThatThrownBy(() -> correctionOf(unsaved)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only a saved credit can be corrected: the original has no id yet");
        assertThatThrownBy(() -> correctionOf(correction)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A correction corrects an original credit, never another correction: credit "
                        + correction.getId() + " is a correction");
        assertThatThrownBy(() -> correctionOf(forfeited)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A forfeited credit is never corrected: credit " + forfeited.getId()
                        + " belongs to a failed unpaid trial");
    }

    @Test
    void correction_inAMonthBeforeTheWorkMonth_isRefused() {
        PayrollCredit original = saved(credit(Start.daily()));

        assertThatThrownBy(() -> PayrollCredit.correction(original, HEADER_ID, OCTOBER, LESS, "{}", false, false,
                CORRECTED_AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A credit can't count in a month before the day was worked: credit date 2026-11-10,"
                        + " payroll month 2026-10");
    }

    @Test
    void correction_withAMissingValue_isRefused_namingIt() {
        PayrollCredit original = saved(credit(Start.daily()));
        PayrollCredit.CorrectionAmounts noGross = new PayrollCredit.CorrectionAmounts(null, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false);

        assertThatThrownBy(() -> PayrollCredit.correction(null, HEADER_ID, NOVEMBER, LESS, "{}", false, false,
                CORRECTED_AT)).isInstanceOf(NullPointerException.class).hasMessage("original");
        assertThatThrownBy(() -> PayrollCredit.correction(original, null, NOVEMBER, LESS, "{}", false, false,
                CORRECTED_AT)).isInstanceOf(NullPointerException.class).hasMessage("payrollCorrectionId");
        assertThatThrownBy(() -> PayrollCredit.correction(original, HEADER_ID, null, LESS, "{}", false, false,
                CORRECTED_AT)).isInstanceOf(NullPointerException.class).hasMessage("payrollMonth");
        assertThatThrownBy(() -> PayrollCredit.correction(original, HEADER_ID, NOVEMBER, null, "{}", false, false,
                CORRECTED_AT)).isInstanceOf(NullPointerException.class).hasMessage("amounts");
        assertThatThrownBy(() -> PayrollCredit.correction(original, HEADER_ID, NOVEMBER, noGross, "{}", false, false,
                CORRECTED_AT)).isInstanceOf(NullPointerException.class).hasMessage("grossAmount");
        assertThatThrownBy(() -> PayrollCredit.correction(original, HEADER_ID, NOVEMBER, LESS, null, false, false,
                CORRECTED_AT)).isInstanceOf(NullPointerException.class).hasMessage("settingsSnapshot");
        // A Daily correction is released at once, so it needs its release time.
        assertThatThrownBy(() -> PayrollCredit.correction(original, HEADER_ID, NOVEMBER, LESS, "{}", false, false,
                null)).isInstanceOf(NullPointerException.class).hasMessage("at");
    }

    @Test
    void theConstructor_makesOriginalCreditsOnly() {
        PayrollCredit.Draft correctionDraft = new PayrollCredit.Draft(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), null, DATE, NOVEMBER, CreditType.CORRECTION, false, UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), "{}", BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, null, PayStructureType.DAILY, false, false,
                false, WRITTEN_AT);

        assertThatThrownBy(() -> new PayrollCredit(correctionDraft)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A correction credit is made with PayrollCredit.correction, which links it to the credit it"
                        + " corrects and to its correction header");
        assertThatThrownBy(() -> new PayrollCredit(null)).isInstanceOf(NullPointerException.class)
                .hasMessage("draft");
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
