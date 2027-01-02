package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.payroll.application.CreateDeductionCommand;
import in.anytimework.atwbackend.payroll.application.DeductionSearchCriteria;
import in.anytimework.atwbackend.payroll.application.DeductionService;
import in.anytimework.atwbackend.payroll.application.DeductionView;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.domain.DeductionStatus;
import in.anytimework.atwbackend.payroll.domain.WorkerDeduction;
import in.anytimework.atwbackend.payroll.domain.WorkerDeductionRepository;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.vacancy.application.VacancyApplicationService;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.WorkerRemovalReason;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.IST;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The deduction fix (plan §18 AX) on the local {@code atw_test} Postgres, through the real sweep and the real payroll
 * writer: a deduction is taken only from the assignment it was made for, only from its start date (and, when
 * recurring, until its end date), a one-time deduction the walls cut short is carried to the next worked days until it
 * is fully recovered, a stopped deduction is never taken again, and a forfeited trial credit gives back what it took.
 * It also runs the V96 migration (Flyway at start-up), the assignment lookup the vacancy module implements, and the
 * new queries for real.
 *
 * <p>Every vacancy here is Daily at ₹1,000 a day, which reaches the wallet whole (the Benefits go into the funds on
 * top), so a day can lose at most half of it, ₹500, to deductions (the seeded 50% wall; the minimum-wage wall allows
 * more). The attendance rows are inserted with plain SQL, so the sweep is the only path that credits them. Not
 * {@code @Transactional}: the sweep commits each day, so {@link CreditTestFixture#cleanUp()} deletes the rows.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WorkerDeductionCreditIntegrationTest {

    private static final LocalDate SEP_30 = LocalDate.of(2026, 9, 30);
    private static final LocalDate OCT_2 = LocalDate.of(2026, 10, 2);
    private static final LocalDate OCT_3 = LocalDate.of(2026, 10, 3);
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate OCT_6 = LocalDate.of(2026, 10, 6);
    private static final LocalDate OCT_7 = LocalDate.of(2026, 10, 7);
    private static final LocalTime NINE_AM = LocalTime.of(9, 0);
    private static final LocalTime SIX_PM = LocalTime.of(18, 0);
    private static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditSweepService sweep;
    @Autowired
    private DeductionService deductionService;
    @Autowired
    private WorkerDeductionRepository deductions;
    @Autowired
    private VacancyApplicationService vacancyApplications;
    @Autowired
    private JdbcTemplate jdbc;

    private CreditTestFixture fx;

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

    /** One deduction line: the day of the credit that took it, and how much. */
    private record Line(LocalDate date, BigDecimal amount) {
    }

    private List<Line> linesOf(UUID deductionId) {
        return jdbc.query("SELECT c.credit_date, d.amount FROM payroll_credit_deduction d "
                        + "JOIN payroll_credit c ON c.id = d.payroll_credit_id WHERE d.worker_deduction_id = ? "
                        + "ORDER BY c.credit_date",
                (rs, n) -> new Line(rs.getObject(1, LocalDate.class), rs.getBigDecimal(2)), deductionId);
    }

    private OffsetDateTime fullyRecoveredAt(UUID deductionId) {
        return jdbc.queryForObject("SELECT fully_recovered_at FROM worker_deduction WHERE id = ?",
                OffsetDateTime.class, deductionId);
    }

    private UUID typeWithoutApproval() {
        return jdbc.queryForObject("SELECT id FROM deduction_type WHERE needs_approval = FALSE "
                + "AND status = 'ACTIVE' ORDER BY display_order LIMIT 1", UUID.class);
    }

    private Assignment daily(UUID worker, LocalDate start, LocalDate end) {
        return fx.assign(worker, fx.company(), VacancyType.DAILY, DAILY_RATE, start, end, false, null, null, false);
    }

    // ======================================================================================== the assignment's own

    /**
     * The bug the fix closes: deductions used to be the worker's at the company, so a canteen charge made on one
     * vacancy kept being taken on the worker's next vacancy at the same company. Now it stays on its own assignment.
     */
    @Test
    void aDeductionIsTakenOnlyFromTheAssignmentItWasMadeFor_notFromTheWorkersNextVacancyAtTheSameCompany() {
        UUID worker = fx.newWorker();
        Assignment first = daily(worker, OCT_1, OCT_3);
        Assignment next = daily(worker, OCT_5, OCT_7);
        UUID canteen = fx.recurringDeduction(first, new BigDecimal("50.00"));
        fx.presentEveryWorkingDay(first, OCT_1, OCT_3);   // Thursday to Saturday
        fx.presentEveryWorkingDay(next, OCT_5, OCT_7);    // Monday to Wednesday

        assertThat(sweep.sweepOne(first.applicationId()).creditsCreated()).isEqualTo(3);
        assertThat(sweep.sweepOne(next.applicationId()).creditsCreated()).isEqualTo(3);

        assertThat(fx.credits(first.applicationId())).extracting(CreditRow::deductions)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("50"), new BigDecimal("50"), new BigDecimal("50"));
        assertThat(fx.credits(next.applicationId())).extracting(CreditRow::deductions)
                .allSatisfy(d -> assertThat(d).isEqualByComparingTo("0"));
        assertThat(linesOf(canteen)).extracting(Line::date).containsExactly(OCT_1, OCT_2, OCT_3);
    }

    // ============================================================================================ carry forward

    /**
     * A ₹1,200 one-time recovery: ₹500 a day is all the walls let through, so it comes out of three days (₹500, ₹500,
     * ₹200), is marked fully recovered by the third, and the days after it are not charged.
     */
    @Test
    void aOneTimeDeductionTheWallsCutShort_isCarriedToTheNextWorkedDays_untilFullyRecovered() {
        UUID worker = fx.newWorker();
        Assignment a = daily(worker, OCT_1, OCT_7);
        UUID advance = fx.oneTimeDeduction(a, new BigDecimal("1200.00"), SEP_30);
        fx.presentEveryWorkingDay(a, OCT_1, OCT_7);       // 1, 2, 3, 5, 6, 7 Oct

        assertThat(sweep.sweepOne(a.applicationId()).creditsCreated()).isEqualTo(6);

        List<Line> lines = linesOf(advance);
        assertThat(lines).extracting(Line::date).containsExactly(OCT_1, OCT_2, OCT_3);
        assertThat(lines).extracting(Line::amount).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("500"), new BigDecimal("500"), new BigDecimal("200"));
        assertThat(fullyRecoveredAt(advance)).as("marked by the credit that took the last of it").isNotNull();

        DeductionView view = deductionService.get(advance);
        assertThat(view.status()).isEqualTo(DeductionStatus.RECOVERED);
        assertThat(view.totalDeducted()).isEqualByComparingTo("1200");
        assertThat(view.amountRemaining()).isEqualByComparingTo("0");
    }

    // =================================================================================================== dates

    @Test
    void aRecurringDeductionIsTakenFromItsStartDateUntilItsEndDate_only() {
        UUID worker = fx.newWorker();
        Assignment a = daily(worker, OCT_1, OCT_7);
        UUID canteen = deductions.save(new WorkerDeduction(a.companyId(), a.workerId(), a.applicationId(),
                typeWithoutApproval(), false, new BigDecimal("40.00"), true, OCT_2, OCT_5, fx.adminId(),
                "Canteen, 2 to 5 Oct")).getId();
        fx.presentEveryWorkingDay(a, OCT_1, OCT_7);

        sweep.sweepOne(a.applicationId());

        assertThat(linesOf(canteen)).extracting(Line::date).containsExactly(OCT_2, OCT_3, OCT_5);
        assertThat(linesOf(canteen)).extracting(Line::amount)
                .allSatisfy(amount -> assertThat(amount).isEqualByComparingTo("40"));
    }

    // ==================================================================================================== stop

    @Test
    void aStoppedDeductionIsNeverTakenAgain_andKeepsWhatItAlreadyTook() {
        UUID worker = fx.newWorker();
        Assignment a = daily(worker, OCT_1, OCT_31);
        UUID canteen = fx.recurringDeduction(a, new BigDecimal("50.00"));
        fx.presentEveryWorkingDay(a, OCT_1, OCT_2);
        assertThat(sweep.sweepOne(a.applicationId()).creditsCreated()).as("1 and 2 Oct").isEqualTo(2);

        DeductionView stopped = deductionService.stop(canteen, fx.adminId(), "No longer eats at the canteen");

        assertThat(stopped.status()).isEqualTo(DeductionStatus.STOPPED);
        fx.present(a, OCT_3, NINE_AM, SIX_PM, null);
        fx.present(a, OCT_5, NINE_AM, SIX_PM, null);
        assertThat(sweep.sweepOne(a.applicationId()).creditsCreated()).as("3 and 5 Oct").isEqualTo(2);

        assertThat(linesOf(canteen)).extracting(Line::date).containsExactly(OCT_1, OCT_2);
        DeductionView view = deductionService.get(canteen);
        assertThat(view.totalDeducted()).isEqualByComparingTo("100");
        assertThat(view.stopReason()).isEqualTo("No longer eats at the canteen");
        assertThatThrownBy(() -> deductionService.stop(canteen, fx.adminId(), "again"))
                .isInstanceOf(BusinessRuleException.class).hasMessageStartingWith("This deduction was already stopped");
    }

    // ================================================================================================= forfeit

    /**
     * A worker removed inside an unpaid trial is never paid the held day (forfeited), so the ₹10 the held credit took
     * was never really recovered: the deduction is owed again, and shows as not recovered (the assignment ended).
     */
    @Test
    void aForfeitedTrialCredit_givesBackTheOneTimeDeductionItRecovered() {
        UUID worker = fx.newWorker();
        // A 4-hour unpaid trial (the most a Daily vacancy may have): the 2 hours of 1 Oct don't pass it, so the day
        // is HELD. It pays 120/540 of the day, about ₹222, and the walls let about ₹111 of it go to deductions.
        Assignment a = fx.assign(worker, fx.company(), VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false, null, 4,
                false);
        UUID uniform = fx.oneTimeDeduction(a, new BigDecimal("10.00"), SEP_30);
        fx.present(a, OCT_1, NINE_AM, LocalTime.of(11, 0), null);
        assertThat(sweep.sweepOne(a.applicationId()).creditsCreated()).as("1 Oct, held").isEqualTo(1);
        assertThat(fx.credits(a.applicationId())).extracting(CreditRow::status).containsExactly("HELD");
        assertThat(fullyRecoveredAt(uniform)).as("the held credit took all of it").isNotNull();

        vacancyApplications.removeWorker(a.vacancyId(), worker, WorkerRemovalReason.PERFORMANCE, 2, false,
                fx.adminId());
        fx.backdateAssignmentEnd(a.applicationId(), OCT_2, LocalTime.of(10, 0));
        sweep.sweepOne(a.applicationId());

        assertThat(fx.credits(a.applicationId())).extracting(CreditRow::status).containsExactly("FORFEITED");
        assertThat(fullyRecoveredAt(uniform)).as("owed again").isNull();
        DeductionView view = deductionService.get(uniform);
        assertThat(view.totalDeducted()).isEqualByComparingTo("0");
        assertThat(view.amountRemaining()).isEqualByComparingTo("10");
        assertThat(view.status()).isEqualTo(DeductionStatus.NOT_RECOVERED);
    }

    // ============================================================================================ the service

    /**
     * Through the service, on a vacancy that runs until a month from now: the worker, company and vacancy come from
     * the assignment, the start defaults to today, a start in the past is refused field by field, and the list finds
     * the deduction by its vacancy.
     */
    @Test
    void theServiceMakesTheDeductionOnTheAssignment_checksTheDates_andTheListFindsItByVacancy() {
        LocalDate today = LocalDate.now(IST);
        UUID worker = fx.newWorker();
        Assignment a = daily(worker, OCT_1, today.plusDays(30));
        UUID type = typeWithoutApproval();

        DeductionView made = deductionService.create(new CreateDeductionCommand(a.applicationId(), type,
                new BigDecimal("800.00"), false, null, null, fx.adminId(), "Advance of 20 Dec"));

        assertThat(made.workerId()).isEqualTo(worker);
        assertThat(made.companyId()).isEqualTo(a.companyId());
        assertThat(made.vacancyId()).isEqualTo(a.vacancyId());
        assertThat(made.vacancyCode()).isNotBlank();
        assertThat(made.deductFrom()).isEqualTo(today);
        assertThat(made.status()).isEqualTo(DeductionStatus.ACTIVE);
        assertThat(made.amountRemaining()).isEqualByComparingTo("800");

        assertThatThrownBy(() -> deductionService.preview(new CreateDeductionCommand(a.applicationId(), type,
                new BigDecimal("50.00"), true, today.minusDays(1), today.plusDays(40), fx.adminId(), null)))
                .isInstanceOf(BusinessRuleException.class)
                .satisfies(e -> assertThat(((BusinessRuleException) e).getFieldErrors())
                        .extracting(ApiError.FieldError::field).containsExactly("deductFrom", "deductUntil"));

        assertThat(deductionService.list(new DeductionSearchCriteria(null, null, null, a.vacancyId(), null, null,
                null, null), PageRequest.of(0, 20)).content()).extracting(DeductionView::id)
                .containsExactly(made.id());
        assertThat(deductionService.list(new DeductionSearchCriteria(null, null, null, UUID.randomUUID(), null,
                null, null, null), PageRequest.of(0, 20)).content()).isEmpty();
    }
}
