package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayFacts;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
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
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.LUNCH_MINUTES;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * {@link VacancyPayTermsServiceImpl#quoteLockedOn} on the real database (payroll redesign step 2d): a published
 * vacancy's quote from its locked terms on a given date with a given minimum daily wage, which the minimum wage preview
 * uses to quote a vacancy with the old and with the new rate.
 *
 * <ul>
 *   <li>On today, with the minimum wage in force today, it is exactly the vacancy's own preview
 *       ({@link VacancyPayTermsServiceImpl#previewLocked}).</li>
 *   <li>With another wage on another date, the quote is made on that date with that wage, from the same locked
 *       version: a wage the pay can't cover fails the minimum-wage check, and the engine tops the day up.</li>
 *   <li>Before the vacancy's pay terms start it is refused like a preview, and the refusal leaves the caller's
 *       transaction able to commit (the preview quotes many vacancies in one transaction, counting a refused
 *       one).</li>
 * </ul>
 *
 * <p><b>How.</b> The vacancies come from {@link CreditTestFixture}: created, published and filled through the real
 * services, with the fixture's own skill category and its minimum wage (300 a day from 2020), read back here through
 * the same reader the quote uses. The tests commit, and the fixture deletes what each test made.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VacancyPayTermsQuoteLockedOnIntegrationTest {

    /** Publishes at the fixture's 300 a day: Basic at the 300 floor plus its 13.33% Included Benefits needs 340. */
    private static final BigDecimal DAILY_RATE = new BigDecimal("400.00");
    /** A minimum daily wage the 400-a-day pay can't cover with Basic and its Included Benefits. */
    private static final BigDecimal HIGHER_WAGE = new BigDecimal("900.00");

    @Autowired
    private ApplicationContext context;
    @Autowired
    private VacancyPayTermsServiceImpl payTerms;
    @Autowired
    private PayRulesReader payRules;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private Clock clock;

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

    /** On today with today's minimum wage, nothing differs from the published vacancy's own preview. */
    @Test
    void onTodayWithTheWageInForce_itIsExactlyTheVacancysOwnPreview() {
        LocalDate today = LocalDate.now(clock);
        Assignment a = dailyVacancy(today.minusDays(3));
        VacancyPayFacts facts = facts(a);

        VacancyPayQuote preview = payTerms.previewLocked(a.vacancyId(), facts);
        VacancyPayQuote quote = payTerms.quoteLockedOn(a.vacancyId(), facts, today, wageInForce(a, today));

        assertThat(quote).isEqualTo(preview);
        assertThat(quote.asOf()).isEqualTo(today);
        assertThat(quote.minimumWage().passed()).as("the published pay covers the wage in force").isTrue();
    }

    /**
     * Five days on, with 900 a day instead of the 300 in force: the quote is made on that date with that wage, from the
     * same locked version. 400 a day can't carry it, so the check fails with its block and the day costs more.
     */
    @Test
    void withAnotherWageOnAnotherDate_itQuotesThatWageOnThatDate() {
        LocalDate later = LocalDate.now(clock).plusDays(5);
        Assignment a = dailyVacancy(LocalDate.now(clock).minusDays(3));
        VacancyPayFacts facts = facts(a);

        VacancyPayQuote inForce = payTerms.quoteLockedOn(a.vacancyId(), facts, later, wageInForce(a, later));
        VacancyPayQuote higher = payTerms.quoteLockedOn(a.vacancyId(), facts, later, HIGHER_WAGE);

        assertThat(higher.asOf()).isEqualTo(later);
        assertThat(higher.minimumDailyWage()).isEqualByComparingTo(HIGHER_WAGE);
        assertThat(higher.payStructureVersionId()).as("the vacancy's locked version")
                .isEqualTo(inForce.payStructureVersionId());
        assertThat(inForce.minimumWage().passed()).as("the wage in force is covered").isTrue();
        assertThat(higher.minimumWage().applies()).isTrue();
        assertThat(higher.minimumWage().passed()).as("400 a day can't carry Basic at 900 with its Included Benefits")
                .isFalse();
        assertThat(higher.blocks()).contains(higher.minimumWage().message());
        assertThat(higher.totals().wages()).as("the engine tops the day up to the higher floor")
                .isGreaterThan(inForce.totals().wages());
        assertThat(higher.totals().grandTotal()).isGreaterThan(inForce.totals().grandTotal());
    }

    /**
     * Before the vacancy's pay terms start there is nothing to quote: the same refusal as a preview's. Caught inside a
     * caller's transaction, it leaves that transaction able to commit (a rollback-only mark would also make the
     * template's commit fail).
     */
    @Test
    void beforeThePayTermsStart_itIsRefused_andTheCallersTransactionCanStillCommit() {
        LocalDate today = LocalDate.now(clock);
        Assignment a = dailyVacancy(today.plusDays(10));
        VacancyPayFacts facts = facts(a);

        Boolean rollbackOnly = readOnly.execute(status -> {
            Throwable refused = catchThrowable(() -> payTerms.quoteLockedOn(a.vacancyId(), facts, today.plusDays(3),
                    HIGHER_WAGE));
            assertThat(refused).isInstanceOf(BusinessRuleException.class)
                    .hasMessage(VacancyPayTermsServiceImpl.NO_PAY_TERMS);
            return status.isRollbackOnly();
        });

        assertThat(rollbackOnly).as("the refusal didn't mark the caller's transaction rollback-only").isFalse();
    }

    /** A new worker's one-worker Daily vacancy at the fixture's company, its pay terms in force from {@code start}. */
    private Assignment dailyVacancy(LocalDate start) {
        return fx.assign(fx.newWorker(), fx.company(), VacancyType.DAILY, DAILY_RATE, start, start.plusDays(40), false,
                null, null, false);
    }

    /**
     * What the vacancy module sends for one of the fixture's vacancies: 09:00-18:00 with an unpaid hour's lunch, Sunday
     * off, no overtime, no picks.
     */
    private static VacancyPayFacts facts(Assignment a) {
        return new VacancyPayFacts(a.payType(), a.companyId(), a.companyAddressId(), a.designationId(), a.payRate(),
                SHIFT_START, SHIFT_END, LUNCH_MINUTES, false, Set.of(DayOfWeek.SUNDAY), false, List.of(), null, null);
    }

    /** The minimum daily wage every other quote of the vacancy looks up on {@code date}: the fixture's own. */
    private BigDecimal wageInForce(Assignment a, LocalDate date) {
        return readOnly.execute(status -> {
            PayRulesReader.MinimumWage wage = payRules.minimumWage(a.designationId(), a.companyId(),
                    a.companyAddressId(), date);
            assertThat(wage.problem()).as("a minimum wage on %s", date).isNull();
            return wage.rate().minDailyRate();
        });
    }
}
