package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.ExitMarker;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.LUNCH_MINUTES;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The release of Salary pay at the worker's exit on the real database (payroll redesign step 1i, plan §18 AJ-21, AR-10,
 * AR-11): {@link PayrollCreditIngestionService#releaseAtExit}, as attendance's exit listener (the assignment ended:
 * every day) and the payroll walk (the vacancy's end date has passed: the days up to it) call it.
 *
 * <ul>
 *   <li>The assignment's PENDING credits are released in one go, in whatever payroll months they are paid in (RELEASED,
 *       release kind EXIT, stamped now), and stay in those months; the exit is recorded in its marker.</li>
 *   <li>A credit written later for a day the exit covers (a forgotten check-out approved after the worker left) starts
 *       RELEASED at the exit, never PENDING; a day after a vacancy end date stays PENDING until a later release.</li>
 *   <li>The marker only widens: a narrower end date changes nothing, a later one releases the days up to it, and the
 *       assignment's end releases everything. A call the marker already covers changes nothing and returns 0, so the
 *       listener, an outbox retry and the walk may all call it.</li>
 *   <li>An unpaid trial's HELD credits released after the exit start by the same rule: RELEASED at the exit.</li>
 * </ul>
 *
 * <p><b>How.</b> The data comes from {@link CreditTestFixture} (a Salary vacancy of 1 Oct to 30 Nov 2026, both months
 * fully past). Days are handed to payroll with {@link PayrollCreditIngestionService#ingestDay} and the exit with
 * {@code releaseAtExit}, directly: the attendance rows are inserted with SQL and no assignment is ended through a
 * service, so no event is published and nothing runs in the background (the walk isn't called either: here the test is
 * the only caller). The tests commit, and {@link CreditTestFixture#cleanUp()} deletes every row a test made, the exit
 * markers included.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ExitReleaseCreditIntegrationTest {

    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    /** A Thursday. */
    private static final LocalDate OCT_29 = LocalDate.of(2026, 10, 29);
    /** A Friday. */
    private static final LocalDate OCT_30 = LocalDate.of(2026, 10, 30);
    /** A Monday. */
    private static final LocalDate NOV_2 = LocalDate.of(2026, 11, 2);
    /** A Tuesday. */
    private static final LocalDate NOV_3 = LocalDate.of(2026, 11, 3);
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    private static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);
    /** A monthly salary well above the test minimum wage. */
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollMonthCloseService monthCloses;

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

    /**
     * The assignment ends with 30 Oct and 2 Nov still PENDING in two payroll months: both are released at the exit, in
     * their own months, and the marker says ENDED. Repeats change nothing. 3 Nov, credited afterwards, starts RELEASED
     * at the exit; November's release later finds nothing left to release.
     */
    @Test
    void pendingPayInTwoMonthsIsReleasedAtTheExit_andALaterCreditForTheAssignmentStartsReleased() {
        Company company = fx.newCompany();
        Assignment a = salaryAssignment(company);
        assertThat(creditWorkedDay(a, OCT_30).status()).isEqualTo("PENDING");
        assertThat(creditWorkedDay(a, NOV_2).status()).isEqualTo("PENDING");
        assertThat(fx.exitMarker(a.applicationId())).as("no exit yet").isEmpty();

        assertThat(ingestion.releaseAtExit(a.applicationId(), null)).as("30 Oct and 2 Nov").isEqualTo(2);

        assertThat(fx.credits(a.applicationId())).hasSize(2).allSatisfy(c -> {
            assertThat(c.status()).isEqualTo("RELEASED");
            assertThat(c.releaseKind()).isEqualTo("EXIT");
            assertThat(c.releasedAt()).isNotNull();
        });
        assertThat(fx.credits(a.applicationId())).extracting(CreditRow::payrollMonth)
                .as("released where they are paid").containsExactly(OCT_1, NOV_1);
        assertThat(fx.exitMarker(a.applicationId())).contains(new ExitMarker("ENDED", null));

        assertThat(ingestion.releaseAtExit(a.applicationId(), null)).as("a repeat (an outbox retry)").isZero();
        assertThat(ingestion.releaseAtExit(a.applicationId(), NOV_30)).as("the walk, after the end").isZero();
        assertThat(fx.exitMarker(a.applicationId())).as("ENDED stays ENDED").contains(new ExitMarker("ENDED", null));

        CreditRow late = creditWorkedDay(a, NOV_3);
        assertThat(late.status()).as("a day credited after the exit isn't left Pending").isEqualTo("RELEASED");
        assertThat(late.releaseKind()).isEqualTo("EXIT");
        assertThat(late.payrollMonth()).isEqualTo(NOV_1);

        assertThat(monthCloses.closeEarnings(company.id(), NOVEMBER, null).creditsReleased())
                .as("November's release finds nothing Pending").isZero();
        assertThat(fx.credits(a.applicationId())).extracting(CreditRow::releaseKind).containsOnly("EXIT");
    }

    /**
     * The vacancy's end date (31 Oct) has passed while the assignment runs on: the days up to it are released, the day
     * after it waits. A narrower date changes nothing; a late credit for a covered day starts RELEASED, one after the
     * date PENDING. A later end date (30 Nov) widens the marker and releases the rest; the assignment's end then widens
     * it to ENDED with nothing left to release.
     */
    @Test
    void anEndDateReleaseCoversOnlyTheDaysUpToIt_andTheMarkerWidensButNeverNarrows() {
        Assignment a = salaryAssignment(fx.company());
        creditWorkedDay(a, OCT_30);
        creditWorkedDay(a, OCT_31);
        creditWorkedDay(a, NOV_2);

        assertThat(ingestion.releaseAtExit(a.applicationId(), OCT_31)).as("30 and 31 Oct").isEqualTo(2);

        assertThat(creditOn(a, OCT_30).releaseKind()).isEqualTo("EXIT");
        assertThat(creditOn(a, OCT_31).releaseKind()).isEqualTo("EXIT");
        assertThat(creditOn(a, NOV_2).status()).as("after the end date").isEqualTo("PENDING");
        assertThat(fx.exitMarker(a.applicationId())).contains(new ExitMarker("VACANCY_END_DATE", OCT_31));

        assertThat(ingestion.releaseAtExit(a.applicationId(), OCT_30)).as("a narrower date").isZero();
        assertThat(fx.exitMarker(a.applicationId())).as("never narrowed")
                .contains(new ExitMarker("VACANCY_END_DATE", OCT_31));
        assertThat(creditOn(a, NOV_2).status()).isEqualTo("PENDING");

        CreditRow covered = creditWorkedDay(a, OCT_29);
        assertThat(covered.status()).as("a late day up to the end date").isEqualTo("RELEASED");
        assertThat(covered.releaseKind()).isEqualTo("EXIT");
        assertThat(creditWorkedDay(a, NOV_3).status()).as("a day after it").isEqualTo("PENDING");

        assertThat(ingestion.releaseAtExit(a.applicationId(), NOV_30)).as("2 and 3 Nov").isEqualTo(2);
        assertThat(fx.exitMarker(a.applicationId())).contains(new ExitMarker("VACANCY_END_DATE", NOV_30));
        assertThat(fx.credits(a.applicationId())).hasSize(5).allSatisfy(c -> {
            assertThat(c.status()).isEqualTo("RELEASED");
            assertThat(c.releaseKind()).isEqualTo("EXIT");
        });

        assertThat(ingestion.releaseAtExit(a.applicationId(), null)).as("nothing left Pending").isZero();
        assertThat(fx.exitMarker(a.applicationId())).as("widened to ENDED").contains(new ExitMarker("ENDED", null));
    }

    /**
     * A 1-day unpaid trial's HELD credit (1 Oct) isn't Pending, so the exit leaves it alone; released afterwards (the
     * trial was passed), it starts by the start rule with the exit already recorded: RELEASED at the exit.
     */
    @Test
    void aHeldCreditReleasedAfterTheExit_startsReleasedAtTheExit() {
        Assignment a = fx.assign(fx.newWorker(), fx.company(), VacancyType.SALARY, MONTHLY_SALARY, OCT_1, NOV_30,
                false, 1, null, false);
        UUID attendanceId = fx.present(a, OCT_1, SHIFT_START, SHIFT_END, null);
        PayrollIngestionRequest.Day day = fx.workedDay(a, OCT_1, attendanceId, SHIFT_START, SHIFT_END).day();
        assertThat(ingestion.ingestDay(request(a, new PayrollIngestionRequest.Trial(true, false, false), day)))
                .isEqualTo(1);
        assertThat(creditOn(a, OCT_1).status()).isEqualTo("HELD");

        assertThat(ingestion.releaseAtExit(a.applicationId(), null)).as("a HELD credit isn't Pending").isZero();
        assertThat(creditOn(a, OCT_1).status()).isEqualTo("HELD");

        ingestion.releaseHeldCredits(a.applicationId());

        CreditRow released = creditOn(a, OCT_1);
        assertThat(released.status()).isEqualTo("RELEASED");
        assertThat(released.releaseKind()).isEqualTo("EXIT");
        assertThat(released.payrollMonth()).isEqualTo(OCT_1);
    }

    // ============================================================================================= helpers

    /** A Salary vacancy of 1 Oct to 30 Nov 2026 with a new worker assigned, no trial. */
    private Assignment salaryAssignment(Company company) {
        return fx.assign(fx.newWorker(), company, VacancyType.SALARY, MONTHLY_SALARY, OCT_1, NOV_30, false, null,
                null, false);
    }

    /**
     * A full 09:00-18:00 day on {@code date}, handed to payroll the way attendance hands over a day that became final;
     * returns the day's one SALARY_DAY credit.
     */
    private CreditRow creditWorkedDay(Assignment a, LocalDate date) {
        UUID attendanceId = fx.present(a, date, SHIFT_START, SHIFT_END, null);
        assertThat(ingestion.ingestDay(fx.workedDay(a, date, attendanceId, SHIFT_START, SHIFT_END)))
                .as("credits made for %s", date).isEqualTo(1);
        return creditOn(a, date);
    }

    /** What attendance sends for one day of the assignment (no overtime: these vacancies don't allow it). */
    private static PayrollIngestionRequest request(Assignment a, PayrollIngestionRequest.Trial trial,
                                                   PayrollIngestionRequest.Day day) {
        return new PayrollIngestionRequest(a.applicationId(), a.vacancyId(), a.workerId(), a.companyId(),
                a.designationId(), a.companyAddressId(), a.payType(), a.payRate(),
                new PayrollIngestionRequest.Shift(SHIFT_START, SHIFT_END, LUNCH_MINUTES, false), false, trial, day);
    }

    /** The assignment's one credit on {@code date}, read back from the database. */
    private CreditRow creditOn(Assignment a, LocalDate date) {
        List<CreditRow> found = fx.credits(a.applicationId()).stream().filter(c -> c.date().equals(date)).toList();
        assertThat(found).as("one credit on %s", date).hasSize(1);
        return found.get(0);
    }
}
