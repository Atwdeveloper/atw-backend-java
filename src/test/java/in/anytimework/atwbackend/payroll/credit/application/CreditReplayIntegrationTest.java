package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Day;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Trial;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The reproduce guard's regression test (step 2a-1, plan §18 AS; TRD TR-CC-03: the same inputs and versions must give
 * identical output). A correction is the difference between what a day should pay and what is posted for it, so before
 * it posts anything it re-runs each of the day's saved credits from exactly what the credit saved
 * ({@link CreditReplayLoader}: the snapshot's facts and settings, the locked pay terms and the day's law) and refuses
 * when the run doesn't give back the saved credit ({@link CorrectionDeltas#sameAsSaved}). If a credit type ever
 * stopped reproducing (a fact the credit writer uses but the snapshot doesn't keep, say), every correction of that type
 * would be refused: this test catches it first.
 *
 * <p>Every kind of credit the payroll writer makes, each made through the real {@code ingestDay} and then re-run:
 * Daily whole and part days; Salary worked days (whole and part), a paid day off, and a salary low enough to need a
 * minimum-wage top-up; a worked week-off (DAY and WEEK_OFF_WORK); approved overtime (DAY and OVERTIME); a Piece Rate
 * day; an unpaid trial's HELD day; and days whose month totals weren't zero, one of them cut by the Employee PF
 * ceiling. Each re-run must be error-free and identical to what was saved, line by line and total by total; and the
 * comparison is shown to look at the lines (given none, it finds them missing).</p>
 *
 * <p>In this package because the loader and the comparison are package-private engine classes. The data comes from
 * {@link CreditTestFixture} (October 2026, fully past, so nothing depends on the day the suite runs; Sundays are the
 * 4th, 11th, 18th and 25th). Not {@code @Transactional}: the credit writer commits, and
 * {@link CreditTestFixture#cleanUp()} deletes the test's rows; the re-runs read in a read-only transaction.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CreditReplayIntegrationTest {

    /** A Sunday: the test vacancies' week-off. */
    private static final LocalDate OCT_4 = LocalDate.of(2026, 10, 4);
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate OCT_6 = LocalDate.of(2026, 10, 6);
    /** A Friday: 5 to 9 Oct are five working days in a row. */
    private static final LocalDate OCT_9 = LocalDate.of(2026, 10, 9);
    private static final LocalDate OCT_12 = LocalDate.of(2026, 10, 12);
    private static final LocalTime ELEVEN_AM = LocalTime.of(11, 0);
    private static final LocalTime ONE_PM = LocalTime.of(13, 0);
    private static final LocalTime SEVEN_THIRTY_PM = LocalTime.of(19, 30);
    private static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");
    /** Five full days at this Daily rate take ₹1,770 of the ₹1,800 Employee PF ceiling (12% of a ₹2,950 Basic each). */
    private static final BigDecimal BIG_DAILY_RATE = new BigDecimal("5900.00");
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");
    /** ₹290.32 a day in a 31-day month: below the ₹300 minimum daily wage, so each day is topped up. */
    private static final BigDecimal LOW_MONTHLY_SALARY = new BigDecimal("9000.00");
    private static final BigDecimal RATE_PER_PIECE = new BigDecimal("200.00");
    private static final BigDecimal SIX_PIECES = new BigDecimal("6");
    private static final int NINETY_MINUTES = 90;
    /** An unpaid trial whose outcome isn't known yet: the day's credits are saved HELD. */
    private static final Trial UNPAID_TRIAL_UNDECIDED = new Trial(true, false, false);

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private CreditReplayLoader replayLoader;
    @Autowired
    private PayrollCreditRepository credits;
    @Autowired
    private PayrollCreditEarningRepository earningLines;
    @Autowired
    private PayrollCreditStatutoryRepository statutoryLines;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private CreditTestFixture fx;
    private TransactionTemplate readOnly;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        fx.cleanUp();
    }

    @AfterAll
    void deleteMasterData() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    /** A Daily whole day and a Daily part day (09:00-13:00: a share of the shift). */
    @Test
    void dailyWholeAndPartDays_areWorkedOutAgainExactly() {
        Assignment a = assign(fx.company(), VacancyType.DAILY, DAILY_RATE, false, null);

        assertReplaysExactly(creditWorked(a, OCT_5, SHIFT_END), "DAY");
        assertReplaysExactly(creditWorked(a, OCT_6, ONE_PM), "DAY");
    }

    /** A Salary month's days: a paid day off (its Sunday), a whole worked day and a part day. */
    @Test
    void salaryWorkedDaysAndAPaidDayOff_areWorkedOutAgainExactly() {
        Assignment a = assign(fx.company(), VacancyType.SALARY, MONTHLY_SALARY, false, null);
        PayrollIngestionRequest dayOff = CreditTestFixture.request(a, false, Trial.NONE, Day.paidDayOff(OCT_4));
        assertThat(ingestion.ingestDay(dayOff)).as("the paid day off's credit").isEqualTo(1);

        assertReplaysExactly(dayOff, "SALARY_DAY");
        assertReplaysExactly(creditWorked(a, OCT_5, SHIFT_END), "SALARY_DAY");
        assertReplaysExactly(creditWorked(a, OCT_6, ONE_PM), "SALARY_DAY");
    }

    /** A salary below the minimum daily wage: the day's minimum-wage top-up is worked out again too. */
    @Test
    void aSalaryDayToppedUpToTheMinimumWage_isWorkedOutAgainExactly() {
        Assignment a = assign(fx.company(), VacancyType.SALARY, LOW_MONTHLY_SALARY, false, null);
        PayrollIngestionRequest day = creditWorked(a, OCT_5, SHIFT_END);
        assertThat(fx.credits(a.applicationId())).as("the scenario needs a top-up").singleElement()
                .satisfies(c -> assertThat(c.minWageTopUp()).isPositive());

        assertReplaysExactly(day, "SALARY_DAY");
    }

    /**
     * A vacancy that allows overtime: a worked Sunday (its day credit and its Week-off Work credit) and a day with 90
     * minutes of approved overtime (its day credit and its OVERTIME credit).
     */
    @Test
    void aWorkedWeekOffAndApprovedOvertime_areWorkedOutAgainExactly() {
        Assignment a = assign(fx.company(), VacancyType.DAILY, DAILY_RATE, true, null);

        assertReplaysExactly(credit(a, OCT_4, SHIFT_END, true, null, null, true, Trial.NONE), "DAY", "WEEK_OFF_WORK");
        assertReplaysExactly(credit(a, OCT_5, SEVEN_THIRTY_PM, false, NINETY_MINUTES, null, true, Trial.NONE), "DAY",
                "OVERTIME");
    }

    /**
     * Step 2f: two worked festivals of the company, at 2× and at 2.5×. Each day gets its DAY credit and a FESTIVAL_WORK
     * credit worked out at that festival's multiplier ((multiplier - 1) × the day's pay, so 2.5× pays 1.5 times what
     * 2× pays), and each is worked out again exactly from the multiplier pinned in its snapshot.
     */
    @Test
    void workedFestivals_payFestivalWorkAtEachFestivalsMultiplier_andAreWorkedOutAgainExactly() {
        Assignment a = assign(fx.company(), VacancyType.DAILY, DAILY_RATE, false, null);
        LocalDate oct7 = OCT_6.plusDays(1);
        UUID twice = festival(a, OCT_6, "2.0000");
        UUID twiceAndAHalf = festival(a, oct7, "2.5000");
        try {
            PayrollIngestionRequest first = creditFestival(a, OCT_6, twice);
            PayrollIngestionRequest second = creditFestival(a, oct7, twiceAndAHalf);

            assertReplaysExactly(first, "DAY", "FESTIVAL_WORK");
            assertReplaysExactly(second, "DAY", "FESTIVAL_WORK");
            BigDecimal atTwo = festivalWorkGross(a, OCT_6);
            BigDecimal atTwoAndAHalf = festivalWorkGross(a, oct7);
            assertThat(atTwo).isPositive();
            // Saved amounts keep 6 decimals, so the two can differ by the last one's rounding.
            assertThat(atTwoAndAHalf).isCloseTo(atTwo.multiply(new BigDecimal("1.5")),
                    org.assertj.core.data.Offset.offset(new BigDecimal("0.000001")));
        } finally {
            jdbc.update("DELETE FROM payroll_festival WHERE company_id = ?", a.companyId());
        }
    }

    /** A Piece Rate day, paid for its approved units. */
    @Test
    void aPieceRateDay_isWorkedOutAgainExactly() {
        Assignment a = assign(fx.company(), VacancyType.PIECE_RATE, RATE_PER_PIECE, false, null);

        assertReplaysExactly(credit(a, OCT_5, SHIFT_END, false, null, SIX_PIECES, false, Trial.NONE), "DAY");
    }

    /** An unpaid trial's day, saved HELD while the trial's outcome isn't known. */
    @Test
    void anUnpaidTrialsHeldDay_isWorkedOutAgainExactly() {
        Assignment a = assign(fx.newCompany(), VacancyType.DAILY, DAILY_RATE, false, 4);
        PayrollIngestionRequest day = credit(a, OCT_5, ELEVEN_AM, false, null, null, false, UNPAID_TRIAL_UNDECIDED);
        assertThat(fx.credits(a.applicationId())).singleElement()
                .satisfies(c -> assertThat(c.status()).isEqualTo("HELD"));

        assertReplaysExactly(day, "DAY");
    }

    /**
     * Days whose month totals weren't zero when they were credited (the re-run must use the totals saved with the
     * credit, not today's): one worker at two companies. Five ₹5,900 days at one take ₹1,770 of the ₹1,800 Employee PF
     * ceiling, the last of them with ₹1,416 already taken; then a whole ₹1,000 day at the other is cut to the ₹30 left.
     */
    @Test
    void daysCreditedOnAMonthsTotals_andOneCutByThePfCeiling_areWorkedOutAgainExactly() {
        UUID worker = fx.newWorker();
        Assignment big = fx.assign(worker, fx.newCompany(), VacancyType.DAILY, BIG_DAILY_RATE, OCT_1, OCT_31, false,
                null, null, false);
        Assignment small = fx.assign(worker, fx.newCompany(), VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false,
                null, null, false);
        PayrollIngestionRequest lastBigDay = null;
        for (LocalDate date = OCT_5; !date.isAfter(OCT_9); date = date.plusDays(1)) {
            lastBigDay = creditWorked(big, date, SHIFT_END);
        }
        assertThat(fx.cappedLineCount(worker)).as("the five days fit under the ceiling").isZero();
        PayrollIngestionRequest cutDay = creditWorked(small, OCT_12, SHIFT_END);
        assertThat(fx.cappedLineCount(worker)).as("the ceiling cut the last day's Employee PF").isEqualTo(1);

        assertReplaysExactly(lastBigDay, "DAY");
        assertReplaysExactly(cutDay, "DAY");
    }

    // ============================================================================================ the re-run

    /**
     * Re-runs every credit of the request's day from what it saved, as a correction does before it posts anything,
     * and checks the run gives back exactly the saved credit (nothing different, by the guard's own comparison and by
     * an independent check of its totals). Also checks the comparison really looks at the lines: given no saved
     * earning lines, it must find the run's missing.
     *
     * @param day           the day as it was credited (the corrected facts don't matter to a re-run of the originals)
     * @param expectedTypes the day's credit types
     */
    private void assertReplaysExactly(PayrollIngestionRequest day, String... expectedTypes) {
        readOnly.executeWithoutResult(status -> {
            LocalDate date = day.day().date();
            List<PayrollCredit> originals = credits.findDayChain(day.vacancyApplicationId(), date);
            assertThat(originals).extracting(c -> c.getCreditType().name()).as("the credits of %s", date)
                    .containsExactlyInAnyOrder(expectedTypes);
            CreditReplayLoader.ReplayRules rules = replayLoader.load(day, originals, Map.of());
            List<UUID> ids = originals.stream().map(PayrollCredit::getId).toList();
            Map<UUID, List<PayrollCreditEarning>> earningsByCredit = earningLines.findByPayrollCreditIdIn(ids).stream()
                    .collect(Collectors.groupingBy(PayrollCreditEarning::getPayrollCreditId));
            Map<UUID, List<PayrollCreditStatutory>> statutoryByCredit = statutoryLines.findByPayrollCreditIdIn(ids)
                    .stream().collect(Collectors.groupingBy(PayrollCreditStatutory::getPayrollCreditId));

            for (PayrollCredit original : originals) {
                String credit = original.getCreditType() + " credit of " + date;
                List<PayrollCreditEarning> earnings = earningsByCredit.getOrDefault(original.getId(), List.of());
                List<PayrollCreditStatutory> statutory = statutoryByCredit.getOrDefault(original.getId(), List.of());
                PayResult replay = PayCalculator.calculate(rules.originalInput(original));

                assertThat(replay.error()).as("the %s: re-run without an error", credit).isNull();
                assertThat(replay.belowZero()).as("the %s: re-run not below zero", credit).isFalse();
                assertThat(CorrectionDeltas.sameAsSaved(replay, original, earnings, statutory,
                        c -> rules.originalRateIdOf(original, c)))
                        .as("the %s: every difference between the re-run and what was saved", credit).isEmpty();
                assertThat(replay.lines().stream().map(PayResult.Line::amount).reduce(ZERO, BigDecimal::add))
                        .as("the %s: gross", credit).isEqualByComparingTo(original.getGrossAmount());
                assertThat(replay.statutoryRows().stream().filter(r -> r.paidBy() == PaidBy.WORKER)
                        .map(PayResult.StatutoryRow::amount).reduce(ZERO, BigDecimal::add))
                        .as("the %s: worker statutory", credit)
                        .isEqualByComparingTo(original.getWorkerStatutoryTotal());
                assertThat(CorrectionDeltas.sameAsSaved(replay, original, List.of(), statutory,
                        c -> rules.originalRateIdOf(original, c)))
                        .as("the %s: the comparison misses no earning line", credit).isNotEmpty();
            }
        });
    }

    // ============================================================================================ the scenarios

    /** An October assignment for a new worker at {@code company} ({@code unpaidTrialHours} null: no trial). */
    private Assignment assign(Company company, VacancyType type, BigDecimal payRate, boolean overtimeAllowed,
                              Integer unpaidTrialHours) {
        return fx.assign(fx.newWorker(), company, type, payRate, OCT_1, OCT_31, overtimeAllowed, null,
                unpaidTrialHours, false);
    }

    /** A day worked 09:00 to {@code checkOut} (no week-off, overtime or trial), credited; returns the request. */
    private PayrollIngestionRequest creditWorked(Assignment a, LocalDate date, LocalTime checkOut) {
        return credit(a, date, checkOut, false, null, null, false, Trial.NONE);
    }

    /**
     * Inserts the day's attendance row (09:00 to {@code checkOut}, with its approved overtime) and hands the day to
     * payroll as attendance does once it is final (a worked week-off's Week-off Work payable); returns the request.
     */
    /** A festival of the assignment's whole company on {@code date}, saved straight into the table (it is past). */
    private UUID festival(Assignment a, LocalDate date, String multiplier) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO payroll_festival (id, company_id, festival_date, name, multiplier, scope) "
                + "VALUES (?, ?, ?, ?, ?, 'ALL')", id, a.companyId(), date, "Replay festival " + multiplier,
                new BigDecimal(multiplier));
        return id;
    }

    /** The whole shift worked on the festival, Festival Work payable, credited through the real ingestDay. */
    private PayrollIngestionRequest creditFestival(Assignment a, LocalDate date, UUID festivalId) {
        UUID attendanceId = fx.present(a, date, SHIFT_START, SHIFT_END, null);
        Day worked = CreditTestFixture.worked(date, attendanceId, SHIFT_START, SHIFT_END, false, null, null, false);
        PayrollIngestionRequest request = CreditTestFixture.request(a, false, Trial.NONE, new Day(worked.date(),
                worked.kind(), worked.weekOff(), worked.attendanceId(), worked.checkInAt(), worked.checkOutAt(),
                worked.overtimeMinutes(), worked.unitsCompleted(), worked.minutesInShift(), worked.weekOffWorkPayable(),
                festivalId, true));
        assertThat(ingestion.ingestDay(request)).as("credits made for %s", date).isEqualTo(2);
        return request;
    }

    private BigDecimal festivalWorkGross(Assignment a, LocalDate date) {
        return readOnly.execute(status -> credits.findDayChain(a.applicationId(), date).stream()
                .filter(c -> c.getCreditType().name().equals("FESTIVAL_WORK"))
                .map(PayrollCredit::getGrossAmount).findFirst().orElseThrow());
    }

    private PayrollIngestionRequest credit(Assignment a, LocalDate date, LocalTime checkOut, boolean weekOff,
                                           Integer overtimeMinutes, BigDecimal units, boolean overtimeAllowed,
                                           Trial trial) {
        UUID attendanceId = fx.present(a, date, SHIFT_START, checkOut, overtimeMinutes);
        PayrollIngestionRequest request = CreditTestFixture.request(a, overtimeAllowed, trial,
                CreditTestFixture.worked(date, attendanceId, SHIFT_START, checkOut, weekOff, overtimeMinutes, units,
                        weekOff));
        assertThat(ingestion.ingestDay(request)).as("credits made for %s", date).isPositive();
        return request;
    }
}
