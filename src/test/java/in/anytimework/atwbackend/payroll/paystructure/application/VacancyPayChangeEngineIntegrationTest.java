package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionMeta;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionResult;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCorrectionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup;
import in.anytimework.atwbackend.payroll.changenotice.application.AffectedVacancies;
import in.anytimework.atwbackend.payroll.changenotice.application.ChangeImpactService;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.AdminPayStructureController;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionResponse;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeScope;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructure;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructureRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.category;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.component;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.off;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

/**
 * The Super Admin's move and lock break (payroll redesign step 2e) as payroll sees them afterwards, on the real
 * database. A change adds a pay terms period from its date D, and everything that reads a vacancy's terms by date must
 * take the period in force on that date:
 *
 * <ul>
 *   <li>Credits: the day before D is priced on the old period and D on the new one. Daily is shown twice, with a lock
 *       break of Overtime Pay and with a move to a newer version; Salary with one month that holds both periods (a
 *       lock break of the Bonus), each day paid by its own period. Every credit names its period and version.</li>
 *   <li>A correction of the day before D, posted after the change was saved, still works and stays on the old period:
 *       a change never reaches a day before its date.</li>
 *   <li>Attendance's overtime "starts after" hours: the broken hours from D, the old hours on the day before.</li>
 *   <li>{@link ChangeImpactService}: a statutory change from D reaches a moved vacancy through the version locked for
 *       it on D, not the one it was published on.</li>
 * </ul>
 *
 * <p><b>How.</b> The vacancies come from {@link CreditTestFixture}: created, published and filled through the real
 * services and committed, and the fixture deletes them after each test. Everything a scenario does after that (the
 * Pay Structure version it activates, the change with its periods and values, attendance, credits and corrections)
 * happens inside one transaction that is always rolled back ({@link #rolledBack}). A version activated here changes a
 * global Pay Structure for every other test, and a rollback leaves no trace of it or of anything else, so nothing has
 * to be deleted in foreign-key order. This works because nothing on these paths runs in a transaction of its own:
 * credits, corrections, the change writer and activation all join the caller's, and change notices are off in the
 * test profile, so a saved change tells no one. The session is flushed before each plain-SQL read, which then sees the
 * transaction's own rows on the same connection.</p>
 *
 * <p><b>Dates.</b> D is always ahead (a change starts tomorrow or later), so the days credited here haven't come yet:
 * payroll prices a day from the facts attendance sends and doesn't refuse a date for being ahead. A version is
 * activated at least {@value #ACTIVATION_DAYS_AHEAD} days ahead and after the latest ACTIVE start (a version another
 * class left ACTIVE included), the vacancy runs until well after it, and the move is made from that date or later. D and the day before are kept out of Sundays (the fixture vacancies' week-off) and in one month.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VacancyPayChangeEngineIntegrationTest {

    /** Publishes at the fixture's 300 a day: Basic at the 300 floor plus its 13.33% Included Benefits needs 340. */
    private static final BigDecimal DAILY_RATE = new BigDecimal("400.00");
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");
    private static final String REASON = "The company agreed new terms with its workers";
    private static final String CORRECTION_REASON = "The check-out was entered late";
    /** The lock break's Overtime Pay: 3× (the top of the seed's 1×-3×) instead of 2×. */
    private static final BigDecimal NEW_MULTIPLIER = new BigDecimal("3");
    /** The lock break's "starts after": 2 h instead of the seed's 1 h, still inside 0-4 and before the 4 h cut-off. */
    private static final int NEW_STARTS_AFTER = 2;
    /** The lock break's Salary Bonus: 12% instead of 8.33%, inside the seed's 8.33%-20%. */
    private static final BigDecimal NEW_BONUS = new BigDecimal("12.00");
    /** How far ahead a test activates a version at least (spec section 8: after the latest ACTIVE start too). */
    private static final int ACTIVATION_DAYS_AHEAD = 40;
    /** The approved overtime of each overtime day. */
    private static final int OVERTIME_MINUTES = 60;
    /** Stored amounts have 6 decimals; a ratio worked out from them may differ in the last ones. */
    private static final BigDecimal AMOUNT_TOLERANCE = new BigDecimal("0.0001");
    private static final BigDecimal CENT = new BigDecimal("0.01");

    @Autowired
    private ApplicationContext context;
    @Autowired
    private VacancyPayChangeService changes;
    @Autowired
    private VacancyPayTermsServiceImpl payTerms;
    @Autowired
    private VacancyPayStructureRepository periods;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollCorrectionService corrections;
    @Autowired
    private ChangeImpactService impacts;
    @Autowired
    private AdminPayStructureController controller;
    @Autowired
    private PayStructureRepository structures;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private Clock clock;

    private CreditTestFixture fx;
    private UUID superAdmin;
    private PayStructureTestClient client;
    private TransactionTemplate tx;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        superAdmin = PayStructureTestClient.saveSuperAdmin(adminUsers, passwordEncoder, "pay-change-engine-it",
                "Pay Change Engine IT");
        client = new PayStructureTestClient(controller, structures, jwtAuthenticationConverter, superAdmin);
        tx = new TransactionTemplate(transactionManager);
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
        if (superAdmin != null) {
            jdbc.update("DELETE FROM admin_user WHERE id = ?", superAdmin);
        }
    }

    // ============================================================================================ Daily lock break

    /**
     * A lock break of Overtime Pay (3× from 2×, starting after 2 h instead of 1 h) from D. Attendance's "starts after"
     * reads change from D only; an hour of overtime on the day before is paid 2× on the published period and on D 3×
     * on the break's (the day itself pays the same); and the day before, corrected afterwards to half an hour, is
     * worked out again on the published period.
     */
    @Test
    void dailyLockBreak_paysEachDayByItsOwnPeriod_andTheDayBeforeCanStillBeCorrected() {
        Assignment a = dailyVacancy(true);
        PayStructureVersionResponse v1 = lockedVersion(a);
        PayStructureVersionResponse.Component overtime = component(v1, ComponentKind.OVERTIME_PAY);
        int oldStartsAfter = overtime.startsAfterHours().defaultHours();
        assertThat(NEW_MULTIPLIER).as("the seed's limits allow the break")
                .isBetween(overtime.companyMin(), overtime.companyMax());
        assertThat(NEW_STARTS_AFTER).as("the seed's hours allow the break").isNotEqualTo(oldStartsAfter)
                .isBetween(overtime.startsAfterHours().minHours(), overtime.startsAfterHours().maxHours());
        LocalDate d = changeDate();
        LocalDate dayBefore = d.minusDays(1);

        rolledBack(() -> {
            breakLock(a, d, overtime.componentId(), NEW_MULTIPLIER, NEW_STARTS_AFTER);
            List<VacancyPayStructure> terms = periodsOf(a);
            assertThat(terms).extracting(VacancyPayStructure::getChangeKind, VacancyPayStructure::getEffectiveFrom,
                            VacancyPayStructure::getPayStructureVersionId)
                    .containsExactly(tuple(VacancyPayChangeKind.PUBLISH, a.start(), v1.versionId()),
                            tuple(VacancyPayChangeKind.LOCK_BREAK, d, v1.versionId()));
            UUID published = terms.get(0).getId();
            UUID broken = terms.get(1).getId();

            assertThat(payTerms.overtimeStartsAfterHours(a.vacancyId(), dayBefore)).as("the day before")
                    .hasValue(oldStartsAfter);
            assertThat(payTerms.overtimeStartsAfterHours(a.vacancyId(), d)).as("from D").hasValue(NEW_STARTS_AFTER);
            assertThat(payTerms.overtimeStartsAfterHours(List.of(a.vacancyId()), dayBefore)).as("many, the day before")
                    .isEqualTo(Map.of(a.vacancyId(), oldStartsAfter));
            assertThat(payTerms.overtimeStartsAfterHours(List.of(a.vacancyId()), d)).as("many, from D")
                    .isEqualTo(Map.of(a.vacancyId(), NEW_STARTS_AFTER));

            // An hour of overtime on each day, each counted after that day's own "starts after".
            UUID dayBeforeAttendance = credit(a, dayBefore, overtimeEnd(oldStartsAfter, OVERTIME_MINUTES),
                    OVERTIME_MINUTES, true);
            credit(a, d, overtimeEnd(NEW_STARTS_AFTER, OVERTIME_MINUTES), OVERTIME_MINUTES, true);

            List<Priced> credits = priced(a);
            Priced dayBeforeDay = only(credits, dayBefore, "DAY");
            Priced dayBeforeOvertime = only(credits, dayBefore, "OVERTIME");
            Priced dDay = only(credits, d, "DAY");
            Priced dOvertime = only(credits, d, "OVERTIME");
            assertThat(List.of(dayBeforeDay, dayBeforeOvertime)).extracting(Priced::periodId)
                    .as("the day before, on the published period").containsOnly(published);
            assertThat(List.of(dDay, dOvertime)).extracting(Priced::periodId).as("D, on the break's period")
                    .containsOnly(broken);
            assertThat(credits).extracting(Priced::versionId).as("a lock break keeps the version")
                    .containsOnly(v1.versionId());
            assertThat(dDay.gross()).as("the day's own pay didn't change").isEqualByComparingTo(dayBeforeDay.gross());
            assertThat(dOvertime.gross()).as("the same hour at 3× instead of 2×").isCloseTo(
                    dayBeforeOvertime.gross().multiply(NEW_MULTIPLIER).divide(overtime.value(), MathContext.DECIMAL64),
                    within(AMOUNT_TOLERANCE));

            // Corrected after the break: half an hour of overtime instead of an hour, still at the published 2×.
            CorrectionResult corrected = correct(worked(a, dayBefore, dayBeforeAttendance,
                    overtimeEnd(oldStartsAfter, OVERTIME_MINUTES / 2), OVERTIME_MINUTES / 2, true));
            assertThat(corrected.posted().grossChange()).as("half the day before's overtime taken back")
                    .isCloseTo(dayBeforeOvertime.gross().divide(BigDecimal.valueOf(2), MathContext.DECIMAL64).negate(),
                            within(CENT));
            assertThat(correctionCredits(a, corrected)).as("the correction's credits")
                    .hasSize(corrected.correctionCreditIds().size()).isNotEmpty()
                    .allSatisfy(c -> {
                        assertThat(c.date()).isEqualTo(dayBefore);
                        assertThat(c.periodId()).as("worked out on the published period").isEqualTo(published);
                        assertThat(c.versionId()).isEqualTo(v1.versionId());
                    });
        });
    }

    // ================================================================================================= Daily move

    /**
     * A move to a newer Daily version (v1 with EPF switched off) from D. The day before is paid on the published period
     * under v1, with its EPF line; D on the move's period under the new version, with none and the same pay. The day
     * before, corrected afterwards to an hour less, is worked out again on v1.
     */
    @Test
    void dailyMove_paysTheDayBeforeOnTheOldVersion_andDOnTheNewOne_andTheDayBeforeCanStillBeCorrected() {
        LocalDate activatedFrom = activationDate();
        Assignment a = dailyVacancy(false, activatedFrom.plusDays(30));
        UUID v1 = lockedVersionId(a);
        LocalDate d = workingPairFrom(activatedFrom);
        LocalDate dayBefore = d.minusDays(1);

        rolledBack(() -> {
            PayStructureVersionResponse v2 = activateDailyWithoutEpf(activatedFrom);
            move(a, v2.versionId(), d);
            List<VacancyPayStructure> terms = periodsOf(a);
            assertThat(terms).extracting(VacancyPayStructure::getChangeKind, VacancyPayStructure::getEffectiveFrom,
                            VacancyPayStructure::getPayStructureVersionId)
                    .containsExactly(tuple(VacancyPayChangeKind.PUBLISH, a.start(), v1),
                            tuple(VacancyPayChangeKind.MOVE, d, v2.versionId()));
            UUID published = terms.get(0).getId();
            UUID moved = terms.get(1).getId();

            UUID dayBeforeAttendance = credit(a, dayBefore, SHIFT_END, null, false);
            credit(a, d, SHIFT_END, null, false);

            List<Priced> credits = priced(a);
            Priced onDayBefore = only(credits, dayBefore, "DAY");
            Priced onD = only(credits, d, "DAY");
            assertThat(onDayBefore.periodId()).isEqualTo(published);
            assertThat(onDayBefore.versionId()).isEqualTo(v1);
            assertThat(onD.periodId()).isEqualTo(moved);
            assertThat(onD.versionId()).isEqualTo(v2.versionId());
            assertThat(statutoryCodes(onDayBefore.id())).as("v1 has EPF switched on").contains("EPF");
            assertThat(statutoryCodes(onD.id())).as("the new version has EPF switched off").doesNotContain("EPF");
            assertThat(onD.gross()).as("EPF is taken from the pay, so the pay itself is the same")
                    .isEqualByComparingTo(onDayBefore.gross());

            // Corrected after the move: the worker left at 17:00, a part day, still worked out under v1.
            CorrectionResult corrected = correct(worked(a, dayBefore, dayBeforeAttendance, LocalTime.of(17, 0), null,
                    false));
            assertThat(corrected.posted().grossChange()).as("an hour less is paid").isNegative();
            assertThat(correctionCredits(a, corrected)).as("the correction's credits")
                    .hasSize(corrected.correctionCreditIds().size()).isNotEmpty()
                    .allSatisfy(c -> {
                        assertThat(c.date()).isEqualTo(dayBefore);
                        assertThat(c.periodId()).as("worked out on the published period").isEqualTo(published);
                        assertThat(c.versionId()).as("under the version it was paid under").isEqualTo(v1);
                    });
        });
    }

    // ============================================================================================ change impact

    /**
     * Who a statutory change reaches is decided by the version locked for each vacancy on the change's date. After a
     * move from D to a version with EPF switched off, an EPF change from the day before still reaches the vacancy
     * (v1 then), an EPF change from D no longer does, and an ESIC change from D still does (switched on in both).
     */
    @Test
    void changeImpact_readsTheVersionLockedOnTheDate_soAMoveTakesTheVacancyOutOfEpfFromD() {
        LocalDate activatedFrom = activationDate();
        Assignment a = dailyVacancy(false, activatedFrom.plusDays(30));
        LocalDate d = workingPairFrom(activatedFrom);
        UUID epf = categoryId("EPF");
        UUID esic = categoryId("ESIC");

        rolledBack(() -> {
            assertThat(vacancyIds(impacts.statutoryCategory(epf, d))).as("before the move: v1, EPF on")
                    .contains(a.vacancyId());

            PayStructureVersionResponse v2 = activateDailyWithoutEpf(activatedFrom);
            move(a, v2.versionId(), d);

            assertThat(vacancyIds(impacts.statutoryCategory(epf, d.minusDays(1)))).as("the day before: still v1")
                    .contains(a.vacancyId());
            assertThat(vacancyIds(impacts.statutoryCategory(epf, d))).as("from D: the new version, EPF off")
                    .doesNotContain(a.vacancyId());
            assertThat(vacancyIds(impacts.statutoryCategory(esic, d))).as("from D: the new version, ESIC still on")
                    .contains(a.vacancyId());
        });
    }

    // ============================================================================================ Salary month

    /**
     * A Salary month holding two periods: a lock break of the Bonus (on top of the pay, 12% instead of 8.33%) from D,
     * mid-month. The day before is paid on the published period with the old Bonus, D on the break's period with the
     * new one, on the same Basic Pay.
     */
    @Test
    void salaryMonthWithTwoPeriods_paysEachDayByItsOwnPeriod() {
        Assignment a = fx.assign(fx.newWorker(), fx.company(), VacancyType.SALARY, MONTHLY_SALARY,
                today().minusDays(5), today().plusDays(70), false, null, null, false);
        PayStructureVersionResponse v1 = lockedVersion(a);
        PayStructureVersionResponse.Component bonus = component(v1, ComponentKind.STATUTORY_BONUS);
        UUID basicId = component(v1, ComponentKind.BASIC_PAY).componentId();
        assertThat(NEW_BONUS).as("the seed's limits allow the break").isBetween(bonus.companyMin(), bonus.companyMax());
        LocalDate d = changeDate();
        LocalDate dayBefore = d.minusDays(1);
        assertThat(YearMonth.from(dayBefore)).as("one Salary month").isEqualTo(YearMonth.from(d));

        rolledBack(() -> {
            breakLock(a, d, bonus.componentId(), NEW_BONUS, null);
            List<VacancyPayStructure> terms = periodsOf(a);
            assertThat(terms).extracting(VacancyPayStructure::getChangeKind)
                    .containsExactly(VacancyPayChangeKind.PUBLISH, VacancyPayChangeKind.LOCK_BREAK);

            credit(a, dayBefore, SHIFT_END, null, false);
            credit(a, d, SHIFT_END, null, false);

            List<Priced> credits = priced(a);
            Priced onDayBefore = only(credits, dayBefore, "SALARY_DAY");
            Priced onD = only(credits, d, "SALARY_DAY");
            assertThat(onDayBefore.periodId()).as("the day before, on the published period")
                    .isEqualTo(terms.get(0).getId());
            assertThat(onD.periodId()).as("D, on the break's period").isEqualTo(terms.get(1).getId());
            assertThat(credits).extracting(Priced::versionId).containsOnly(v1.versionId());

            assertThat(earned(onD.id(), basicId)).as("the same Basic Pay on both days")
                    .isEqualByComparingTo(earned(onDayBefore.id(), basicId));
            BigDecimal bonusBefore = earned(onDayBefore.id(), bonus.componentId());
            assertThat(bonusBefore).as("the published Bonus is paid on the day before").isPositive();
            assertThat(earned(onD.id(), bonus.componentId())).as("12% instead of 8.33% of the same base").isCloseTo(
                    bonusBefore.multiply(NEW_BONUS).divide(bonus.value(), MathContext.DECIMAL64),
                    within(AMOUNT_TOLERANCE));
            assertThat(onD.gross()).as("so D pays more").isGreaterThan(onDayBefore.gross());
        });
    }

    // ================================================================================================== helpers

    /** One saved credit: its day, its type, the pay terms period and Pay Structure version it was priced under. */
    private record Priced(UUID id, LocalDate date, String type, UUID periodId, UUID versionId, BigDecimal gross,
                          UUID correctionId) {
    }

    /**
     * Runs {@code body} in a transaction that is always rolled back (the {@code rolledBack} pattern of
     * {@code ChangeImpactServiceIntegrationTest}): nothing it saves outlives it, whether its assertions pass or not.
     */
    private void rolledBack(Runnable body) {
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            body.run();
        });
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    /** A change's first day: the 15th of next month (always ahead, mid-month), kept clear of Sundays. */
    private LocalDate changeDate() {
        return workingPairFrom(today().plusMonths(1).withDayOfMonth(15));
    }

    /**
     * The first day from {@code from} on that is a working day of the fixture vacancies, with the day before also one
     * and in the same month: neither is a Sunday (their week-off) and the day isn't the 1st.
     */
    private static LocalDate workingPairFrom(LocalDate from) {
        LocalDate day = from;
        while (day.getDayOfMonth() == 1 || day.getDayOfWeek() == DayOfWeek.SUNDAY
                || day.minusDays(1).getDayOfWeek() == DayOfWeek.SUNDAY) {
            day = day.plusDays(1);
        }
        return day;
    }

    /** A new worker's one-worker Daily vacancy, in force from five days ago until well after every D used here. */
    private Assignment dailyVacancy(boolean overtimeAllowed) {
        return dailyVacancy(overtimeAllowed, today().plusDays(70));
    }

    /** A new worker's one-worker Daily vacancy, in force from five days ago until {@code end}. */
    private Assignment dailyVacancy(boolean overtimeAllowed, LocalDate end) {
        return fx.assign(fx.newWorker(), fx.company(), VacancyType.DAILY, DAILY_RATE, today().minusDays(5), end,
                overtimeAllowed, null, null, false);
    }

    /**
     * The day a test activates a new Daily version from: {@value #ACTIVATION_DAYS_AHEAD} days ahead, or the day after
     * the latest ACTIVE Daily start when that is later (activation refuses a date on or before it).
     */
    private LocalDate activationDate() {
        LocalDate latestStart = jdbc.queryForObject("SELECT max(effective_from) FROM pay_structure_version "
                + "WHERE pay_structure_id = ? AND state = 'ACTIVE'", LocalDate.class,
                client.structure(PayStructureType.DAILY).id());
        LocalDate earliest = today().plusDays(ACTIVATION_DAYS_AHEAD);
        return latestStart == null || latestStart.isBefore(earliest) ? earliest : latestStart.plusDays(1);
    }

    /** The version the vacancy was published on, from its one period (read before any change). */
    private UUID lockedVersionId(Assignment a) {
        return jdbc.queryForObject("SELECT pay_structure_version_id FROM vacancy_pay_structure WHERE vacancy_id = ?",
                UUID.class, a.vacancyId());
    }

    /** That version as GET #4 shows it: its components' identity ids, values and limits. */
    private PayStructureVersionResponse lockedVersion(Assignment a) {
        return client.version(client.structure(a.payType()).id(), lockedVersionId(a));
    }

    /**
     * Activates a new Daily version from {@code from}: a copy of the latest with EPF switched off, which is all that
     * differs, so a credit's EPF line tells which version priced it. Call it inside {@link #rolledBack} only: the
     * version must never be committed.
     */
    private PayStructureVersionResponse activateDailyWithoutEpf(LocalDate from) {
        UUID dailyId = client.structure(PayStructureType.DAILY).id();
        PayStructureVersionResponse draft = client.start(dailyId).draft();
        client.switchRow(dailyId, off(category(draft, "EPF")));
        PayStructureVersionResponse activated = client.activate(dailyId, from, null).draft();
        entityManager.flush();
        assertThat(activated.effectiveFrom()).isEqualTo(from);
        return activated;
    }

    /** Saves a lock break of one value of the vacancy from {@code from}, as this class's Super Admin. */
    private PayChangeResultView breakLock(Assignment a, LocalDate from, UUID componentId, BigDecimal value,
                                          Integer startsAfterHours) {
        PayChangeResultView saved = changes.breakLock(new BreakLockCommand(a.vacancyId(), from, REASON,
                List.of(new BreakLockCommand.Value(componentId, value, startsAfterHours))), superAdmin);
        entityManager.flush();
        assertThat(saved.kind()).isEqualTo(VacancyPayChangeKind.LOCK_BREAK);
        assertThat(saved.changed()).as("the vacancy changed").isEqualTo(1);
        return saved;
    }

    /** Saves a move of the one vacancy to {@code versionId} from {@code from}, as this class's Super Admin. */
    private PayChangeResultView move(Assignment a, UUID versionId, LocalDate from) {
        PayChangeResultView moved = changes.move(new MovePayTermsCommand(VacancyPayChangeScope.VACANCY,
                a.vacancyId(), versionId, from, REASON), superAdmin);
        entityManager.flush();
        assertThat(moved.kind()).isEqualTo(VacancyPayChangeKind.MOVE);
        assertThat(moved.changed()).as("the vacancy moved").isEqualTo(1);
        return moved;
    }

    /** The vacancy's pay terms periods, oldest first, as this transaction sees them. */
    private List<VacancyPayStructure> periodsOf(Assignment a) {
        return periods.findByVacancyIdOrderByEffectiveFromAsc(a.vacancyId());
    }

    /** The check-out of a day with {@code minutes} of overtime counted after {@code startsAfterHours} past the end. */
    private static LocalTime overtimeEnd(int startsAfterHours, int minutes) {
        return SHIFT_END.plusHours(startsAfterHours).plusMinutes(minutes);
    }

    /**
     * Inserts the day's attendance row (09:00 to {@code checkOut}, with its approved overtime) and hands the day to
     * payroll as attendance does once it is final; returns the attendance row.
     *
     * @param overtimeAllowed the flag the vacancy was created with
     */
    private UUID credit(Assignment a, LocalDate date, LocalTime checkOut, Integer overtimeMinutes,
                        boolean overtimeAllowed) {
        UUID attendanceId = fx.present(a, date, SHIFT_START, checkOut, overtimeMinutes);
        int made = ingestion.ingestDay(worked(a, date, attendanceId, checkOut, overtimeMinutes, overtimeAllowed));
        assertThat(made).as("credits made for %s", date).isPositive();
        return attendanceId;
    }

    /** What attendance sends for a day worked 09:00 to {@code checkOut}: to credit it, or as its corrected facts. */
    private static PayrollIngestionRequest worked(Assignment a, LocalDate date, UUID attendanceId, LocalTime checkOut,
                                                  Integer overtimeMinutes, boolean overtimeAllowed) {
        return CreditTestFixture.request(a, overtimeAllowed, PayrollIngestionRequest.Trial.NONE,
                CreditTestFixture.worked(date, attendanceId, SHIFT_START, checkOut, false, overtimeMinutes, null,
                        false));
    }

    /**
     * Posts the corrected day as a reviewer would: the preview, a new approved decision on the day's attendance row,
     * then the correction with the preview's fingerprint. Asked for and approved by this class's Super Admin
     * (self-approved), as the fixture's own maker and checker are only open to its package.
     */
    private CorrectionResult correct(PayrollIngestionRequest corrected) {
        entityManager.flush();
        CorrectionPreview preview = corrections.previewCorrection(corrected);
        UUID approvalId = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance_approval (id, attendance_id, subject, status, requested_at, "
                        + "decided_by_admin_id, decided_at) VALUES (?, ?, 'NORMAL_DAY', 'APPROVED', now(), ?, now())",
                approvalId, corrected.day().attendanceId(), superAdmin);
        CorrectionResult result = corrections.correctDay(corrected, new CorrectionMeta(approvalId, CORRECTION_REASON,
                superAdmin, superAdmin, true, preview.fingerprint()));
        assertThat(result.alreadyPosted()).as("a first posting").isFalse();
        assertThat(result.payrollCorrectionId()).isNotNull();
        assertThat(result.posted().fingerprint()).as("posted what was reviewed").isEqualTo(preview.fingerprint());
        return result;
    }

    /** The assignment's credits (originals and corrections), oldest day first, read with plain SQL. */
    private List<Priced> priced(Assignment a) {
        entityManager.flush();
        return jdbc.query("SELECT id, credit_date, credit_type, vacancy_pay_structure_id, pay_structure_version_id, "
                        + "gross_amount, payroll_correction_id FROM payroll_credit WHERE vacancy_application_id = ? "
                        + "ORDER BY credit_date, credit_type",
                (rs, rowNum) -> new Priced(rs.getObject("id", UUID.class), rs.getObject("credit_date", LocalDate.class),
                        rs.getString("credit_type"), rs.getObject("vacancy_pay_structure_id", UUID.class),
                        rs.getObject("pay_structure_version_id", UUID.class), rs.getBigDecimal("gross_amount"),
                        rs.getObject("payroll_correction_id", UUID.class)),
                a.applicationId());
    }

    /** The day's one credit of {@code type}. */
    private static Priced only(List<Priced> credits, LocalDate date, String type) {
        List<Priced> found = credits.stream().filter(c -> c.date().equals(date) && c.type().equals(type)).toList();
        assertThat(found).as("one %s credit on %s", type, date).hasSize(1);
        return found.get(0);
    }

    /** The correction credits one posting wrote. */
    private List<Priced> correctionCredits(Assignment a, CorrectionResult result) {
        return priced(a).stream().filter(c -> result.payrollCorrectionId().equals(c.correctionId())).toList();
    }

    /** The statutory categories a credit has lines in, by code. */
    private List<String> statutoryCodes(UUID creditId) {
        return jdbc.queryForList("SELECT DISTINCT k.code FROM payroll_credit_statutory s "
                + "JOIN statutory_component c ON c.id = s.statutory_component_id "
                + "JOIN statutory_category k ON k.id = c.statutory_category_id WHERE s.payroll_credit_id = ?",
                String.class, creditId);
    }

    /** What a credit pays for one component (the sum of its earning lines). */
    private BigDecimal earned(UUID creditId, UUID componentId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(amount), 0) FROM payroll_credit_earning "
                + "WHERE payroll_credit_id = ? AND pay_component_id = ?", BigDecimal.class, creditId, componentId);
    }

    private UUID categoryId(String code) {
        return jdbc.queryForObject("SELECT id FROM statutory_category WHERE code = ?", UUID.class, code);
    }

    private static List<UUID> vacancyIds(AffectedVacancies affected) {
        return affected.vacancies().stream().map(RunningVacancyLookup.RunningVacancy::vacancyId).toList();
    }
}
