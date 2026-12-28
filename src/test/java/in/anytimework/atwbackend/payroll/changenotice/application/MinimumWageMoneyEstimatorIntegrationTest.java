package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateLookupService;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRate;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRateRepository;
import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup;
import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup.RunningVacancy;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayFacts;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.changenotice.application.ChangeImpactView.MinimumWageMoney;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayTermsServiceImpl;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingReader;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.vacancy.application.VacancyService;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The money part of the minimum wage preview on the real database (payroll redesign step 2d, owner decision Q4 of
 * 26 Dec 2026): {@link MinimumWageMoneyEstimator} quotes each affected vacancy with the old and the new minimum wage
 * and adds up the change per day.
 *
 * <ul>
 *   <li>A Daily vacancy whose pay falls below the new minimum wage is counted below, with its workers, and its bill and
 *       wages rise per day by exactly what its own two quotes differ by, for each worker. One paid well above both
 *       rates is quoted and changes nothing.</li>
 *   <li>A Salary vacancy's quote is a month, so its change is divided by the quote's 30 days.</li>
 *   <li>Piece Rate isn't quoted while its minimum-wage top-up switch is Off (the seeded value).</li>
 *   <li>With no minimum wage before, the vacancies below are counted and no change per day is worked out.</li>
 *   <li>A later rate already in force on the quote date: nothing is quoted and no money is worked out.</li>
 *   <li>A late notice is quoted on today: a vacancy it reaches that ended before today is not quoted and adds no
 *       workers or money, with a note.</li>
 *   <li>A refused quote is counted as not quoted, the other vacancies still count, and the estimate still commits.</li>
 * </ul>
 *
 * <p><b>How.</b> The vacancies come from {@link CreditTestFixture}: created, published and filled through the real
 * services, in the fixture's own skill category, whose minimum wage (300 a day from 2020) is read back here rather
 * than assumed. The new rate is never saved: the estimator is handed it, as the preview hands it. The affected
 * vacancies are built from the fixture's assignments, as the running-vacancy lookup would give them; their facts come
 * from the vacancy module through {@link RunningVacancyLookup#payFacts}, as in the preview. The expected money is
 * worked out from each vacancy's own two quotes ({@link VacancyPayTermsServiceImpl#quoteLockedOn}). The tests commit,
 * and the fixture deletes what each test made.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MinimumWageMoneyEstimatorIntegrationTest {

    /** The new minimum daily wage: three times the fixture's 300. */
    private static final BigDecimal NEW_RATE = new BigDecimal("900.00");
    /**
     * A Daily rate that publishes at the fixture's 300 a day (Basic at the 300 floor plus its 13.33% Included Benefits
     * needs 340) but can't carry 900 a day: the engine then tops the day up.
     */
    private static final BigDecimal LOW_DAILY_RATE = new BigDecimal("400.00");
    /** Far above both rates: Basic is half the rate (2,500), above either floor, so nothing in the quote moves. */
    private static final BigDecimal HIGH_DAILY_RATE = new BigDecimal("5000.00");
    /** A salary that publishes at the fixture's 300 a day (26 days x 300 = 7,800) but not at 900. */
    private static final BigDecimal LOW_SALARY = new BigDecimal("9000.00");
    private static final BigDecimal RATE_PER_PIECE = new BigDecimal("200.00");
    private static final BigDecimal TWO = BigDecimal.valueOf(2);

    @Autowired
    private ApplicationContext context;
    @Autowired
    private MinimumWageMoneyEstimator estimator;
    @Autowired
    private VacancyPayTermsServiceImpl payTerms;
    @Autowired
    private RunningVacancyLookup runningVacancies;
    @Autowired
    private VacancyService vacancyService;
    @Autowired
    private DesignationLookupService designations;
    @Autowired
    private CompanyLookupService companies;
    @Autowired
    private MinimumWageRateLookupService minimumWages;
    @Autowired
    private MinimumWageRateRepository minimumWageRates;
    @Autowired
    private PayrollSettingReader settingReader;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;

    private CreditTestFixture fx;
    /** Minimum wage rows a test saved besides the fixture's own; deleted after the test. */
    private final List<UUID> savedRateIds = new ArrayList<>();

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        savedRateIds.forEach(id -> jdbc.update("DELETE FROM minimum_wage_rate WHERE id = ?", id));
        savedRateIds.clear();
        fx.cleanUp();
    }

    @AfterAll
    void deleteMasterData() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    /**
     * The main case: the minimum wage goes from 300 to 900 a day. The 400-a-day vacancy falls below it, so it is
     * counted with its two workers, and its bill and wages rise per day by what its two quotes differ by, twice. The
     * 5,000-a-day vacancy is quoted too and changes nothing. Together they add up to the first alone.
     */
    @Test
    void aVacancyBelowTheNewMinimumWage_costsMorePerDay_whileOnePaidWellAboveChangesNothing() {
        LocalDate today = LocalDate.now(clock);
        LocalDate from = today.plusDays(5);
        Assignment low = vacancy(VacancyType.DAILY, LOW_DAILY_RATE, today.minusDays(2));
        Assignment high = vacancy(VacancyType.DAILY, HIGH_DAILY_RATE, today.minusDays(2));
        Pair pair = pairOf(low);
        BigDecimal before = rateInForce(pair, from);
        RunningVacancy lowWithTwoWorkers = running(low, UUID.randomUUID());

        MinimumWageMoney lowOnly = estimate(List.of(lowWithTwoWorkers), pair, from, before);
        MinimumWageMoney highOnly = estimate(List.of(running(high)), pair, from, before);
        MinimumWageMoney both = estimate(List.of(running(high), lowWithTwoWorkers), pair, from, before);

        Change perWorker = change(low, from, before);
        assertThat(perWorker.bill()).as("the engine tops the 400-a-day shift up to the new floor").isPositive();
        assertThat(lowOnly.vacanciesBelow()).isEqualTo(1);
        assertThat(lowOnly.workersBelow()).isEqualTo(2);
        assertThat(lowOnly.companyBillChangePerDay()).isPositive()
                .isEqualByComparingTo(rounded(perWorker.bill().multiply(TWO)));
        assertThat(lowOnly.workerWagesChangePerDay()).isPositive()
                .isEqualByComparingTo(rounded(perWorker.wages().multiply(TWO)));
        assertThat(lowOnly.vacanciesQuoted()).isEqualTo(1);
        assertThat(lowOnly.vacanciesNotQuoted()).isZero();

        assertThat(highOnly.vacanciesBelow()).isZero();
        assertThat(highOnly.workersBelow()).isZero();
        assertThat(highOnly.companyBillChangePerDay()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(highOnly.workerWagesChangePerDay()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(highOnly.vacanciesQuoted()).isEqualTo(1);
        assertThat(highOnly.vacanciesNotQuoted()).isZero();

        assertThat(both.vacanciesBelow()).isEqualTo(1);
        assertThat(both.workersBelow()).isEqualTo(2);
        assertThat(both.companyBillChangePerDay()).isEqualByComparingTo(lowOnly.companyBillChangePerDay());
        assertThat(both.workerWagesChangePerDay()).isEqualByComparingTo(lowOnly.workerWagesChangePerDay());
        assertThat(both.vacanciesQuoted()).isEqualTo(2);
        assertThat(both.vacanciesNotQuoted()).isZero();
        assertThat(both.notes()).anyMatch(n -> n.startsWith("Per day: each quoted vacancy's cost quote on "
                + PayText.date(from) + " "));
    }

    /** A Salary quote is a month of 30 days, so its change per day is the month's change divided by 30. */
    @Test
    void aSalaryVacancysChangePerDay_isItsMonthsChangeDividedByTheQuotesDays() {
        LocalDate today = LocalDate.now(clock);
        LocalDate from = today.plusDays(5);
        Assignment salary = vacancy(VacancyType.SALARY, LOW_SALARY, today.minusDays(2));
        Pair pair = pairOf(salary);
        BigDecimal before = rateInForce(pair, from);

        MinimumWageMoney money = estimate(List.of(running(salary)), pair, from, before);

        Change perDay = change(salary, from, before);
        assertThat(perDay.bill()).as("the engine tops the month up to the new floor").isPositive();
        assertThat(money.vacanciesBelow()).isEqualTo(1);
        assertThat(money.workersBelow()).isEqualTo(1);
        assertThat(money.companyBillChangePerDay()).isEqualByComparingTo(rounded(perDay.bill()));
        assertThat(money.workerWagesChangePerDay()).isEqualByComparingTo(rounded(perDay.wages()));
        assertThat(money.vacanciesQuoted()).isEqualTo(1);
        assertThat(money.vacanciesNotQuoted()).isZero();
    }

    /**
     * Piece Rate gets no minimum-wage top-up while its switch is Off (the seeded value), so its cost doesn't move: it
     * is not quoted, it is counted as not quoted, and the note says why.
     */
    @Test
    void pieceRate_isNotQuoted_whileItsTopUpSwitchIsOff() {
        LocalDate today = LocalDate.now(clock);
        LocalDate from = today.plusDays(5);
        assertThat(settingReader.choice(PayrollSettingKey.PIECE_RATE_MIN_WAGE_TOP_UP, from))
                .as("the Piece Rate top-up switch, as seeded").contains("OFF");
        Assignment piece = vacancy(VacancyType.PIECE_RATE, RATE_PER_PIECE, today.minusDays(2));
        Pair pair = pairOf(piece);

        MinimumWageMoney money = estimate(List.of(running(piece)), pair, from, rateInForce(pair, from));

        assertThat(money.vacanciesQuoted()).isZero();
        assertThat(money.vacanciesNotQuoted()).isEqualTo(1);
        assertThat(money.vacanciesBelow()).isZero();
        assertThat(money.workersBelow()).isZero();
        assertThat(money.companyBillChangePerDay()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(money.workerWagesChangePerDay()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(money.notes()).containsExactly("1 Piece Rate vacancy is not quoted. "
                + MinimumWageMoneyEstimator.PIECE_RATE_NO_TOP_UP);
    }

    /** No minimum wage before: the vacancies below the new one are counted, but no change per day is worked out. */
    @Test
    void withNoMinimumWageBefore_theVacanciesBelowAreCounted_butNoChangeIsWorkedOut() {
        LocalDate today = LocalDate.now(clock);
        LocalDate from = today.plusDays(5);
        Assignment low = vacancy(VacancyType.DAILY, LOW_DAILY_RATE, today.minusDays(2));
        Pair pair = pairOf(low);

        MinimumWageMoney money = estimate(List.of(running(low)), pair, from, null);

        assertThat(money.vacanciesBelow()).isEqualTo(1);
        assertThat(money.workersBelow()).isEqualTo(1);
        assertThat(money.companyBillChangePerDay()).isNull();
        assertThat(money.workerWagesChangePerDay()).isNull();
        assertThat(money.vacanciesQuoted()).isEqualTo(1);
        assertThat(money.vacanciesNotQuoted()).isZero();
        assertThat(money.notes()).containsExactly("No minimum wage was in force before on " + PayText.date(from)
                + ", so no change per day is worked out; the vacancies below the new rate are still counted.");
    }

    /**
     * A late government notice from 20 days ago, while a later rate already started yesterday: on today, the quote
     * date, the later rate is in force, so this one changes no running vacancy's cost and nothing is quoted.
     */
    @Test
    void aLaterRateAlreadyInForceOnTheQuoteDate_meansNoMoneyIsWorkedOut() {
        LocalDate today = LocalDate.now(clock);
        LocalDate lateFrom = today.minusDays(20);
        Assignment low = vacancy(VacancyType.DAILY, LOW_DAILY_RATE, today.minusDays(30));
        Pair pair = pairOf(low);
        BigDecimal before = rateInForce(pair, lateFrom);
        savedRateIds.add(minimumWageRates.saveAndFlush(new MinimumWageRate(pair.stateId(), pair.skillCategoryId(),
                new BigDecimal("350.00"), today.minusDays(1))).getId());

        MinimumWageMoney money = estimate(List.of(running(low)), pair, lateFrom, before);

        assertThat(money.vacanciesQuoted()).isZero();
        assertThat(money.vacanciesNotQuoted()).isEqualTo(1);
        assertThat(money.vacanciesBelow()).isZero();
        assertThat(money.workersBelow()).isZero();
        assertThat(money.companyBillChangePerDay()).isNull();
        assertThat(money.workerWagesChangePerDay()).isNull();
        assertThat(money.notes()).containsExactly("A later minimum wage already starts on "
                + PayText.date(today.minusDays(1)) + ": this rate counts only for the days before it, so it changes no"
                + " running vacancy's cost from " + PayText.date(today) + " and no money is worked out.");
    }

    /**
     * A late government notice from 20 days ago reaches every vacancy running on its date, also one that ended 10 days
     * ago. Quoted on today, that one has no day left: it is not quoted, it is counted as not quoted with its note, and
     * it adds no workers below and no money, although its pay (400 a day, three workers) is below the new rate. The
     * figures are the running vacancy's alone.
     */
    @Test
    void aLateNotice_leavesOutAVacancyThatEndedBeforeToday() {
        LocalDate today = LocalDate.now(clock);
        LocalDate lateFrom = today.minusDays(20);
        Assignment ended = vacancy(VacancyType.DAILY, LOW_DAILY_RATE, today.minusDays(50));
        Assignment low = vacancy(VacancyType.DAILY, LOW_DAILY_RATE, today.minusDays(30));
        Pair pair = pairOf(low);
        BigDecimal before = rateInForce(pair, lateFrom);
        RunningVacancy endedWithThreeWorkers = running(ended, UUID.randomUUID(), UUID.randomUUID());
        assertThat(endedWithThreeWorkers.endDate()).as("running on the notice's date, ended before today")
                .isAfterOrEqualTo(lateFrom).isBefore(today);

        MinimumWageMoney money = estimate(List.of(endedWithThreeWorkers, running(low)), pair, lateFrom, before);
        MinimumWageMoney runningOnly = estimate(List.of(running(low)), pair, lateFrom, before);

        assertThat(money.vacanciesQuoted()).isEqualTo(1);
        assertThat(money.vacanciesNotQuoted()).isEqualTo(1);
        assertThat(money.vacanciesBelow()).isEqualTo(1);
        assertThat(money.workersBelow()).as("the ended vacancy's three workers are not counted").isEqualTo(1);
        assertThat(money.companyBillChangePerDay()).isPositive()
                .isEqualByComparingTo(rounded(change(low, today, before).bill()))
                .isEqualByComparingTo(runningOnly.companyBillChangePerDay());
        assertThat(money.workerWagesChangePerDay()).isEqualByComparingTo(runningOnly.workerWagesChangePerDay());
        assertThat(money.notes()).startsWith("1 vacancy ended before " + PayText.date(today) + ": no change per day.")
                .anyMatch(n -> n.startsWith("Per day: each quoted vacancy's cost quote on " + PayText.date(today)));
        assertThat(runningOnly.notes()).noneMatch(n -> n.contains(" ended before "));
    }

    /**
     * A vacancy whose pay terms start after the quote date can't be quoted (its quote is refused): it is counted as
     * not quoted with the refusal in a note, the other vacancy still counts, and the estimate's own transaction still
     * commits (a refusal that marked it rollback-only would end in an error here).
     */
    @Test
    void aRefusedQuote_isCountedAsNotQuoted_andTheOtherVacanciesStillCount() {
        LocalDate today = LocalDate.now(clock);
        LocalDate from = today.plusDays(3);
        Assignment startsLater = vacancy(VacancyType.DAILY, LOW_DAILY_RATE, today.plusDays(10));
        Assignment low = vacancy(VacancyType.DAILY, LOW_DAILY_RATE, today.minusDays(2));
        Pair pair = pairOf(low);
        BigDecimal before = rateInForce(pair, from);
        RunningVacancy refused = running(startsLater);

        MinimumWageMoney money = estimate(List.of(refused, running(low)), pair, from, before);

        assertThat(money.vacanciesQuoted()).isEqualTo(1);
        assertThat(money.vacanciesNotQuoted()).isEqualTo(1);
        assertThat(money.vacanciesBelow()).isEqualTo(1);
        assertThat(money.workersBelow()).isEqualTo(1);
        assertThat(money.companyBillChangePerDay()).isEqualByComparingTo(rounded(change(low, from, before).bill()));
        assertThat(money.notes()).anyMatch(n -> n.startsWith("1 vacancy could not be quoted and is left out of the"
                + " figures. " + refused.vacancyCode() + ": "));
    }

    // ================================================================================================= helpers

    /** The (state, skill category) pair whose minimum wage changes here: the fixture's state and skill category. */
    private record Pair(UUID stateId, UUID skillCategoryId) {
    }

    /** One worker's unrounded change per day, from the vacancy's own two quotes. */
    private record Change(BigDecimal bill, BigDecimal wages) {
    }

    private Pair pairOf(Assignment a) {
        return new Pair(companies.addressStateIdIfBelongsToCompany(a.companyId(), a.companyAddressId()).orElseThrow(),
                designations.get(a.designationId()).skillCategoryId());
    }

    /** The pair's rate in force on {@code date}: the fixture's own, read back. */
    private BigDecimal rateInForce(Pair pair, LocalDate date) {
        return minimumWages.resolve(pair.stateId(), pair.skillCategoryId(), date).orElseThrow().minDailyRate();
    }

    private MinimumWageMoney estimate(List<RunningVacancy> affected, Pair pair, LocalDate from, BigDecimal before) {
        return estimator.estimate(affected, pair.stateId(), pair.skillCategoryId(), from, before, NEW_RATE);
    }

    /** A new worker's one-worker vacancy at the fixture's company, its pay terms in force from {@code start}. */
    private Assignment vacancy(VacancyType type, BigDecimal payRate, LocalDate start) {
        return fx.assign(fx.newWorker(), fx.company(), type, payRate, start, start.plusDays(40), false, null, null,
                false);
    }

    /**
     * The vacancy as the running-vacancy lookup gives it, with its worker plus {@code moreWorkers}: ids standing for
     * more active assignments, which the estimate only counts.
     */
    private RunningVacancy running(Assignment a, UUID... moreWorkers) {
        Set<UUID> workers = new HashSet<>(List.of(moreWorkers));
        workers.add(a.workerId());
        return new RunningVacancy(a.vacancyId(), vacancyService.get(a.vacancyId()).vacancyCode(), a.companyId(),
                a.companyAddressId(), a.designationId(), a.payType(), a.start(), a.end(), SHIFT_START, SHIFT_END,
                workers);
    }

    /**
     * What one worker of the vacancy costs more per day: its quote on {@code asOf} with the new rate minus the one with
     * {@code before}, a Salary month divided by its 30 days.
     */
    private Change change(Assignment a, LocalDate asOf, BigDecimal before) {
        VacancyPayFacts facts = runningVacancies.payFacts(List.of(a.vacancyId())).get(a.vacancyId());
        VacancyPayQuote oldQuote = payTerms.quoteLockedOn(a.vacancyId(), facts, asOf, before);
        VacancyPayQuote newQuote = payTerms.quoteLockedOn(a.vacancyId(), facts, asOf, NEW_RATE);
        BigDecimal days = BigDecimal.ONE;
        if (a.payType() == PayStructureType.SALARY) {
            assertThat(newQuote.assumptions().daysInMonth()).as("a Salary quote's month").isEqualTo(30);
            days = BigDecimal.valueOf(30);
        }
        return new Change(
                newQuote.totals().grandTotal().subtract(oldQuote.totals().grandTotal()).divide(days, PayCalculator.MC),
                newQuote.totals().wages().subtract(oldQuote.totals().wages()).divide(days, PayCalculator.MC));
    }

    private static BigDecimal rounded(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }
}
