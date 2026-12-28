package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.EarningLineKind;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The schema V86 ({@code V86__payroll_month_end_adjustment.sql}, payroll redesign step 2b, plan §18 AU) leaves on the
 * real database, read from the catalog and proven with rows:
 *
 * <ul>
 *   <li>{@code payroll_credit}: the new type {@code MONTH_END_ADJUSTMENT}; its shape (a Salary month line: no
 *       attendance row, a gross of either sign but never 0, and no statutory, fund, deduction, top-up or low-wage flag);
 *       {@code adjustment_seq}, set exactly on an adjustment and from 1; the gross and fund CHECKs that let an
 *       adjustment be negative like a correction; one number per assignment and work month, while two adjustments may
 *       share a date (the one-credit-per-day-and-type index leaves them out).</li>
 *   <li>{@code payroll_credit_earning}: an adjustment line has no component and is a wallet line of the Pay Rate
 *       Breakup, inside the pay rate, never Extra Pay, never 0; and a credit has at most one.</li>
 * </ul>
 *
 * <p>An adjustment is saved the way {@code MonthEndAdjuster} saves it: through {@link PayrollCredit#monthEndAdjustment}
 * and {@link PayrollCreditEarning#monthEndAdjustment} and their repositories - so the test also proves the entities map
 * the new column (the context starts only when Hibernate's schema validation accepts it). Its Salary day credit is made
 * by the real credit writer ({@link PayrollCreditIngestionService#ingestDay}) from {@link CreditTestFixture}'s data.
 * Those rows are committed and deleted after each test by the fixture's clean-up. A row that breaks a rule is written
 * inside a transaction that is always rolled back; each update breaks exactly the rule it names (PostgreSQL reports the
 * first broken CHECK by name, so an update that broke two could name the other).</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MonthEndAdjustmentMigrationIntegrationTest {

    /** PostgreSQL's SQL states for a broken CHECK and a unique key. */
    private static final String CHECK_VIOLATION = "23514";
    private static final String UNIQUE_VIOLATION = "23505";
    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final LocalDate OCT_30 = LocalDate.of(2026, 10, 30);
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    private static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);
    private static final BigDecimal SALARY = new BigDecimal("20000.00");
    /** Example 4's adjustment (₹20,000, 31 days, 2 unpaid absences, Fixed 26): 20,000 × 2 × (1/31 − 1/26). */
    private static final BigDecimal AMOUNT = new BigDecimal("-248.138958");
    /** A third absence's difference afterwards: 20,000 × 3 × (1/31 − 1/26) − (−248.138958). */
    private static final BigDecimal DIFFERENCE = new BigDecimal("-124.069479");
    private static final Instant POSTED_AT = Instant.parse("2026-11-01T00:45:00Z");
    private static final String SNAPSHOT = "{\"test\":\"month-end adjustment\"}";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollCreditRepository credits;
    @Autowired
    private PayrollCreditEarningRepository earnings;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private CreditTestFixture fx;

    /** What {@link #post} saved: the month's Salary day credit (1 Oct), its attendance row, the adjustment and its line. */
    private record Posted(Assignment assignment, UUID attendanceId, PayrollCredit salaryDay, PayrollCredit adjustment,
                          PayrollCreditEarning line) {
    }

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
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

    // ================================================================================================= the catalog

    @Test
    void theSchema_numbersAnAdjustmentWithinItsMonth_andHasTheNewChecksAndIndexes() {
        Map<String, Object> seq = column("payroll_credit", "adjustment_seq");
        assertThat(seq.get("data_type")).as("an INTEGER: Hibernate maps the entity's Integer to it").isEqualTo("integer");
        assertThat(seq.get("is_nullable")).as("set only on an adjustment").isEqualTo("YES");

        assertThat(constraintDefinition("payroll_credit", "chk_payroll_credit_credit_type")).singleElement().asString()
                .startsWith("CHECK").contains("'MONTH_END_ADJUSTMENT'").contains("'CORRECTION'").contains("'SALARY_DAY'");
        for (String check : List.of("chk_payroll_credit_gross_amount_non_negative",
                "chk_payroll_credit_fund_total_range")) {
            assertThat(constraintDefinition("payroll_credit", check)).as(check).singleElement().asString()
                    .startsWith("CHECK").contains("'CORRECTION'").contains("'MONTH_END_ADJUSTMENT'");
        }
        assertThat(constraintDefinition("payroll_credit", "chk_payroll_credit_month_end_adjustment_shape"))
                .singleElement().asString().startsWith("CHECK").contains("'MONTH_END_ADJUSTMENT'")
                .contains("'SALARY'").contains("attendance_id IS NULL").contains("below_minimum_wage");
        assertThat(constraintDefinition("payroll_credit", "chk_payroll_credit_adjustment_seq")).singleElement()
                .asString().startsWith("CHECK").contains("'MONTH_END_ADJUSTMENT'")
                .contains("adjustment_seq IS NOT NULL").contains("adjustment_seq >= 1");
        assertThat(constraintDefinition("payroll_credit_earning", "chk_payroll_credit_earning_adjustment_shape"))
                .singleElement().asString().startsWith("CHECK").contains("'MONTH_END_ADJUSTMENT'")
                .contains("pay_component_id IS NULL").contains("'PAY_RATE_BREAKUP'").contains("'WALLET'");

        assertThat(indexDefinition("payroll_credit", "uq_payroll_credit_adjustment_seq")).singleElement().asString()
                .startsWith("CREATE UNIQUE INDEX ")
                .contains("payroll_credit USING btree (vacancy_application_id, ").contains("date_trunc('month'")
                .contains("adjustment_seq) WHERE ").contains("'MONTH_END_ADJUSTMENT'");
        assertThat(indexDefinition("payroll_credit", "uq_payroll_credit_app_date_type")).singleElement().asString()
                .startsWith("CREATE UNIQUE INDEX ")
                .contains("payroll_credit USING btree (vacancy_application_id, credit_date, credit_type) WHERE ")
                .contains("'CORRECTION'").contains("'MONTH_END_ADJUSTMENT'");
        assertThat(indexDefinition("payroll_credit_earning", "uq_payroll_credit_earning_one_adjustment"))
                .singleElement().asString().startsWith("CREATE UNIQUE INDEX ")
                .contains("payroll_credit_earning USING btree (payroll_credit_id) WHERE ")
                .contains("'MONTH_END_ADJUSTMENT'");
    }

    // ==================================================================================================== the rows

    /**
     * An adjustment saved by the entity factories is read back as written: a Salary month line dated on the month's
     * last day, numbered 1, with no attendance row, its gross as its net (nothing else on it), PENDING like any Salary
     * pay, the month's versions copied from its Salary day credit; and its one line, a wallet line of the Pay Rate
     * Breakup with no component.
     */
    @Test
    void aPostedAdjustment_isSavedWithItsOneLine_andReadBackAsWritten() {
        Posted p = post();

        PayrollCredit adjustment = credits.findById(p.adjustment().getId()).orElseThrow();
        assertThat(adjustment.getCreditType()).isEqualTo(CreditType.MONTH_END_ADJUSTMENT);
        assertThat(adjustment.isMonthEndAdjustment()).isTrue();
        assertThat(adjustment.getAdjustmentSeq()).isEqualTo(1);
        assertThat(adjustment.getCreditDate()).isEqualTo(OCT_31);
        assertThat(adjustment.getPayrollYearMonth()).isEqualTo(OCTOBER);
        assertThat(adjustment.getAttendanceId()).isNull();
        assertThat(adjustment.getVacancyType()).isEqualTo(PayStructureType.SALARY);
        assertThat(adjustment.getGrossAmount()).isEqualByComparingTo(AMOUNT);
        assertThat(adjustment.getNetAmount()).as("net = gross: nothing else on it").isEqualByComparingTo(AMOUNT);
        assertThat(adjustment.getWorkerStatutoryTotal()).isEqualByComparingTo("0");
        assertThat(adjustment.getCompanyStatutoryTotal()).isEqualByComparingTo("0");
        assertThat(adjustment.getFundTotal()).isEqualByComparingTo("0");
        assertThat(adjustment.getTotalDeductionsApplied()).isEqualByComparingTo("0");
        assertThat(adjustment.getMinWageTopUp()).isEqualByComparingTo("0");
        assertThat(adjustment.isBelowMinimumWage()).isFalse();
        assertThat(adjustment.getOvertimeMinutes()).isNull();
        assertThat(adjustment.isTrial()).isFalse();
        assertThat(adjustment.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
        assertThat(adjustment.getReleaseKind()).isNull();
        assertThat(adjustment.getVacancyPayStructureId()).isEqualTo(p.salaryDay().getVacancyPayStructureId());
        assertThat(adjustment.getPayStructureVersionId()).isEqualTo(p.salaryDay().getPayStructureVersionId());
        assertThat(adjustment.getMinimumWageRateId()).isEqualTo(p.salaryDay().getMinimumWageRateId());
        assertThat(adjustment.getSettingsSnapshot()).contains("month-end adjustment");
        assertThat(credits.findById(p.salaryDay().getId()).orElseThrow().getAdjustmentSeq())
                .as("a Salary day credit has no number").isNull();

        assertThat(earnings.findByPayrollCreditIdIn(List.of(adjustment.getId()))).singleElement().satisfies(line -> {
            assertThat(line.getLineKind()).isEqualTo(EarningLineKind.MONTH_END_ADJUSTMENT);
            assertThat(line.getPayComponentId()).isNull();
            assertThat(line.getSection()).isEqualTo(PaySection.PAY_RATE_BREAKUP);
            assertThat(line.isInsidePayRate()).isTrue();
            assertThat(line.isExtraPayPart()).isFalse();
            assertThat(line.getGoesTo()).isEqualTo(PayDestination.WALLET);
            assertThat(line.getAmount()).isEqualByComparingTo(AMOUNT);
        });
    }

    /**
     * The shape CHECK keeps an adjustment a Salary month line: each update below breaks exactly that rule and is
     * refused (a vacancy type other than Salary - moved to HELD, as only Salary may be PENDING; an attendance row; a
     * gross of 0; any statutory, fund, deduction or top-up amount, each with the net kept adding up; the low-wage flag).
     * An adjustment of either sign is accepted, in every money state.
     */
    @Test
    void theShapeCheck_refusesAnAdjustmentThatIsntASalaryMonthLine_andAcceptsEitherSignInEveryMoneyState() {
        Posted p = post();
        UUID adjustment = p.adjustment().getId();
        String shape = "chk_payroll_credit_month_end_adjustment_shape";

        assertRefusedBy(shape, "UPDATE payroll_credit SET vacancy_type = 'DAILY', status = 'HELD' WHERE id = ?",
                adjustment);
        assertRefusedBy(shape, "UPDATE payroll_credit SET attendance_id = ? WHERE id = ?", p.attendanceId(),
                adjustment);
        assertRefusedBy(shape, "UPDATE payroll_credit SET gross_amount = 0, net_amount = 0 WHERE id = ?", adjustment);
        assertRefusedBy(shape, "UPDATE payroll_credit SET worker_statutory_total = 1, net_amount = net_amount - 1 "
                + "WHERE id = ?", adjustment);
        assertRefusedBy(shape, "UPDATE payroll_credit SET company_statutory_total = 1 WHERE id = ?", adjustment);
        assertRefusedBy(shape, "UPDATE payroll_credit SET fund_total = 1, net_amount = net_amount - 1 WHERE id = ?",
                adjustment);
        assertRefusedBy(shape, "UPDATE payroll_credit SET total_deductions_applied = 1, net_amount = net_amount - 1 "
                + "WHERE id = ?", adjustment);
        assertRefusedBy(shape, "UPDATE payroll_credit SET min_wage_top_up = 1 WHERE id = ?", adjustment);
        assertRefusedBy(shape, "UPDATE payroll_credit SET below_minimum_wage = TRUE WHERE id = ?", adjustment);

        assertAllowed("a positive adjustment (Fixed 30 in February)",
                "UPDATE payroll_credit SET gross_amount = 66.666667, net_amount = 66.666667 WHERE id = ?", adjustment);
        assertAllowed("HELD with an undecided unpaid trial",
                "UPDATE payroll_credit SET status = 'HELD', trial = TRUE WHERE id = ?", adjustment);
        assertAllowed("RELEASED at the worker's exit",
                "UPDATE payroll_credit SET status = 'RELEASED', release_kind = 'EXIT', released_at = now() "
                        + "WHERE id = ?", adjustment);
        assertAllowed("RELEASED with its month",
                "UPDATE payroll_credit SET status = 'RELEASED', release_kind = 'MONTH_RELEASE', released_at = now() "
                        + "WHERE id = ?", adjustment);
        assertAllowed("FORFEITED with a failed unpaid trial",
                "UPDATE payroll_credit SET status = 'FORFEITED', trial = TRUE WHERE id = ?", adjustment);

        CreditRow row = fx.credit(adjustment);
        assertThat(row.status()).as("every change was rolled back").isEqualTo("PENDING");
        assertThat(row.vacancyType()).isEqualTo("SALARY");
        assertThat(row.attendanceId()).isNull();
        assertThat(row.gross()).isEqualByComparingTo(AMOUNT);
        assertThat(row.net()).isEqualByComparingTo(AMOUNT);
    }

    /** {@code adjustment_seq} is set on every adjustment and on nothing else, from 1. */
    @Test
    void theNumberCheck_numbersEveryAdjustmentFromOne_andNoOtherCredit() {
        Posted p = post();
        UUID adjustment = p.adjustment().getId();
        UUID salaryDay = p.salaryDay().getId();
        String seq = "chk_payroll_credit_adjustment_seq";

        assertRefusedBy(seq, "UPDATE payroll_credit SET adjustment_seq = NULL WHERE id = ?", adjustment);
        assertRefusedBy(seq, "UPDATE payroll_credit SET adjustment_seq = 0 WHERE id = ?", adjustment);
        assertRefusedBy(seq, "UPDATE payroll_credit SET adjustment_seq = -1 WHERE id = ?", adjustment);
        assertRefusedBy(seq, "UPDATE payroll_credit SET adjustment_seq = 1 WHERE id = ?", salaryDay);
        assertAllowed("a later number", "UPDATE payroll_credit SET adjustment_seq = 7 WHERE id = ?", adjustment);

        assertThat(jdbc.queryForObject("SELECT adjustment_seq FROM payroll_credit WHERE id = ?", Integer.class,
                adjustment)).as("every change was rolled back").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT adjustment_seq FROM payroll_credit WHERE id = ?", Integer.class,
                salaryDay)).isNull();
    }

    /**
     * The credit type CHECK takes the new type and still refuses an unknown one; the widened gross and fund CHECKs let
     * an adjustment be negative (the saved one is), while a day credit still can't be: a negative gross breaks both
     * rules (the fund range needs 0 ≤ fund ≤ gross), so either may be named, and a fund above the gross breaks the fund
     * range alone.
     */
    @Test
    void theTypeAndSignChecks_takeTheNewType_andStillRefuseANegativeOrOverfundedDayCredit() {
        Posted p = post();
        UUID salaryDay = p.salaryDay().getId();

        assertRefusedBy("chk_payroll_credit_credit_type",
                "UPDATE payroll_credit SET credit_type = 'MONTH_END' WHERE id = ?", salaryDay);

        Throwable negativeDay = catchThrowable(() -> inRolledBackTransaction(() -> jdbc.update(
                "UPDATE payroll_credit SET gross_amount = -1, "
                        + "net_amount = -1 - worker_statutory_total - fund_total - total_deductions_applied "
                        + "WHERE id = ?", salaryDay)));
        assertThat(negativeDay).as("a negative Salary day credit").isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(negativeDay).getSQLState()).isEqualTo(CHECK_VIOLATION);
        assertThat(serverError(negativeDay).getConstraint())
                .isIn("chk_payroll_credit_fund_total_range", "chk_payroll_credit_gross_amount_non_negative");

        assertRefusedBy("chk_payroll_credit_fund_total_range",
                "UPDATE payroll_credit SET fund_total = gross_amount + 1, "
                        + "net_amount = gross_amount - worker_statutory_total - (gross_amount + 1) "
                        + "- total_deductions_applied WHERE id = ?", salaryDay);

        assertThat(fx.credit(p.adjustment().getId()).gross()).as("the adjustment's negative gross was accepted")
                .isNegative();
        assertThat(fx.credit(salaryDay).type()).as("every change was rolled back").isEqualTo("SALARY_DAY");
    }

    /**
     * Two adjustments of a month may share a date (a later difference is dated on the month's last day too): the
     * one-credit-per-day-and-type index leaves them out. Their number is the key instead: number 1 again in the same
     * assignment and work month is refused whatever its date, while number 1 of another month is accepted. A second
     * Salary day credit of a day is still refused.
     */
    @Test
    void twoAdjustmentsMayShareADate_butANumberIsUsedOncePerAssignmentAndMonth() {
        Posted p = post();

        assertThatCode(() -> inRolledBackTransaction(() -> credits.saveAndFlush(
                adjustmentOf(p.salaryDay(), OCT_31, DIFFERENCE, 2))))
                .as("a second adjustment of October, on 31 Oct too, numbered 2").doesNotThrowAnyException();

        Throwable sameNumber = catchThrowable(() -> inRolledBackTransaction(() -> credits.saveAndFlush(
                adjustmentOf(p.salaryDay(), OCT_30, DIFFERENCE, 1))));
        assertThat(sameNumber).as("number 1 again in October, on another date")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(sameNumber).getSQLState()).isEqualTo(UNIQUE_VIOLATION);
        assertThat(serverError(sameNumber).getConstraint()).isEqualTo("uq_payroll_credit_adjustment_seq");

        assertThatCode(() -> inRolledBackTransaction(() -> {
            PayrollCredit second = credits.saveAndFlush(adjustmentOf(p.salaryDay(), OCT_31, DIFFERENCE, 2));
            assertThat(jdbc.update("UPDATE payroll_credit SET credit_date = ?, payroll_month = ?, adjustment_seq = 1 "
                    + "WHERE id = ?", NOV_30, NOV_1, second.getId())).isOne();
        })).as("number 1 of November, for the same assignment").doesNotThrowAnyException();

        Throwable secondDay = catchThrowable(() -> inRolledBackTransaction(() -> credits.saveAndFlush(
                new PayrollCredit(sameDayAgain(p.salaryDay())))));
        assertThat(secondDay).as("a second Salary day credit for 1 Oct")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(secondDay).getSQLState()).isEqualTo(UNIQUE_VIOLATION);
        assertThat(serverError(secondDay).getConstraint()).isEqualTo("uq_payroll_credit_app_date_type");

        assertThat(fx.credits(p.assignment().applicationId())).as("every change was rolled back")
                .extracting(CreditRow::id)
                .containsExactlyInAnyOrder(p.salaryDay().getId(), p.adjustment().getId());
    }

    /**
     * The line CHECK keeps an adjustment line the adjustment's wallet line: each update breaks exactly that rule (a
     * component, another section, outside the pay rate, an Extra Pay part, to a fund, an amount of 0). A positive line
     * is accepted. A credit has one adjustment line: a second is refused by its own index (the line index of V74 can't
     * catch it, as its component is empty).
     */
    @Test
    void theLineCheck_refusesALineThatIsntTheAdjustmentsWalletLine_andACreditHasOneAdjustmentLine() {
        Posted p = post();
        UUID line = p.line().getId();
        UUID componentId = earnings.findByPayrollCreditIdIn(List.of(p.salaryDay().getId())).stream()
                .map(PayrollCreditEarning::getPayComponentId).filter(Objects::nonNull).findFirst().orElseThrow();
        String shape = "chk_payroll_credit_earning_adjustment_shape";

        assertRefusedBy(shape, "UPDATE payroll_credit_earning SET pay_component_id = ? WHERE id = ?", componentId,
                line);
        assertRefusedBy(shape, "UPDATE payroll_credit_earning SET section = 'BENEFITS' WHERE id = ?", line);
        assertRefusedBy(shape, "UPDATE payroll_credit_earning SET inside_pay_rate = FALSE WHERE id = ?", line);
        assertRefusedBy(shape, "UPDATE payroll_credit_earning SET extra_pay_part = TRUE WHERE id = ?", line);
        assertRefusedBy(shape, "UPDATE payroll_credit_earning SET goes_to = 'FUND' WHERE id = ?", line);
        assertRefusedBy(shape, "UPDATE payroll_credit_earning SET amount = 0 WHERE id = ?", line);
        assertAllowed("a positive adjustment line", "UPDATE payroll_credit_earning SET amount = 66.666667 WHERE id = ?",
                line);

        Throwable secondLine = catchThrowable(() -> inRolledBackTransaction(() -> earnings.saveAndFlush(
                PayrollCreditEarning.monthEndAdjustment(p.adjustment().getId(), DIFFERENCE))));
        assertThat(secondLine).as("a second adjustment line on the credit")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(secondLine).getSQLState()).isEqualTo(UNIQUE_VIOLATION);
        assertThat(serverError(secondLine).getConstraint()).isEqualTo("uq_payroll_credit_earning_one_adjustment");

        assertThat(earnings.findByPayrollCreditIdIn(List.of(p.adjustment().getId()))).as("every change was rolled back")
                .singleElement().satisfies(l -> {
                    assertThat(l.getPayComponentId()).isNull();
                    assertThat(l.getAmount()).isEqualByComparingTo(AMOUNT);
                });
    }

    // ============================================================================================= helpers

    /**
     * Saves October's adjustment the way {@code MonthEndAdjuster} does: the real credit writer credits a worked 1 Oct
     * of a ₹20,000 Salary assignment (one Salary day credit, PENDING), then the adjustment credit (Example 4's amount,
     * numbered 1, dated 31 Oct) and its one line are saved through the factories.
     */
    private Posted post() {
        Assignment a = fx.assign(fx.newWorker(), fx.company(), VacancyType.SALARY, SALARY, OCT_1, OCT_31, false, null,
                null, false);
        UUID attendanceId = fx.present(a, OCT_1, SHIFT_START, SHIFT_END, null);
        assertThat(ingestion.ingestDay(fx.workedDay(a, OCT_1, attendanceId, SHIFT_START, SHIFT_END))).isEqualTo(1);
        List<CreditRow> rows = fx.credits(a.applicationId());
        assertThat(rows).as("one Salary day credit for 1 Oct").singleElement().extracting(CreditRow::type)
                .isEqualTo("SALARY_DAY");
        PayrollCredit salaryDay = credits.findById(rows.get(0).id()).orElseThrow();
        PayrollCredit adjustment = credits.saveAndFlush(adjustmentOf(salaryDay, OCT_31, AMOUNT, 1));
        PayrollCreditEarning line = earnings.saveAndFlush(
                PayrollCreditEarning.monthEndAdjustment(adjustment.getId(), AMOUNT));
        return new Posted(a, attendanceId, salaryDay, adjustment, line);
    }

    /** An October adjustment of {@code salaryDay}'s assignment: PENDING, paid in October. */
    private static PayrollCredit adjustmentOf(PayrollCredit salaryDay, LocalDate date, BigDecimal amount, int seq) {
        return PayrollCredit.monthEndAdjustment(salaryDay, date, OCTOBER, amount, SNAPSHOT, false, false, POSTED_AT,
                seq);
    }

    /** A second credit of the same day and type as {@code original}, which the credit writer would never make. */
    private static PayrollCredit.Draft sameDayAgain(PayrollCredit original) {
        return new PayrollCredit.Draft(original.getVacancyApplicationId(), original.getWorkerId(),
                original.getCompanyId(), original.getAttendanceId(), original.getCreditDate(),
                original.getPayrollYearMonth(), original.getCreditType(), original.isTrial(),
                original.getVacancyPayStructureId(), original.getPayStructureVersionId(),
                original.getMinimumWageRateId(), "{}", original.getGrossAmount(), original.getWorkerStatutoryTotal(),
                original.getCompanyStatutoryTotal(), original.getFundTotal(), original.getTotalDeductionsApplied(),
                original.getMinWageTopUp(), original.isBelowMinimumWage(), original.getOvertimeMinutes(),
                original.getVacancyType(), false, false, false, POSTED_AT);
    }

    /** The column's type, length, nullability and default in the application's schema. */
    private Map<String, Object> column(String table, String column) {
        return jdbc.queryForMap("SELECT data_type, character_maximum_length, is_nullable, column_default "
                + "FROM information_schema.columns "
                + "WHERE table_schema = current_schema() AND table_name = ? AND column_name = ?", table, column);
    }

    /** Asserts that {@code sql} (rolled back) breaks exactly the CHECK {@code constraint}. */
    private void assertRefusedBy(String constraint, String sql, Object... args) {
        Throwable thrown = catchThrowable(() -> inRolledBackTransaction(() -> jdbc.update(sql, args)));
        assertThat(thrown).as(constraint + ": " + sql).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(thrown).getSQLState()).as(constraint + ": " + sql).isEqualTo(CHECK_VIOLATION);
        assertThat(serverError(thrown).getConstraint()).as(sql).isEqualTo(constraint);
    }

    /** Asserts that {@code sql} (rolled back) changes one row without breaking a rule. */
    private void assertAllowed(String what, String sql, Object... args) {
        assertThatCode(() -> inRolledBackTransaction(() -> assertThat(jdbc.update(sql, args)).isOne()))
                .as(what).doesNotThrowAnyException();
    }

    /** The table's constraint {@code name} as {@code pg_get_constraintdef} prints it; empty when it is missing. */
    private List<String> constraintDefinition(String table, String name) {
        return jdbc.queryForList("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conrelid = ?::text::regclass AND conname = ?", String.class, table, name);
    }

    /** The definition of the table's index {@code name} ({@code pg_indexes}); empty when it is missing. */
    private List<String> indexDefinition(String table, String name) {
        return jdbc.queryForList("SELECT indexdef FROM pg_indexes WHERE schemaname = current_schema() "
                + "AND tablename = ? AND indexname = ?", String.class, table, name);
    }

    /** Runs {@code work} in a new transaction that is rolled back at the end, whether it fails or not. */
    private void inRolledBackTransaction(Runnable work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            status.setRollbackOnly();
            work.run();
        });
    }

    /**
     * The PostgreSQL error behind {@code thrown}: its SQL state and constraint name, which (unlike the message text)
     * don't depend on the server's language.
     */
    private static ServerErrorMessage serverError(Throwable thrown) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException psql && psql.getServerErrorMessage() != null) {
                return psql.getServerErrorMessage();
            }
        }
        throw new AssertionError("Expected a PostgreSQL error, got: " + thrown);
    }
}
