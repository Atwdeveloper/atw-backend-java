package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateLookupService;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRate;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRateRepository;
import in.anytimework.atwbackend.payroll.application.lookup.NightShiftWindow;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup.RunningVacancy;
import in.anytimework.atwbackend.payroll.changenotice.application.ChangeImpactView.AlreadyCredited;
import in.anytimework.atwbackend.payroll.changenotice.application.ChangeImpactView.CompanyCount;
import in.anytimework.atwbackend.payroll.changenotice.application.ChangeImpactView.StatutoryMoney;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository.ComponentMoney;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructureRepository.PeriodVersion;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryCategoryView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryService;
import in.anytimework.atwbackend.payroll.statutory.application.StatutorySnapshot;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Who and what a payroll change touches, on the real database (payroll redesign step 2d, owner decisions Q1 and Q4 of
 * 26 Dec 2026): {@link ChangeImpactService}.
 *
 * <ul>
 *   <li>A statutory category reaches a running vacancy only while both switches the pay engine reads are on: the one
 *       in its locked Pay Structure version and its designation's on the date.</li>
 *   <li>A Payroll Setting reaches the vacancies its scope names (every one, Salary, the other types, Piece Rate, none);
 *       the night shift window those whose shift touches the old or the new window.</li>
 *   <li>A minimum wage reaches the vacancies of its state and skill category; its preview counts them, lists the
 *       companies with the most workers first, and for a late notice counts the credits already made, up to today or
 *       to the day before a later rate.</li>
 *   <li>A statutory preview works out last month's money from the saved statutory lines and, for a late notice,
 *       counts the credits already made.</li>
 * </ul>
 *
 * <p><b>How.</b> The vacancies and credits come from {@link CreditTestFixture}: created, published, filled and
 * credited through the real services (days through the real {@code ingestDay}). The other tests' rows share the
 * database, so a count over every running vacancy is checked by what it must contain and by staying consistent with
 * itself; the minimum wage counts are exact, because the fixture's skill category is this class's own; and the
 * statutory money and credits are checked by how much they grow when this test's credits are made, worked out from
 * those credits' own saved lines. A switch is changed only inside a transaction that is always rolled back
 * ({@link #rolledBack}), so no other test ever sees it. The tests commit, and the fixture deletes what each test made.
 * Nothing here saves a statutory version or a setting, so no change notice is sent.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ChangeImpactServiceIntegrationTest {

    private static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");
    private static final BigDecimal RATE_PER_PIECE = new BigDecimal("200.00");
    /** The new minimum daily wage the minimum wage previews are handed (never saved). */
    private static final BigDecimal NEW_RATE = new BigDecimal("350.00");
    /** A later minimum wage, saved from {@link #OCT_7} to end the late notice's range. */
    private static final BigDecimal LATER_RATE = new BigDecimal("320.00");
    /** Working days of October 2026 (Sundays, the fixture's week-off, are the 4th and the 11th). */
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate OCT_6 = LocalDate.of(2026, 10, 6);
    private static final LocalDate OCT_7 = LocalDate.of(2026, 10, 7);
    private static final String REASON = "Change impact integration test";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private ChangeImpactService impacts;
    @Autowired
    private StatutoryService statutory;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private CompanyLookupService companies;
    @Autowired
    private DesignationLookupService designations;
    @Autowired
    private MinimumWageRateLookupService minimumWages;
    @Autowired
    private MinimumWageRateRepository minimumWageRates;
    @Autowired
    private PayrollCreditStatutoryRepository statutoryLines;
    @Autowired
    private VacancyPayStructureRepository payTermsPeriods;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;

    private CreditTestFixture fx;
    private TransactionTemplate tx;
    /** Minimum wage rows a test saved besides the fixture's own; deleted after the test's credits. */
    private final List<UUID> savedRateIds = new ArrayList<>();

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        tx = new TransactionTemplate(transactionManager);
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        try {
            fx.cleanUp();
        } finally {
            savedRateIds.forEach(id -> jdbc.update("DELETE FROM minimum_wage_rate WHERE id = ?", id));
            savedRateIds.clear();
        }
    }

    @AfterAll
    void deleteMasterData() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    // ============================================================================================= statutory

    /**
     * EPF reaches a running vacancy while its locked Pay Structure version and its designation both have EPF switched
     * on; a vacancy whose pay terms start after the date is judged by its first period. Switched off in the Pay
     * Structure version, the vacancy leaves; switched off for the designation from the date, it leaves from that date
     * but still counts the day before. A vacancy that ends before the date isn't running then, and an unknown category
     * is not found. The periods are read as (vacancy, start date, version) only, oldest first.
     */
    @Test
    void aStatutoryCategory_reachesTheRunningVacanciesWithBothSwitchesOn() {
        LocalDate date = today().plusDays(5);
        UUID epf = categoryId("EPF");
        Assignment running = vacancy(fx.company(), VacancyType.DAILY, DAILY_RATE, today().minusDays(2),
                today().plusDays(40));
        Assignment endsBefore = vacancy(fx.company(), VacancyType.DAILY, DAILY_RATE, today().minusDays(30),
                date.minusDays(1));
        Assignment startsLater = vacancy(fx.company(), VacancyType.DAILY, DAILY_RATE, date.plusDays(3),
                today().plusDays(40));
        UUID payStructureVersion = jdbc.queryForObject("SELECT pay_structure_version_id FROM vacancy_pay_structure "
                + "WHERE vacancy_id = ?", UUID.class, running.vacancyId());
        UUID startsLaterVersion = jdbc.queryForObject("SELECT pay_structure_version_id FROM vacancy_pay_structure "
                + "WHERE vacancy_id = ?", UUID.class, startsLater.vacancyId());

        AffectedVacancies reached = impacts.statutoryCategory(epf, date);

        assertThat(reached.countedOn()).isEqualTo(date);
        assertThat(reached.scope()).isEqualTo("Running vacancies whose Pay Structure and designation have EPF switched"
                + " on");
        assertThat(vacancyIds(reached)).contains(running.vacancyId(), startsLater.vacancyId())
                .doesNotContain(endsBefore.vacancyId());

        List<PeriodVersion> periods = rolledBack(() -> {
            // A MOVE period names the saved change it belongs to (V89), so the change row goes in first. Both rows are
            // removed by the rollback.
            UUID changeId = UUID.randomUUID();
            jdbc.update("INSERT INTO vacancy_pay_change (id, change_kind, scope, vacancy_type, vacancy_id, "
                    + "pay_structure_version_id, effective_from, reason, vacancies_changed, vacancies_skipped, "
                    + "workers_to_notify, details) VALUES (?, 'MOVE', 'VACANCY', 'DAILY', ?, ?, ?, ?, 1, 0, 0, "
                    + "CAST('{}' AS jsonb))", changeId, running.vacancyId(), payStructureVersion, date.plusDays(1),
                    REASON);
            jdbc.update("INSERT INTO vacancy_pay_structure (id, vacancy_id, pay_structure_version_id, effective_from, "
                    + "change_kind, reason, quote_snapshot, vacancy_pay_change_id) "
                    + "VALUES (?, ?, ?, ?, 'MOVE', ?, CAST('{}' AS jsonb), ?)",
                    UUID.randomUUID(), running.vacancyId(), payStructureVersion, date.plusDays(1), REASON, changeId);
            return payTermsPeriods.findPeriodVersionsByVacancyIdIn(List.of(startsLater.vacancyId(),
                    running.vacancyId()));
        });
        assertThat(periods).as("every period of the vacancies asked for, oldest first")
                .extracting(PeriodVersion::getVacancyId, PeriodVersion::getEffectiveFrom,
                        PeriodVersion::getPayStructureVersionId)
                .containsExactly(tuple(running.vacancyId(), running.start(), payStructureVersion),
                        tuple(running.vacancyId(), date.plusDays(1), payStructureVersion),
                        tuple(startsLater.vacancyId(), startsLater.start(), startsLaterVersion));
        assertThat(reached.vacancies()).filteredOn(v -> v.vacancyId().equals(running.vacancyId())).singleElement()
                .satisfies(v -> {
                    assertThat(v.companyId()).isEqualTo(running.companyId());
                    assertThat(v.activeWorkerIds()).containsExactly(running.workerId());
                });

        List<UUID> payStructureSwitchOff = rolledBack(() -> {
            jdbc.update("UPDATE pay_structure_statutory_category SET enabled = FALSE "
                    + "WHERE pay_structure_version_id = ? AND statutory_category_id = ?", payStructureVersion, epf);
            return vacancyIds(impacts.statutoryCategory(epf, date));
        });
        assertThat(payStructureSwitchOff).as("EPF off in the vacancy's Pay Structure version")
                .doesNotContain(running.vacancyId());

        List<List<UUID>> designationSwitchOff = rolledBack(() -> {
            jdbc.update("INSERT INTO designation_statutory_setting (id, designation_id, statutory_category_id, enabled, "
                    + "effective_from, reason) VALUES (?, ?, ?, FALSE, ?, ?)", UUID.randomUUID(),
                    running.designationId(), epf, date, REASON);
            return List.of(vacancyIds(impacts.statutoryCategory(epf, date)),
                    vacancyIds(impacts.statutoryCategory(epf, date.minusDays(1))));
        });
        assertThat(designationSwitchOff.get(0)).as("EPF off for the designation from the date")
                .doesNotContain(running.vacancyId());
        assertThat(designationSwitchOff.get(1)).as("the day before the designation's switch")
                .contains(running.vacancyId());

        assertThat(vacancyIds(impacts.statutoryCategory(epf, date))).as("both switches were rolled back")
                .contains(running.vacancyId());
        assertThatThrownBy(() -> impacts.statutoryCategory(UUID.randomUUID(), date))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Statutory category not found");
    }

    /**
     * EDLI doubled as a late notice from the 1st of last month. The money comes from last month's statutory lines: when
     * this test credits two days of last month, the companies' monthly cost change grows by exactly what those two
     * credits' EDLI lines add up to (each line doubles), the workers' doesn't move, and the credits counted grow by
     * two. Last month's lines are summed per payer and rate row, each group with its rate row's rate: the group of
     * the rate row these credits used grows by their EDLI lines. The credits already made, from the 1st of last month
     * to today, grow by the same two credits, one worker and one company. A date still ahead, or a change that isn't a
     * late notice, has no credits already made.
     */
    @Test
    void theStatutoryPreview_worksOutLastMonthsMoney_andCountsTheCreditsAlreadyMade() {
        YearMonth lastMonth = YearMonth.now(clock).minusMonths(1);
        LocalDate from = lastMonth.atDay(1);
        StatutoryCategoryView epf = statutory.listCategories(null).stream().filter(c -> c.code().equals("EPF"))
                .findFirst().orElseThrow();
        StatutoryVersionView inForce = epf.inForce();
        UUID edli = inForce.rows().stream().filter(r -> r.name().equals("EDLI")).findFirst().orElseThrow()
                .componentId();
        StatutorySnapshot current = snapshot(inForce, UnaryOperator.identity());
        StatutorySnapshot edliDoubled = snapshot(inForce, r -> r.componentId().equals(edli)
                ? new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), r.active(),
                r.ratePercent().multiply(BigDecimal.TWO), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(),
                r.rounding())
                : r);

        ChangeImpactView before = impacts.statutoryPreview(epf.id(), current, edliDoubled, from, true);
        List<ComponentMoney> edliGroupsBefore = statutoryLines.sumByComponentAndPayer(List.of(edli), from,
                lastMonth.atEndOfMonth());
        Assignment a = vacancy(fx.newCompany(), VacancyType.DAILY, DAILY_RATE, from, today().plusDays(30));
        workingDays(lastMonth, 2).forEach(day -> credit(a, day));
        ChangeImpactView after = impacts.statutoryPreview(epf.id(), current, edliDoubled, from, true);
        List<ComponentMoney> edliGroupsAfter = statutoryLines.sumByComponentAndPayer(List.of(edli), from,
                lastMonth.atEndOfMonth());

        BigDecimal ourEdli = jdbc.queryForObject("SELECT COALESCE(SUM(s.amount), 0) FROM payroll_credit_statutory s "
                + "JOIN payroll_credit c ON c.id = s.payroll_credit_id "
                + "WHERE c.vacancy_application_id = ? AND s.statutory_component_id = ?", BigDecimal.class,
                a.applicationId(), edli);
        UUID ourEdliRateRow = jdbc.queryForObject("SELECT DISTINCT s.statutory_component_rate_id "
                + "FROM payroll_credit_statutory s JOIN payroll_credit c ON c.id = s.payroll_credit_id "
                + "WHERE c.vacancy_application_id = ? AND s.statutory_component_id = ?", UUID.class,
                a.applicationId(), edli);
        BigDecimal ourEdliRate = jdbc.queryForObject("SELECT rate_percent FROM statutory_component_rate WHERE id = ?",
                BigDecimal.class, ourEdliRateRow);
        Integer ourCredits = jdbc.queryForObject("SELECT COUNT(DISTINCT c.id) FROM payroll_credit c "
                + "JOIN payroll_credit_statutory s ON s.payroll_credit_id = c.id "
                + "JOIN statutory_component sc ON sc.id = s.statutory_component_id "
                + "WHERE c.vacancy_application_id = ? AND sc.statutory_category_id = ? AND s.line_kind = 'CALCULATED'",
                Integer.class, a.applicationId(), epf.id());
        assertThat(ourEdli).as("this test's credits have EDLI lines (EPF is for everyone)").isPositive();
        assertThat(ourCredits).as("both days credited with EPF lines").isEqualTo(2);
        assertThat(edliGroupsAfter).as("last month's EDLI lines, by payer and rate row, each with its rate")
                .filteredOn(g -> g.getStatutoryComponentRateId().equals(ourEdliRateRow)).singleElement()
                .satisfies(g -> {
                    assertThat(g.getStatutoryComponentId()).isEqualTo(edli);
                    assertThat(g.getPaidBy()).isEqualTo(inForce.rows().stream()
                            .filter(r -> r.componentId().equals(edli)).findFirst().orElseThrow().paidBy());
                    assertThat(g.getRatePercent()).isEqualByComparingTo(ourEdliRate);
                });
        assertThat(amountOf(edliGroupsAfter, ourEdliRateRow).subtract(amountOf(edliGroupsBefore, ourEdliRateRow)))
                .as("the rate row's group grows by exactly this test's EDLI lines").isEqualByComparingTo(ourEdli);

        StatutoryMoney moneyBefore = before.statutoryMoney();
        StatutoryMoney moneyAfter = after.statutoryMoney();
        assertThat(moneyAfter.basedOn()).isEqualTo(lastMonth);
        assertThat(moneyAfter.from()).isEqualTo(from);
        assertThat(moneyAfter.to()).isEqualTo(lastMonth.atEndOfMonth());
        assertThat(moneyAfter.credits() - moneyBefore.credits()).isEqualTo(ourCredits);
        assertThat(moneyAfter.companyCostChange().subtract(moneyBefore.companyCostChange()))
                .isEqualByComparingTo(ourEdli);
        assertThat(moneyAfter.workerDeductionChange()).isEqualByComparingTo(moneyBefore.workerDeductionChange());
        assertThat(moneyAfter.notEstimated()).isEmpty();

        AlreadyCredited creditedBefore = before.alreadyCredited();
        AlreadyCredited credited = after.alreadyCredited();
        assertThat(credited.from()).isEqualTo(from);
        assertThat(credited.to()).as("EPF has no later version").isEqualTo(today());
        assertThat(credited.credits() - creditedBefore.credits()).isEqualTo(ourCredits);
        assertThat(credited.workers() - creditedBefore.workers()).isEqualTo(1);
        assertThat(credited.companies() - creditedBefore.companies()).isEqualTo(1);
        assertThat(credited.text()).endsWith(" already made for " + plural(credited.workers(), "worker", "workers")
                + " of " + plural(credited.companies(), "company", "companies") + ", from " + PayText.date(from)
                + " to " + PayText.date(today()) + ", were worked out under the old rates; the late-notice warning says"
                + " how they are settled.");

        assertThat(after.countedOn()).isEqualTo(from);
        assertThat(after.scope()).isEqualTo("Running vacancies whose Pay Structure and designation have EPF switched"
                + " on");
        assertThat(after.vacancies() - before.vacancies()).as("this test's vacancy is running").isEqualTo(1);
        assertThat(after.companiesNotified()).isTrue();
        assertThat(after.minimumWageMoney()).isNull();
        assertThat(after.notes()).containsExactly(countsNote(from), "The money is a monthly estimate from the"
                + " category's statutory lines on every credit of " + PayText.date(from) + " to "
                + PayText.date(lastMonth.atEndOfMonth()) + ": each row's lines are scaled from the rate they were"
                + " worked out at to the row's rate before this change and to its new rate; the side paying the row"
                + " before the change gives up the first amount and the side paying it after takes on the second.");

        assertThat(impacts.statutoryPreview(epf.id(), current, edliDoubled, today().plusDays(3), true)
                .alreadyCredited()).as("a date still ahead").isNull();
        assertThat(impacts.statutoryPreview(epf.id(), current, edliDoubled, from, false).alreadyCredited())
                .as("not a late notice").isNull();
    }

    // ============================================================================================== settings

    /**
     * Each scope reaches its own vacancies: GST every running one, the month days only Salary ones, the bonus/EL payout
     * of the other types only those, the Piece Rate top-up only Piece Rate ones, and a setting used only for new things
     * none (nothing is read). The preview's counts are the reach's, and its companies the ones with the most workers.
     */
    @Test
    void aPayrollSetting_reachesTheVacanciesItsScopeNames() {
        LocalDate date = today().plusDays(5);
        Assignment daily = vacancy(fx.company(), VacancyType.DAILY, DAILY_RATE, today().minusDays(2),
                today().plusDays(40));
        Assignment salary = vacancy(fx.company(), VacancyType.SALARY, MONTHLY_SALARY, today().minusDays(2),
                today().plusDays(40));
        Assignment piece = vacancy(fx.company(), VacancyType.PIECE_RATE, RATE_PER_PIECE, today().minusDays(2),
                today().plusDays(40));

        AffectedVacancies all = impacts.setting(PayrollSettingKey.GST_PERCENT, null, null, date);
        AffectedVacancies salaryOnly = impacts.setting(PayrollSettingKey.MONTH_DAYS, null, null, date);
        AffectedVacancies otherTypes = impacts.setting(PayrollSettingKey.BONUS_EL_PAYOUT_OTHER, null, null, date);
        AffectedVacancies pieceRate = impacts.setting(PayrollSettingKey.PIECE_RATE_MIN_WAGE_TOP_UP, null, null, date);
        AffectedVacancies none = impacts.setting(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, null, null, date);

        assertThat(all.scope()).isEqualTo("Every running vacancy");
        assertThat(vacancyIds(all)).contains(daily.vacancyId(), salary.vacancyId(), piece.vacancyId())
                .doesNotHaveDuplicates();
        assertThat(salaryOnly.scope()).isEqualTo("Running Salary vacancies");
        assertThat(vacancyIds(salaryOnly)).contains(salary.vacancyId())
                .doesNotContain(daily.vacancyId(), piece.vacancyId());
        assertThat(salaryOnly.vacancies()).allSatisfy(v -> assertThat(v.vacancyType()).isEqualTo(PayStructureType.SALARY));
        assertThat(vacancyIds(otherTypes)).contains(daily.vacancyId(), piece.vacancyId())
                .doesNotContain(salary.vacancyId());
        assertThat(otherTypes.vacancies()).allSatisfy(v -> assertThat(v.vacancyType())
                .isNotEqualTo(PayStructureType.SALARY));
        assertThat(vacancyIds(pieceRate)).contains(piece.vacancyId())
                .doesNotContain(daily.vacancyId(), salary.vacancyId());
        assertThat(pieceRate.vacancies()).allSatisfy(v -> assertThat(v.vacancyType())
                .isEqualTo(PayStructureType.PIECE_RATE));
        assertThat(none.vacancies()).isEmpty();
        assertThat(none.countedOn()).isEqualTo(date);
        assertThat(none.scope()).isEqualTo(SettingImpactScope.NONE.text());

        ChangeImpactView everyVacancy = impacts.settingPreview(PayrollSettingKey.GST_PERCENT, null, null, date);
        assertThat(everyVacancy.vacancies()).isEqualTo(all.vacancies().size());
        assertThat(everyVacancy.workers()).isEqualTo(all.workers().size());
        assertThat(everyVacancy.companies()).isEqualTo(all.companyIds().size());
        assertThat(everyVacancy.companiesNotified()).isTrue();
        assertThat(everyVacancy.statutoryMoney()).isNull();
        assertThat(everyVacancy.minimumWageMoney()).isNull();
        assertThat(everyVacancy.alreadyCredited()).isNull();
        assertThat(everyVacancy.notes()).containsExactly(countsNote(date), SettingImpactScope.ALL.caveat());
        assertTopCompanies(everyVacancy, all);

        ChangeImpactView noVacancy = impacts.settingPreview(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, null, null, date);
        assertThat(noVacancy.vacancies()).isZero();
        assertThat(noVacancy.workers()).isZero();
        assertThat(noVacancy.companies()).isZero();
        assertThat(noVacancy.topCompanies()).isEmpty();
        assertThat(noVacancy.companiesNotified()).isFalse();
        assertThat(noVacancy.notes()).containsExactly(SettingImpactScope.NONE.caveat());
    }

    /**
     * The night shift window reaches a vacancy whose shift touches the window before or after the change: a 09:00-18:00
     * shift is untouched by 22:00-06:00 → 23:00-05:00, but reached by a new window from 17:00, or by an old one from
     * 17:00 (the values come as saved setting values or as plain windows).
     */
    @Test
    void theNightShiftWindow_reachesTheVacanciesWhoseShiftTouchesTheOldOrTheNewWindow() {
        LocalDate date = today().plusDays(5);
        Assignment dayShift = vacancy(fx.company(), VacancyType.DAILY, DAILY_RATE, today().minusDays(2),
                today().plusDays(40));
        NightShiftWindow seeded = new NightShiftWindow(LocalTime.of(22, 0), LocalTime.of(6, 0));
        NightShiftWindow shorter = new NightShiftWindow(LocalTime.of(23, 0), LocalTime.of(5, 0));
        NightShiftWindow fromFivePm = new NightShiftWindow(LocalTime.of(17, 0), LocalTime.of(5, 0));

        AffectedVacancies untouched = impacts.setting(PayrollSettingKey.NIGHT_SHIFT_WINDOW,
                new SettingValue.TimeWindowValue(seeded), new SettingValue.TimeWindowValue(shorter), date);
        AffectedVacancies byTheNewWindow = impacts.setting(PayrollSettingKey.NIGHT_SHIFT_WINDOW,
                new SettingValue.TimeWindowValue(seeded), new SettingValue.TimeWindowValue(fromFivePm), date);
        AffectedVacancies byTheOldWindow = impacts.setting(PayrollSettingKey.NIGHT_SHIFT_WINDOW, fromFivePm, seeded,
                date);

        assertThat(untouched.scope()).isEqualTo(SettingImpactScope.NIGHT_OVERLAP.text());
        assertThat(vacancyIds(untouched)).doesNotContain(dayShift.vacancyId());
        assertThat(vacancyIds(byTheNewWindow)).contains(dayShift.vacancyId());
        assertThat(vacancyIds(byTheOldWindow)).contains(dayShift.vacancyId());
    }

    // ========================================================================================== minimum wage

    /**
     * A minimum wage change of the fixture's state and skill category reaches exactly this test's three vacancies (two
     * at one company, one at another); another state reaches none. The preview counts them, lists the company with two
     * workers first, and for a late notice from 01-Oct-2026 counts the five credits already made (three workers, two
     * companies), also when one of them is paid in a later month; from the last credited day, the one credit. A later
     * rate from 07-Oct-2026 ends the range the day before it. Not a late notice, or a date still ahead: no credits
     * already made.
     */
    @Test
    void aMinimumWageChange_reachesThePairsVacancies_andCountsThemAndTheCreditsAlreadyMade() {
        LocalDate today = today();
        Company other = fx.newCompany();
        Assignment a1 = vacancy(fx.company(), VacancyType.DAILY, DAILY_RATE, OCT_1, today.plusDays(30));
        Assignment a2 = vacancy(fx.company(), VacancyType.DAILY, DAILY_RATE, OCT_1, today.plusDays(30));
        Assignment b = vacancy(other, VacancyType.DAILY, DAILY_RATE, OCT_1, today.plusDays(30));
        UUID state = companies.addressStateIdIfBelongsToCompany(a1.companyId(), a1.companyAddressId()).orElseThrow();
        UUID skillCategory = designations.get(a1.designationId()).skillCategoryId();
        BigDecimal before = minimumWages.resolve(state, skillCategory, OCT_1).orElseThrow().minDailyRate();
        credit(a1, OCT_5);
        credit(a1, OCT_6);
        credit(a1, OCT_7);
        credit(a2, OCT_6);
        credit(b, OCT_6);
        assertThat(originals(OCT_1, today, a1, a2, b)).as("one credit a worked day").isEqualTo(5);

        AffectedVacancies reached = impacts.minimumWage(state, skillCategory, OCT_1);
        ChangeImpactView late = impacts.minimumWagePreview(state, skillCategory, OCT_1, true, before, NEW_RATE);
        ChangeImpactView lateFromTheLastDay = impacts.minimumWagePreview(state, skillCategory, OCT_7, true, before,
                NEW_RATE);

        assertThat(vacancyIds(reached)).containsExactlyInAnyOrder(a1.vacancyId(), a2.vacancyId(), b.vacancyId());
        assertThat(reached.scope()).isEqualTo(ChangeImpactService.MINIMUM_WAGE_SCOPE);
        assertThat(impacts.minimumWage(UUID.randomUUID(), skillCategory, OCT_1).vacancies()).as("another state")
                .isEmpty();

        assertThat(late.countedOn()).isEqualTo(OCT_1);
        assertThat(late.scope()).isEqualTo(ChangeImpactService.MINIMUM_WAGE_SCOPE);
        assertThat(late.vacancies()).isEqualTo(3);
        assertThat(late.workers()).isEqualTo(3);
        assertThat(late.companies()).isEqualTo(2);
        assertThat(late.companiesNotified()).isTrue();
        assertThat(late.topCompanies())
                .extracting(CompanyCount::companyId, CompanyCount::vacancies, CompanyCount::workers)
                .containsExactly(tuple(a1.companyId(), 2, 2), tuple(b.companyId(), 1, 1));
        assertThat(late.topCompanies()).allSatisfy(c -> assertThat(c.companyName()).startsWith("Credit IT Co "));
        assertThat(late.statutoryMoney()).isNull();
        assertThat(late.minimumWageMoney()).isNotNull();
        assertThat(late.notes()).containsExactly(countsNote(OCT_1), "A vacancy counts by its designation's skill"
                + " category and its company address's state as they are today.");

        assertThat(late.alreadyCredited()).isEqualTo(new AlreadyCredited(OCT_1, today, 5, 3, 2, "5 credits already made"
                + " for 3 workers of 2 companies, from 01-Oct-2026 to " + PayText.date(today) + ", were worked out with"
                + " the old minimum wage. Nothing is posted automatically: staff settle them by hand."));
        assertThat(lateFromTheLastDay.alreadyCredited()).isEqualTo(new AlreadyCredited(OCT_7, today, 1, 1, 1, "1 credit"
                + " already made for 1 worker of 1 company, from 07-Oct-2026 to " + PayText.date(today) + ", was worked"
                + " out with the old minimum wage. Nothing is posted automatically: staff settle it by hand."));

        AlreadyCredited oneDayPaidLater = rolledBack(() -> {
            jdbc.update("UPDATE payroll_credit SET payroll_month = ? WHERE vacancy_application_id = ? "
                    + "AND credit_date = ?", OCT_1.plusMonths(1), a1.applicationId(), OCT_5);
            return impacts.minimumWagePreview(state, skillCategory, OCT_1, true, before, NEW_RATE).alreadyCredited();
        });
        assertThat(oneDayPaidLater).as("a day paid in a later month still counts by the day it was worked")
                .isEqualTo(late.alreadyCredited());

        savedRateIds.add(minimumWageRates.saveAndFlush(new MinimumWageRate(state, skillCategory, LATER_RATE, OCT_7))
                .getId());
        ChangeImpactView bounded = impacts.minimumWagePreview(state, skillCategory, OCT_1, true, before, NEW_RATE);
        assertThat(bounded.alreadyCredited()).isEqualTo(new AlreadyCredited(OCT_1, OCT_6, 4, 3, 2, "4 credits already"
                + " made for 3 workers of 2 companies, from 01-Oct-2026 to 06-Oct-2026, were worked out with the old"
                + " minimum wage. Nothing is posted automatically: staff settle them by hand."));

        assertThat(impacts.minimumWagePreview(state, skillCategory, OCT_1, false, before, NEW_RATE).alreadyCredited())
                .as("not a late notice").isNull();
        assertThat(impacts.minimumWagePreview(state, skillCategory, today.plusDays(5), true, before, NEW_RATE)
                .alreadyCredited()).as("a date still ahead").isNull();
    }

    // ================================================================================================= helpers

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private UUID categoryId(String code) {
        return jdbc.queryForObject("SELECT id FROM statutory_category WHERE code = ?", UUID.class, code);
    }

    /** A new worker's one-worker vacancy at {@code company}, running from {@code start} to {@code end}. */
    private Assignment vacancy(Company company, VacancyType type, BigDecimal payRate, LocalDate start, LocalDate end) {
        return fx.assign(fx.newWorker(), company, type, payRate, start, end, false, null, null, false);
    }

    /** Credits the day, worked 09:00-18:00, as attendance hands it to payroll once it is final. */
    private void credit(Assignment a, LocalDate day) {
        UUID attendanceId = fx.present(a, day, SHIFT_START, SHIFT_END, null);
        assertThat(ingestion.ingestDay(fx.workedDay(a, day, attendanceId, SHIFT_START, SHIFT_END)))
                .as("credits made on %s", day).isPositive();
    }

    /**
     * Runs {@code body} in a transaction that is always rolled back: a switch changed in it is seen by the impact reads
     * inside (they join the transaction) and by no other test.
     */
    private <T> T rolledBack(Supplier<T> body) {
        return tx.execute(status -> {
            status.setRollbackOnly();
            return body.get();
        });
    }

    /** The assignments' original credits (no corrections or month-end adjustments, not FORFEITED) in the range. */
    private long originals(LocalDate from, LocalDate to, Assignment... assignments) {
        return Arrays.stream(assignments)
                .flatMap(a -> fx.credits(a.applicationId()).stream())
                .filter(c -> !c.date().isBefore(from) && !c.date().isAfter(to))
                .filter(c -> !c.type().equals("CORRECTION") && !c.type().equals("MONTH_END_ADJUSTMENT"))
                .filter(c -> !c.status().equals("FORFEITED"))
                .map(CreditRow::id)
                .distinct()
                .count();
    }

    /** The first {@code count} days of {@code month} that aren't Sundays (the fixture's week-off). */
    private static List<LocalDate> workingDays(YearMonth month, int count) {
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate d = month.atDay(1); days.size() < count; d = d.plusDays(1)) {
            if (d.getDayOfWeek() != DayOfWeek.SUNDAY) {
                days.add(d);
            }
        }
        return days;
    }

    /** The version as a proposal would send it, each row passed through {@code edit}. */
    private static StatutorySnapshot snapshot(StatutoryVersionView version, UnaryOperator<StatutorySnapshot.Row> edit) {
        return new StatutorySnapshot(version.categoryActive(), version.eligibilityRule(), version.wageLimit(),
                version.eligibilityPeriod(), version.applyFiftyPercentRule(), version.rows().stream()
                .map(r -> edit.apply(new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(),
                        r.reportField(), r.active(), r.ratePercent(), r.wageCeiling(), r.stopAtAge(),
                        r.moveToComponentId(), r.rounding())))
                .toList());
    }

    private static List<UUID> vacancyIds(AffectedVacancies affected) {
        return affected.vacancies().stream().map(RunningVacancy::vacancyId).toList();
    }

    /** The amount of the line groups worked out with {@code rateRowId} (0 when there is none). */
    private static BigDecimal amountOf(List<ComponentMoney> groups, UUID rateRowId) {
        return groups.stream().filter(g -> g.getStatutoryComponentRateId().equals(rateRowId))
                .map(ComponentMoney::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String countsNote(LocalDate date) {
        return "Counts are the vacancies published and running on or after " + PayText.date(date) + " and the workers"
                + " assigned to them today.";
    }

    private static String plural(int n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    /**
     * The preview's companies are the reach's companies with the most workers, most first, each with its own counts:
     * none left out has more workers than the fewest listed.
     */
    private static void assertTopCompanies(ChangeImpactView view, AffectedVacancies affected) {
        Map<UUID, Integer> vacanciesByCompany = new HashMap<>();
        Map<UUID, Integer> workersByCompany = new HashMap<>();
        affected.byCompany().forEach((companyId, vacancies) -> {
            vacanciesByCompany.put(companyId, vacancies.size());
            workersByCompany.put(companyId, (int) vacancies.stream().flatMap(v -> v.activeWorkerIds().stream())
                    .distinct().count());
        });
        List<CompanyCount> top = view.topCompanies();
        assertThat(top).hasSize(Math.min(ChangeImpactService.TOP_COMPANIES, workersByCompany.size()));
        assertThat(top).isSortedAccordingTo(Comparator.comparingInt(CompanyCount::workers).reversed());
        assertThat(top).allSatisfy(c -> {
            assertThat(c.vacancies()).isEqualTo(vacanciesByCompany.get(c.companyId()));
            assertThat(c.workers()).isEqualTo(workersByCompany.get(c.companyId()));
            assertThat(c.companyName()).isNotBlank();
        });
        int fewestListed = top.stream().mapToInt(CompanyCount::workers).min().orElse(0);
        Set<UUID> listed = top.stream().map(CompanyCount::companyId).collect(Collectors.toSet());
        assertThat(workersByCompany.entrySet()).filteredOn(e -> !listed.contains(e.getKey()))
                .allSatisfy(e -> assertThat(e.getValue()).isLessThanOrEqualTo(fewestListed));
    }
}
