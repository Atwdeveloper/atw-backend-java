package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayFacts;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.AdminPayStructureController;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.AdminVacancyPayTermsController;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionResponse;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeKind;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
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
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.LUNCH_MINUTES;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.byId;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.component;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * What the Super Admin's pay terms screen shows, and what the move and the lock break quote new terms with (payroll
 * redesign step 2e), on the real database:
 *
 * <ul>
 *   <li>GET pay-terms ({@link AdminVacancyPayTermsController#payTerms}): every period, oldest first, with the day it
 *       ends ({@code effectiveTo}: the day before the next one starts; none for the last), where it stands today
 *       ({@code IN_FORCE}, {@code SCHEDULED}) and the change that added it ({@code changeId}; none for the publish),
 *       and every value with its version's limits and whether a lock break may change it ({@code breakable}: a
 *       company choice, except Festival Pay, which each company festival sets).</li>
 *   <li>{@link VacancyPayTermsServiceImpl#quoteChange}: the quote of new values on a version from a date, its blocks
 *       returned rather than thrown; a 422 naming each value the version doesn't allow, which leaves the caller's
 *       transaction usable; a 404 for an unknown version.</li>
 *   <li>{@link VacancyPayTermsServiceImpl#quoteLockedAt}: a vacancy's current terms on a date, from the period in
 *       force then; a 422 before its pay terms start.</li>
 * </ul>
 *
 * <p><b>How.</b> As in {@link VacancyPayChangeEngineIntegrationTest}: the vacancies come from
 * {@link CreditTestFixture}, committed and deleted by it after each test, and a lock break is saved through the real
 * {@link VacancyPayChangeService} inside a transaction that is always rolled back ({@link #rolledBack}), with every
 * read that needs it made inside that same transaction, so the change, its period and its values leave no trace. The
 * endpoint is called on the Spring-proxied controller as a Super Admin, the way
 * {@code VacancyPayTermsAuthorizationIntegrationTest} calls it.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VacancyPayTermsChangeViewIntegrationTest {

    /** Publishes at the fixture's 300 a day: Basic at the 300 floor plus its 13.33% Included Benefits needs 340. */
    private static final BigDecimal DAILY_RATE = new BigDecimal("400.00");
    /** A Daily pay rate the fixture's 300 a day minimum wage can't be carried on. */
    private static final BigDecimal LOW_DAILY_RATE = new BigDecimal("200.00");
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");
    private static final String REASON = "The company agreed new terms with its workers";
    private static final String ADMIN_NAME = "Pay Terms View IT";
    /** The lock break's Overtime Pay: 3× (the top of the seed's 1×-3×) instead of 2×. */
    private static final BigDecimal NEW_MULTIPLIER = new BigDecimal("3");
    /** The lock break's "starts after": 2 h instead of the seed's 1 h, still inside 0-4 and before the 4 h cut-off. */
    private static final int NEW_STARTS_AFTER = 2;

    @Autowired
    private ApplicationContext context;
    @Autowired
    private VacancyPayChangeService changes;
    @Autowired
    private VacancyPayTermsServiceImpl payTerms;
    @Autowired
    private AdminVacancyPayTermsController payTermsController;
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
    private TransactionTemplate readOnly;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        superAdmin = PayStructureTestClient.saveSuperAdmin(adminUsers, passwordEncoder, "pay-terms-view-it",
                ADMIN_NAME);
        client = new PayStructureTestClient(controller, structures, jwtAuthenticationConverter, superAdmin);
        tx = new TransactionTemplate(transactionManager);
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
        if (superAdmin != null) {
            jdbc.update("DELETE FROM admin_user WHERE id = ?", superAdmin);
        }
    }

    // =============================================================================================== GET pay-terms

    /**
     * A lock break saved from D. The published period ends the day before and pays today; the break's starts on D,
     * has no end, is scheduled, and names its change, reason, admin and (unchanged) version. Overtime Pay shows its
     * old and its new value and hours, every other value is carried as it was, every value shows its version's
     * limits, and on Daily only Overtime Pay is breakable: Festival Pay has a range but is not, the rest are fixed.
     */
    @Test
    void aSavedLockBreak_showsThePublishedPeriodEndingTheDayBefore_andTheBreakScheduledFromD() {
        Assignment a = dailyVacancy();
        PayStructureVersionResponse v1 = lockedVersion(a);
        PayStructureVersionResponse.Component overtime = component(v1, ComponentKind.OVERTIME_PAY);
        UUID festivalId = component(v1, ComponentKind.FESTIVAL_PAY).componentId();
        LocalDate d = changeDate();

        rolledBack(() -> {
            PayChangeResultView saved = breakOvertime(a, overtime, d);
            VacancyPayTermsView view = client.asSuperAdmin(() -> payTermsController.payTerms(a.vacancyId()).data());

            assertThat(view.vacancyId()).isEqualTo(a.vacancyId());
            assertThat(view.periods()).extracting(VacancyPayTermsView.Period::changeKind)
                    .containsExactly(VacancyPayChangeKind.PUBLISH, VacancyPayChangeKind.LOCK_BREAK);
            VacancyPayTermsView.Period published = view.periods().get(0);
            VacancyPayTermsView.Period broken = view.periods().get(1);

            assertThat(published.effectiveFrom()).isEqualTo(a.start());
            assertThat(published.effectiveTo()).as("ends the day before the break starts").isEqualTo(d.minusDays(1));
            assertThat(published.status()).as("it pays today").isEqualTo(VacancyPayTermsView.PeriodStatus.IN_FORCE);
            assertThat(published.changeId()).as("added by the publish, not by a change").isNull();
            assertThat(published.payStructureVersionId()).isEqualTo(v1.versionId());

            assertThat(broken.effectiveFrom()).isEqualTo(d);
            assertThat(broken.effectiveTo()).as("the last period has no end").isNull();
            assertThat(broken.status()).as("it starts after today")
                    .isEqualTo(VacancyPayTermsView.PeriodStatus.SCHEDULED);
            assertThat(broken.changeId()).isEqualTo(saved.changeId());
            assertThat(broken.reason()).isEqualTo(REASON);
            assertThat(broken.changedBy().id()).isEqualTo(superAdmin);
            assertThat(broken.changedBy().name()).isEqualTo(ADMIN_NAME);
            assertThat(broken.payStructureVersionId()).as("a lock break keeps the version")
                    .isEqualTo(v1.versionId());
            assertThat(broken.versionNo()).isEqualTo(v1.versionNo());
            assertThat(broken.quoteSnapshot()).as("the new terms' quote, saved with the period").isNotNull();

            VacancyPayTermsView.Value before = value(published, overtime.componentId());
            VacancyPayTermsView.Value after = value(broken, overtime.componentId());
            assertThat(before.value()).isEqualByComparingTo(overtime.value());
            assertThat(before.startsAfterHours()).isEqualTo(overtime.startsAfterHours().defaultHours());
            assertThat(after.value()).isEqualByComparingTo(NEW_MULTIPLIER);
            assertThat(after.startsAfterHours()).isEqualTo(NEW_STARTS_AFTER);
            assertThat(componentIds(broken)).as("the same values in both periods")
                    .containsExactlyInAnyOrderElementsOf(componentIds(published));
            for (VacancyPayTermsView.Value old : published.values()) {
                if (!old.componentId().equals(overtime.componentId())) {
                    assertThat(value(broken, old.componentId()).value()).as("%s, carried as it was", old.name())
                            .isEqualByComparingTo(old.value());
                }
            }

            for (VacancyPayTermsView.Period period : view.periods()) {
                assertThat(period.values()).filteredOn(VacancyPayTermsView.Value::breakable)
                        .extracting(VacancyPayTermsView.Value::componentId)
                        .as("on Daily only Overtime Pay can be changed by a lock break")
                        .containsExactly(overtime.componentId());
                VacancyPayTermsView.Value festival = value(period, festivalId);
                assertThat(festival.companyMin()).as("Festival Pay has a range the company chooses in")
                        .isLessThan(festival.companyMax());
                assertThat(festival.breakable()).as("but each company festival sets it (step 2f)").isFalse();
                period.values().forEach(v -> assertShowsTheVersionsLimits(v, byId(v1, v.componentId())));
            }
        });
    }

    /**
     * A Salary vacancy just published has one period: in force, with no end and no change. Its breakable values are
     * its version's company choices (Overtime Pay, the Bonus and Earned Leave), not Festival Pay nor the fixed Night
     * Allowance and Week-off Work Pay. An unknown vacancy is a 404.
     */
    @Test
    void aPublishedSalaryVacancy_hasOnePeriodInForce_withItsCompanyChoicesBreakable_andAnUnknownOneIs404() {
        Assignment a = fx.assign(fx.newWorker(), fx.company(), VacancyType.SALARY, MONTHLY_SALARY,
                today().minusDays(5), today().plusDays(70), false, null, null, false);
        PayStructureVersionResponse v1 = lockedVersion(a);

        VacancyPayTermsView view = client.asSuperAdmin(() -> payTermsController.payTerms(a.vacancyId()).data());

        assertThat(view.periods()).hasSize(1);
        VacancyPayTermsView.Period only = view.periods().get(0);
        assertThat(only.changeKind()).isEqualTo(VacancyPayChangeKind.PUBLISH);
        assertThat(only.effectiveFrom()).isEqualTo(a.start());
        assertThat(only.effectiveTo()).as("the only period has no end").isNull();
        assertThat(only.status()).isEqualTo(VacancyPayTermsView.PeriodStatus.IN_FORCE);
        assertThat(only.changeId()).isNull();
        assertThat(only.payStructureVersionId()).isEqualTo(v1.versionId());
        assertThat(only.values()).filteredOn(VacancyPayTermsView.Value::breakable)
                .extracting(VacancyPayTermsView.Value::componentId)
                .containsExactlyInAnyOrder(idOf(v1, ComponentKind.OVERTIME_PAY),
                        idOf(v1, ComponentKind.STATUTORY_BONUS), idOf(v1, ComponentKind.EARNED_LEAVE));
        assertThat(only.values()).filteredOn(v -> !v.breakable())
                .extracting(VacancyPayTermsView.Value::componentId)
                .contains(idOf(v1, ComponentKind.FESTIVAL_PAY), idOf(v1, ComponentKind.NIGHT_ALLOWANCE),
                        idOf(v1, ComponentKind.WEEK_OFF_WORK_PAY));
        only.values().forEach(v -> assertShowsTheVersionsLimits(v, byId(v1, v.componentId())));

        UUID unknown = UUID.randomUUID();
        assertThatThrownBy(() -> client.asSuperAdmin(() -> payTermsController.payTerms(unknown)))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage(VacancyPayTermsServiceImpl.NO_PAY_TERMS);
    }

    // ================================================================================================ quoteChange

    /**
     * The quote of new values on the vacancy's version from a date: the values used (the picked one marked chosen)
     * and the overtime they give, with no block. Blocks come back in the quote rather than refusing it: an overtime
     * that starts as late as the check-out cut-off can never be recorded, and a pay rate below the minimum wage fails
     * its check.
     */
    @Test
    void quoteChange_quotesTheNewValues_andReturnsItsBlocksInsteadOfRefusing() {
        Assignment a = dailyVacancy();
        PayStructureVersionResponse v1 = lockedVersion(a);
        PayStructureVersionResponse.Component overtime = component(v1, ComponentKind.OVERTIME_PAY);
        int latestHours = overtime.startsAfterHours().maxHours();
        LocalDate on = changeDate();

        VacancyPayQuote quote = payTerms.quoteChange(v1.versionId(), facts(a, DAILY_RATE),
                List.of(new VacancyPayValue(overtime.componentId(), NEW_MULTIPLIER, NEW_STARTS_AFTER)), on);
        VacancyPayQuote unreachable = payTerms.quoteChange(v1.versionId(), facts(a, DAILY_RATE),
                List.of(new VacancyPayValue(overtime.componentId(), NEW_MULTIPLIER, latestHours)), on);
        VacancyPayQuote underpaid = payTerms.quoteChange(v1.versionId(), facts(a, LOW_DAILY_RATE), List.of(), on);

        assertThat(quote.payStructureVersionId()).isEqualTo(v1.versionId());
        assertThat(quote.versionNo()).isEqualTo(v1.versionNo());
        assertThat(quote.asOf()).isEqualTo(on);
        VacancyPayQuote.ValueUsed picked = valueUsed(quote, overtime.componentId());
        assertThat(picked.value()).isEqualByComparingTo(NEW_MULTIPLIER);
        assertThat(picked.startsAfterHours()).isEqualTo(NEW_STARTS_AFTER);
        assertThat(picked.chosen()).as("the picked value").isTrue();
        assertThat(quote.valuesUsed()).filteredOn(v -> !v.componentId().equals(overtime.componentId()))
                .as("every other value is the version's own").isNotEmpty()
                .noneMatch(VacancyPayQuote.ValueUsed::chosen);
        assertThat(quote.overtime().startsAfterHours()).isEqualTo(NEW_STARTS_AFTER);
        assertThat(quote.blocks()).isEmpty();

        assertThat(unreachable.blocks()).as("overtime starting after %d h, the seed's latest", latestHours)
                .anySatisfy(block -> assertThat(block).startsWith(
                        "No overtime can be recorded on this vacancy: it starts after " + latestHours + " h"));
        assertThat(underpaid.minimumWage().applies()).isTrue();
        assertThat(underpaid.minimumWage().passed()).as("200 a day can't carry Basic at the 300 floor").isFalse();
        assertThat(underpaid.blocks()).contains(underpaid.minimumWage().message());
    }

    /**
     * Values the version doesn't allow are refused with a 422 naming each one by its position (a multiplier above
     * Overtime Pay's limit, and a value for the fixed Bonus), and the refusal leaves the caller's transaction usable:
     * the change's preview quotes many vacancies in one transaction. An unknown version is a 404.
     */
    @Test
    void quoteChange_refusesValuesTheVersionDoesntAllow_with422_andAnUnknownVersionWith404() {
        Assignment a = dailyVacancy();
        PayStructureVersionResponse v1 = lockedVersion(a);
        PayStructureVersionResponse.Component overtime = component(v1, ComponentKind.OVERTIME_PAY);
        UUID bonusId = idOf(v1, ComponentKind.STATUTORY_BONUS);
        VacancyPayFacts facts = facts(a, DAILY_RATE);
        List<VacancyPayValue> picks = List.of(
                new VacancyPayValue(overtime.componentId(), overtime.companyMax().add(BigDecimal.ONE), null),
                new VacancyPayValue(bonusId, new BigDecimal("9.00"), null));
        LocalDate on = changeDate();

        Boolean rollbackOnly = readOnly.execute(status -> {
            Throwable refused = catchThrowable(() -> payTerms.quoteChange(v1.versionId(), facts, picks, on));
            assertThat(refused).isInstanceOfSatisfying(BusinessRuleException.class, e -> {
                assertThat(e.getStatus().value()).isEqualTo(422);
                assertThat(e.getMessage()).isEqualTo("The vacancy's pay has 2 problems. Fix them and try again.");
                assertThat(e.getFieldErrors()).extracting(ApiError.FieldError::field)
                        .containsExactly("payValues[0].value", "payValues[1].componentId");
                assertThat(e.getFieldErrors().get(0).message()).startsWith(overtime.name() + " must be between ");
                assertThat(e.getFieldErrors().get(1).message())
                        .isEqualTo(bonusId + " is not a company choice in the Daily Pay Structure in force.");
            });
            return status.isRollbackOnly();
        });
        assertThat(rollbackOnly).as("the refusal didn't mark the caller's transaction rollback-only").isFalse();

        UUID unknown = UUID.randomUUID();
        assertThatThrownBy(() -> payTerms.quoteChange(unknown, facts, List.of(), on))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("No Pay Structure version " + unknown + ".");
    }

    // ============================================================================================== quoteLockedAt

    /**
     * A vacancy's current terms on a date: before its pay terms start there are none (a 422), and once a lock break
     * is saved from D the day before is still quoted on the published values and D on the broken ones, from the same
     * version, its overtime dearer per hour.
     */
    @Test
    void quoteLockedAt_quotesThePeriodInForceOnTheDate_andRefusesADateBeforeThePayTerms() {
        Assignment a = dailyVacancy();
        PayStructureVersionResponse v1 = lockedVersion(a);
        PayStructureVersionResponse.Component overtime = component(v1, ComponentKind.OVERTIME_PAY);
        int oldStartsAfter = overtime.startsAfterHours().defaultHours();
        VacancyPayFacts facts = facts(a, DAILY_RATE);
        LocalDate d = changeDate();

        assertThatThrownBy(() -> payTerms.quoteLockedAt(a.vacancyId(), facts, a.start().minusDays(1)))
                .isInstanceOf(BusinessRuleException.class).hasMessage(VacancyPayTermsServiceImpl.NO_PAY_TERMS);

        rolledBack(() -> {
            breakOvertime(a, overtime, d);
            VacancyPayQuote dayBefore = payTerms.quoteLockedAt(a.vacancyId(), facts, d.minusDays(1));
            VacancyPayQuote onD = payTerms.quoteLockedAt(a.vacancyId(), facts, d);

            assertThat(dayBefore.asOf()).isEqualTo(d.minusDays(1));
            assertThat(onD.asOf()).isEqualTo(d);
            assertThat(List.of(dayBefore, onD)).extracting(VacancyPayQuote::payStructureVersionId)
                    .as("a lock break keeps the version").containsOnly(v1.versionId());
            VacancyPayQuote.ValueUsed published = valueUsed(dayBefore, overtime.componentId());
            assertThat(published.value()).as("the day before").isEqualByComparingTo(overtime.value());
            assertThat(published.startsAfterHours()).isEqualTo(oldStartsAfter);
            assertThat(dayBefore.overtime().startsAfterHours()).isEqualTo(oldStartsAfter);
            VacancyPayQuote.ValueUsed broken = valueUsed(onD, overtime.componentId());
            assertThat(broken.value()).as("from D").isEqualByComparingTo(NEW_MULTIPLIER);
            assertThat(broken.startsAfterHours()).isEqualTo(NEW_STARTS_AFTER);
            assertThat(onD.overtime().startsAfterHours()).isEqualTo(NEW_STARTS_AFTER);
            assertThat(onD.overtime().perHour()).as("3× instead of 2× of the same hourly rate")
                    .isGreaterThan(dayBefore.overtime().perHour());
        });
    }

    // ================================================================================================== helpers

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

    /**
     * A change's first day: the 15th of next month (always ahead, mid-month), moved on until neither it nor the day
     * before is a Sunday, the fixture vacancies' week-off.
     */
    private LocalDate changeDate() {
        LocalDate day = today().plusMonths(1).withDayOfMonth(15);
        while (day.getDayOfWeek() == DayOfWeek.SUNDAY || day.minusDays(1).getDayOfWeek() == DayOfWeek.SUNDAY) {
            day = day.plusDays(1);
        }
        return day;
    }

    /**
     * A new worker's one-worker Daily vacancy that allows overtime, in force from five days ago until well after every
     * D used here.
     */
    private Assignment dailyVacancy() {
        return fx.assign(fx.newWorker(), fx.company(), VacancyType.DAILY, DAILY_RATE, today().minusDays(5),
                today().plusDays(70), true, null, null, false);
    }

    /**
     * What the vacancy module sends for one of the Daily vacancies here at {@code payRate}: 09:00-18:00 with an unpaid
     * hour's lunch, Sunday off, overtime allowed, no picks.
     */
    private static VacancyPayFacts facts(Assignment a, BigDecimal payRate) {
        return new VacancyPayFacts(a.payType(), a.companyId(), a.companyAddressId(), a.designationId(), payRate,
                SHIFT_START, SHIFT_END, LUNCH_MINUTES, false, Set.of(DayOfWeek.SUNDAY), true, List.of(), null, null);
    }

    /**
     * The version the vacancy was published on, read from its one period before any change, as GET #4 shows it: its
     * components' identity ids, values and limits.
     */
    private PayStructureVersionResponse lockedVersion(Assignment a) {
        UUID versionId = jdbc.queryForObject("SELECT pay_structure_version_id FROM vacancy_pay_structure "
                + "WHERE vacancy_id = ?", UUID.class, a.vacancyId());
        return client.version(client.structure(a.payType()).id(), versionId);
    }

    /**
     * Saves a lock break of the vacancy's Overtime Pay from {@code from} (3×, starting after 2 h), as this class's
     * Super Admin. Call it inside {@link #rolledBack} only.
     */
    private PayChangeResultView breakOvertime(Assignment a, PayStructureVersionResponse.Component overtime,
                                              LocalDate from) {
        assertThat(NEW_MULTIPLIER).as("the seed's limits allow the break")
                .isBetween(overtime.companyMin(), overtime.companyMax());
        PayChangeResultView saved = changes.breakLock(new BreakLockCommand(a.vacancyId(), from, REASON,
                List.of(new BreakLockCommand.Value(overtime.componentId(), NEW_MULTIPLIER, NEW_STARTS_AFTER))),
                superAdmin);
        entityManager.flush();
        assertThat(saved.kind()).isEqualTo(VacancyPayChangeKind.LOCK_BREAK);
        assertThat(saved.changed()).as("the vacancy changed").isEqualTo(1);
        return saved;
    }

    private static UUID idOf(PayStructureVersionResponse version, ComponentKind kind) {
        return component(version, kind).componentId();
    }

    private static VacancyPayTermsView.Value value(VacancyPayTermsView.Period period, UUID componentId) {
        return period.values().stream().filter(v -> v.componentId().equals(componentId)).findFirst()
                .orElseThrow(() -> new AssertionError("No value of " + componentId + " in the period from "
                        + period.effectiveFrom()));
    }

    private static List<UUID> componentIds(VacancyPayTermsView.Period period) {
        return period.values().stream().map(VacancyPayTermsView.Value::componentId).toList();
    }

    private static VacancyPayQuote.ValueUsed valueUsed(VacancyPayQuote quote, UUID componentId) {
        return quote.valuesUsed().stream().filter(v -> v.componentId().equals(componentId)).findFirst()
                .orElseThrow(() -> new AssertionError("No value of " + componentId + " in the quote on "
                        + quote.asOf()));
    }

    /** A value shows its component's name and its version's limits: the value's, and Overtime Pay's hours. */
    private static void assertShowsTheVersionsLimits(VacancyPayTermsView.Value value,
                                                     PayStructureVersionResponse.Component component) {
        assertThat(value.name()).isEqualTo(component.name());
        assertSameAmount(value.companyMin(), component.companyMin(), component.name() + "'s lower limit");
        assertSameAmount(value.companyMax(), component.companyMax(), component.name() + "'s upper limit");
        if (component.kind() == ComponentKind.OVERTIME_PAY) {
            assertThat(value.startsAfterMin()).isEqualTo(component.startsAfterHours().minHours());
            assertThat(value.startsAfterMax()).isEqualTo(component.startsAfterHours().maxHours());
        } else {
            assertThat(value.startsAfterMin()).as("only Overtime Pay has hours: %s", component.name()).isNull();
            assertThat(value.startsAfterMax()).as("only Overtime Pay has hours: %s", component.name()).isNull();
        }
    }

    private static void assertSameAmount(BigDecimal shown, BigDecimal expected, String what) {
        if (expected == null) {
            assertThat(shown).as(what).isNull();
        } else {
            assertThat(shown).as(what).isEqualByComparingTo(expected);
        }
    }
}
