package in.anytimework.atwbackend.attendance.domain;

import in.anytimework.atwbackend.company.application.CompanyAddressInput;
import in.anytimework.atwbackend.company.application.CompanyService;
import in.anytimework.atwbackend.company.application.CompanyView;
import in.anytimework.atwbackend.company.application.CreateCompanyCommand;
import in.anytimework.atwbackend.company.domain.CompanyAddressType;
import in.anytimework.atwbackend.company.domain.CompanyStatus;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateDesignationRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateIndustryRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateSkillCategoryRequest;
import in.anytimework.atwbackend.masterdata.application.DesignationService;
import in.anytimework.atwbackend.masterdata.application.IndustryService;
import in.anytimework.atwbackend.masterdata.application.SkillCategoryService;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRate;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRateRepository;
import in.anytimework.atwbackend.vacancy.application.CreateVacancyCommand;
import in.anytimework.atwbackend.vacancy.application.VacancyApplicationService;
import in.anytimework.atwbackend.vacancy.application.VacancyService;
import in.anytimework.atwbackend.vacancy.application.VacancyView;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.worker.api.admin.dto.CreateWorkerRequest;
import in.anytimework.atwbackend.worker.api.admin.dto.WorkerResponse;
import in.anytimework.atwbackend.worker.application.WorkerService;
import in.anytimework.atwbackend.worker.domain.Gender;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The settled mark's repository against the real database (payroll redesign step 1h-3, plan §18 AP-5): one
 * {@code attendance_pay_progress} row per assignment says up to which day its pay is settled. The payroll walk moves it
 * forward ({@link AttendancePayProgressRepository#advance}, an upsert that creates the mark the first time and never
 * moves it back) and a manual entry on or before it moves it back ({@link AttendancePayProgressRepository#moveBack},
 * which never moves it forward and does nothing without a mark). Both are single SQL statements, so the tests check
 * what the statements do: the rows they write (a no-op leaves the row's version as it was), that they join a caller's
 * transaction, and that two walks finishing at once keep the later date. That the mark goes with its assignment
 * (ON DELETE CASCADE) is the V79 schema test's to check.
 *
 * <p>Each test makes its own assignment through the real services (its own company, worker and Salary vacancy, the
 * dates moved to October 2026 with plain SQL, as {@code CreditTestFixture} does), commits, and deletes what it made
 * afterwards. Nothing here records attendance, so no day-credit publication is involved.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttendancePayProgressRepositoryIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(AttendancePayProgressRepositoryIntegrationTest.class);

    private static final LocalDate OCT_1 = LocalDate.of(2026, 10, 1);
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate OCT_10 = LocalDate.of(2026, 10, 10);
    private static final LocalDate OCT_12 = LocalDate.of(2026, 10, 12);
    private static final LocalDate OCT_15 = LocalDate.of(2026, 10, 15);
    private static final LocalDate OCT_20 = LocalDate.of(2026, 10, 20);
    private static final LocalDate OCT_25 = LocalDate.of(2026, 10, 25);
    private static final LocalDate OCT_31 = LocalDate.of(2026, 10, 31);
    /** How many times the race of two advances is run, each from no mark. */
    private static final int RACE_ROUNDS = 5;

    @Autowired
    private AttendancePayProgressRepository payProgress;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private Clock clock;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private IndustryService industryService;
    @Autowired
    private SkillCategoryService skillCategoryService;
    @Autowired
    private DesignationService designationService;
    @Autowired
    private MinimumWageRateRepository minimumWageRateRepository;
    @Autowired
    private GeographyLookupService geography;
    @Autowired
    private CompanyService companyService;
    @Autowired
    private WorkerService workerService;
    @Autowired
    private VacancyService vacancyService;
    @Autowired
    private VacancyApplicationService applications;

    private UUID adminId;
    private UUID industryId;
    private UUID skillCategoryId;
    private UUID designationId;
    private UUID stateId;
    private UUID cityId;

    /** What the current test created; {@link #deleteTheTestsOwnRows()} deletes it and forgets it. */
    private final List<UUID> companyIds = new ArrayList<>();
    private final List<UUID> workerIds = new ArrayList<>();
    private final List<UUID> vacancyIds = new ArrayList<>();

    // ================================================================================================ lifecycle

    @BeforeAll
    void createMasterData() {
        adminId = adminUsers.save(new AdminUser("pay-progress-it-" + unique(),
                "pay-progress-it-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Pay Progress IT Actor", null, true, false)).getId();
        industryId = industryService.create(new CreateIndustryRequest("Pay Progress IT Industry " + unique())).id();
        skillCategoryId = skillCategoryService.create(new CreateSkillCategoryRequest("Pay Progress IT Category "
                + unique())).id();
        designationId = designationService.create(new CreateDesignationRequest("Pay Progress IT Designation "
                + unique(), Set.of(industryId), industryId, skillCategoryId)).id();
        var state = geography.listStates().stream()
                .filter(s -> !geography.listCities(s.id()).isEmpty())
                .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
        stateId = state.id();
        cityId = geography.listCities(stateId).get(0).id();
        minimumWageRateRepository.saveAndFlush(new MinimumWageRate(stateId, skillCategoryId,
                new BigDecimal("300.00"), LocalDate.of(2020, 1, 1)));
    }

    /** Deletes what the current test created, children first: the marks, then the assignments and their vacancies. */
    @AfterEach
    void deleteTheTestsOwnRows() {
        try {
            for (UUID vacancyId : vacancyIds) {
                jdbc.update("DELETE FROM attendance_pay_progress WHERE vacancy_application_id IN "
                        + "(SELECT id FROM vacancy_application WHERE vacancy_id = ?)", vacancyId);
                jdbc.update("DELETE FROM vacancy_application WHERE vacancy_id = ?", vacancyId);
                jdbc.update("DELETE FROM vacancy_pay_component_value WHERE vacancy_pay_structure_id IN "
                        + "(SELECT id FROM vacancy_pay_structure WHERE vacancy_id = ?)", vacancyId);
                jdbc.update("DELETE FROM vacancy_pay_structure WHERE vacancy_id = ?", vacancyId);
                jdbc.update("DELETE FROM vacancy WHERE id = ?", vacancyId);
            }
            for (UUID workerId : workerIds) {
                bestEffort("DELETE FROM worker WHERE id = ?", workerId);
            }
            for (UUID companyId : companyIds) {
                bestEffort("DELETE FROM attendance_setting WHERE company_id = ?", companyId);
                bestEffort("DELETE FROM payroll_change_notice_recipient WHERE company_id = ?", companyId);
                bestEffort("DELETE FROM company WHERE id = ?", companyId);
            }
        } finally {
            companyIds.clear();
            workerIds.clear();
            vacancyIds.clear();
        }
    }

    @AfterAll
    void deleteMasterData() {
        if (skillCategoryId != null) {
            bestEffort("DELETE FROM minimum_wage_rate WHERE skill_category_id = ?", skillCategoryId);
        }
        if (designationId != null) {
            bestEffort("DELETE FROM designation WHERE id = ?", designationId);
        }
        if (skillCategoryId != null) {
            bestEffort("DELETE FROM skill_category WHERE id = ?", skillCategoryId);
        }
        if (industryId != null) {
            bestEffort("DELETE FROM industry WHERE id = ?", industryId);
        }
        if (adminId != null) {
            bestEffort("DELETE FROM admin_user WHERE id = ?", adminId);
        }
    }

    // ================================================================================================== advance

    /** The first advance creates the assignment's mark: one row at the date given, version 0. */
    @Test
    void advanceCreatesTheFirstMark() {
        UUID assignment = anAssignment();
        assertThat(payProgress.findSettledThrough(assignment)).as("no mark yet").isEmpty();

        assertThat(payProgress.advance(assignment, OCT_10)).as("rows written").isEqualTo(1);

        assertThat(payProgress.findSettledThrough(assignment)).hasValue(OCT_10);
        assertThat(marks(assignment)).containsExactly(new Mark(OCT_10, 0));
    }

    /** advance moves the mark only forward: an earlier date or the same one leaves the row untouched (no write). */
    @Test
    void advanceMovesTheMarkOnlyForward() {
        UUID assignment = anAssignment();
        payProgress.advance(assignment, OCT_10);

        assertThat(payProgress.advance(assignment, OCT_5)).as("an earlier date").isZero();
        assertThat(payProgress.advance(assignment, OCT_10)).as("the same date").isZero();
        assertThat(marks(assignment)).as("not even rewritten").containsExactly(new Mark(OCT_10, 0));

        assertThat(payProgress.advance(assignment, OCT_20)).as("a later date").isEqualTo(1);

        assertThat(payProgress.findSettledThrough(assignment)).hasValue(OCT_20);
        assertThat(marks(assignment)).as("still one row, moved").containsExactly(new Mark(OCT_20, 1));
    }

    // ================================================================================================= moveBack

    /**
     * moveBack moves the mark only backward: a later date or the same one leaves the row untouched; an earlier one
     * moves it back (a manual entry on a settled day). The walk then moves it forward again from there.
     */
    @Test
    void moveBackMovesTheMarkOnlyBackward() {
        UUID assignment = anAssignment();
        payProgress.advance(assignment, OCT_20);

        assertThat(payProgress.moveBack(assignment, OCT_25)).as("a later date").isZero();
        assertThat(payProgress.moveBack(assignment, OCT_20)).as("the same date").isZero();
        assertThat(marks(assignment)).as("not even rewritten").containsExactly(new Mark(OCT_20, 0));

        assertThat(payProgress.moveBack(assignment, OCT_12)).as("an earlier date").isEqualTo(1);

        assertThat(payProgress.findSettledThrough(assignment)).hasValue(OCT_12);
        assertThat(marks(assignment)).containsExactly(new Mark(OCT_12, 1));
        assertThat(payProgress.advance(assignment, OCT_15)).as("forward again").isEqualTo(1);
        assertThat(marks(assignment)).containsExactly(new Mark(OCT_15, 2));
    }

    /** moveBack without a mark does nothing and creates none (the walk and the close-out start at day 1 then). */
    @Test
    void moveBackWithoutAMarkDoesNothing() {
        UUID assignment = anAssignment();

        assertThat(payProgress.moveBack(assignment, OCT_10)).isZero();

        assertThat(payProgress.findSettledThrough(assignment)).isEmpty();
        assertThat(marks(assignment)).isEmpty();
    }

    // =========================================================================== scope, transactions, the race

    /** Each assignment has its own mark: moving one never touches another's. */
    @Test
    void eachAssignmentHasItsOwnMark() {
        UUID first = anAssignment();
        UUID second = anAssignment();
        payProgress.advance(first, OCT_10);
        payProgress.advance(second, OCT_5);

        payProgress.moveBack(first, OCT_1);
        payProgress.advance(second, OCT_31);

        assertThat(payProgress.findSettledThrough(first)).hasValue(OCT_1);
        assertThat(payProgress.findSettledThrough(second)).hasValue(OCT_31);
    }

    /**
     * Both join the caller's transaction (a manual entry moves the mark back inside its own): what they did is seen
     * inside it, and nothing of it is left when it rolls back.
     */
    @Test
    void advanceAndMoveBackJoinTheCallersTransaction() {
        UUID assignment = anAssignment();
        TransactionTemplate rolledBack = new TransactionTemplate(transactionManager);

        rolledBack.executeWithoutResult(status -> {
            status.setRollbackOnly();
            assertThat(payProgress.advance(assignment, OCT_20)).isEqualTo(1);
            assertThat(payProgress.moveBack(assignment, OCT_10)).isEqualTo(1);
            assertThat(payProgress.findSettledThrough(assignment)).as("inside the transaction").hasValue(OCT_10);
        });

        assertThat(payProgress.findSettledThrough(assignment)).as("rolled back with it").isEmpty();
        assertThat(marks(assignment)).isEmpty();
    }

    /**
     * Two walks finishing at once: two advances of an assignment with no mark start at the same moment, a few times
     * over (the mark deleted before each round). The upsert never fails on the one-mark-per-assignment constraint,
     * there is one mark, and it holds the later date whichever committed first - the later date always lands (it either
     * creates the mark or moves it forward), the earlier one only when it came first.
     */
    @Test
    void twoAdvancesAtOnceKeepTheLaterDate() throws Exception {
        UUID assignment = anAssignment();
        for (int round = 1; round <= RACE_ROUNDS; round++) {
            jdbc.update("DELETE FROM attendance_pay_progress WHERE vacancy_application_id = ?", assignment);

            List<Attempt<Integer>> attempts = race(() -> payProgress.advance(assignment, OCT_20),
                    () -> payProgress.advance(assignment, OCT_10));

            assertThat(attempts).as("round %d: no thread failed", round)
                    .allSatisfy(attempt -> assertThat(attempt.failure()).isNull());
            assertThat(attempts.get(0).result()).as("round %d: the later date", round).isEqualTo(1);
            assertThat(attempts.get(1).result()).as("round %d: the earlier date", round).isIn(0, 1);
            assertThat(marks(assignment)).as("round %d: one mark, at the later date", round)
                    .extracting(Mark::settledThrough).containsExactly(OCT_20);
        }
    }

    // ================================================================================================= fixture

    /**
     * A new worker assigned to a new 20,000 a month Salary vacancy of a new company (09:00-18:00, Sunday off), created
     * and published through the services, then moved to October 2026 with plain SQL. Returns the assignment
     * ({@code vacancy_application}) id.
     */
    private UUID anAssignment() {
        CompanyView company = companyService.create(new CreateCompanyCommand("Pay Progress IT Co " + unique(),
                industryId, null, null, List.of(new CompanyAddressInput(CompanyAddressType.REGISTERED_OFFICE, true,
                "1 Pay Progress IT Street", null, stateId, cityId, "302001")), "Owner " + unique(),
                "owner-" + unique() + "@example.com", null));
        companyIds.add(company.id());
        companyService.updateStatus(company.id(), CompanyStatus.ACTIVE, "Pay progress integration test company");

        WorkerResponse worker = workerService.create(new CreateWorkerRequest("Pay Progress IT", null,
                "Worker " + unique(), null, Gender.MALE, LocalDate.of(1990, 5, 15), uniqueMobile(), null, null, null,
                Set.of(designationId), designationId, Set.of(), null));
        workerIds.add(worker.id());
        workerService.activateAfterKycVerified(worker.id());

        LocalDate today = LocalDate.now(clock);
        UUID addressId = company.addresses().get(0).id();
        VacancyView draft = vacancyService.create(new CreateVacancyCommand(company.id(), addressId, designationId,
                VacancyType.SALARY, 1, new BigDecimal("20000.00"), today.plusDays(7), today.plusDays(37),
                LocalTime.of(9, 0), LocalTime.of(18, 0), 60, false, false, List.of(DayOfWeek.SUNDAY.name()), false,
                List.of(), false, null, null, false, false, null));
        vacancyIds.add(draft.id());
        vacancyService.publish(draft.id());
        UUID assignment = applications.directAssign(draft.id(), worker.id(), adminId).id();

        jdbc.update("UPDATE vacancy SET start_date = ?, end_date = ? WHERE id = ?", OCT_1, OCT_31, draft.id());
        jdbc.update("UPDATE vacancy_pay_structure SET effective_from = ? WHERE vacancy_id = ?", OCT_1, draft.id());
        jdbc.update("UPDATE vacancy_application SET responded_at = ? WHERE id = ?",
                OCT_1.atStartOfDay(clock.getZone()).toOffsetDateTime(), assignment);
        return assignment;
    }

    /** One {@code attendance_pay_progress} row: the date and its version (each write adds one). */
    private record Mark(LocalDate settledThrough, long version) {
    }

    /** The assignment's marks, read with plain SQL (none, or one: the table allows one per assignment). */
    private List<Mark> marks(UUID assignment) {
        return jdbc.query("SELECT settled_through, version FROM attendance_pay_progress "
                        + "WHERE vacancy_application_id = ?",
                (rs, rowNum) -> new Mark(rs.getObject("settled_through", LocalDate.class), rs.getLong("version")),
                assignment);
    }

    // ================================================================================================ the race

    /** What one thread got: its answer, or the exception it ended with. */
    private record Attempt<T>(T result, Throwable failure) {
    }

    /**
     * Runs both actions at the same moment, each in its own thread with no surrounding transaction (both wait on one
     * latch, then start together), and returns what each got, in the order given. Copied from
     * {@code PayrollCreditConcurrencyIntegrationTest}.
     */
    private static <T> List<Attempt<T>> race(Supplier<T> first, Supplier<T> second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Supplier<T> action : List.of(first, second)) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return action.get();
                }));
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).as("both threads ready").isTrue();
            go.countDown();
            List<Attempt<T>> attempts = new ArrayList<>();
            for (Future<T> future : futures) {
                try {
                    attempts.add(new Attempt<>(future.get(180, TimeUnit.SECONDS), null));
                } catch (ExecutionException e) {
                    attempts.add(new Attempt<>(null, e.getCause()));
                }
            }
            return attempts;
        } finally {
            pool.shutdownNow();
        }
    }

    // ================================================================================================= helpers

    private void bestEffort(String sql, UUID id) {
        try {
            jdbc.update(sql, id);
        } catch (RuntimeException e) {
            log.warn("Test clean-up left a row behind ({} with {}): {}", sql, id, e.getMessage());
        }
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String uniqueMobile() {
        return "9" + String.format("%09d", ThreadLocalRandom.current().nextInt(1_000_000_000));
    }
}
