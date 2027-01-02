package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.CreditPublications;
import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor.AssignmentPayContext;
import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor.DayCredit;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult.WaitingReason;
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
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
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
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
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
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The credited-day lock under real concurrency (payroll redesign step 1h-3, plan §18 AP-6), against the shared local
 * {@code atw_test} database. Any credit locks its day: a manual entry for a credited day is refused with 422
 * {@value DayCreditedException#DAY_CREDITED}, and a request about the day can't be decided any more. What makes that
 * true when two things happen at once is the lock order every writer keeps: the assignment's day lock (an advisory
 * lock, so it also covers a day with no attendance row yet), then the day's row, then payroll's locks.
 *
 * <ul>
 *   <li>A manual entry for a row-less Salary Sunday racing the paid day off for that Sunday
 *       ({@code AttendanceDayCreditor.creditPaidDayOff}; Salary pays every employed day, AP-3): both take the day lock
 *       first, so one waits for the other. Either the paid day off came first and the entry is refused with the
 *       paid-day-off message, or the entry came first and the creditor finds its row, still waiting for its checker,
 *       and credits nothing. Never both a saved entry and a row-less paid day off. Two sequential tests pin each
 *       order.</li>
 *   <li>An approval of a day-holding request (the manual entry) racing the crediting of that day
 *       ({@code AttendanceDayCreditor.creditDay}): both lock the row first, so the day is credited exactly once, by the
 *       creditor or, after the approval, by the day-credit listener (AP-4).</li>
 *   <li>Two creditings of one final day at once: one credit set.</li>
 * </ul>
 *
 * <p>Like the payroll credit integration tests ({@code CreditTestFixture}), each test makes its data through the real
 * services and then moves it to October 2026 with plain SQL: its own company, worker and 20,000 a month Salary vacancy
 * (09:00-18:00, unpaid one-hour lunch, Sunday off, no overtime, no trial) with the worker assigned from 1 October. Two
 * super-admins are shared by the class: the maker, who enters attendance, and the checker, who decides it - with the
 * checker there the maker's entries always wait for a decision. The tests commit (they are not
 * {@code @Transactional}: two threads can't share one test transaction, and the creditor opens its own transactions),
 * call the creditor outside any transaction, as the payroll walk does, and delete their own rows afterwards, after the
 * day-credit listener has attempted every publication about their assignments.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CreditedDayLockConcurrencyIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CreditedDayLockConcurrencyIntegrationTest.class);

    /** October 2026, long over whenever the suite runs: every shift has ended and the month has too. */
    private static final LocalDate OCT_1 = LocalDate.of(2026, 10, 1);
    private static final LocalDate OCT_31 = LocalDate.of(2026, 10, 31);
    /** October 2026's Sundays: the vacancy's week-off, paid days off for Salary. */
    private static final List<LocalDate> SUNDAYS = List.of(LocalDate.of(2026, 10, 4), LocalDate.of(2026, 10, 11),
            LocalDate.of(2026, 10, 18), LocalDate.of(2026, 10, 25));
    /** Monday to Wednesday of the first full week: working days. */
    private static final List<LocalDate> WORKING_DAYS = List.of(LocalDate.of(2026, 10, 5), LocalDate.of(2026, 10, 6),
            LocalDate.of(2026, 10, 7));
    private static final LocalTime SHIFT_START = LocalTime.of(9, 0);
    private static final LocalTime SHIFT_END = LocalTime.of(18, 0);
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");
    /** The minimum daily wage of the class's skill category: far below 20,000 / 31 a day, so no top-up. */
    private static final BigDecimal MIN_DAILY_WAGE = new BigDecimal("300.00");
    /** How attendance messages write a date ({@code AttendanceService.DATE}). */
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    /** {@code CreditedDayLock.LockedEdit.ENTRY_PAID_DAY_OFF}'s refusal, copied word for word (AP-6). */
    private static final String PAID_DAY_OFF_REFUSAL = "The week-off of %s is already credited to payroll as a paid "
            + "day off, so attendance can't be entered for it. To record work on it, send a correction request for the "
            + "day.";

    @Autowired
    private AttendanceDayCreditor creditor;
    @Autowired
    private ManualAttendanceService manualAttendance;
    @Autowired
    private AttendanceApprovalService approvals;
    @Autowired
    private VacancyAssignmentLookupService assignmentLookup;
    @Autowired
    private JdbcTemplate jdbc;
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

    /** The admin who enters attendance. */
    private UUID makerId;
    /** The admin who decides the maker's entries: with them there, every entry of the maker waits for a decision. */
    private UUID checkerId;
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
        makerId = newSuperAdmin("Day Lock IT Maker");
        checkerId = newSuperAdmin("Day Lock IT Checker");
        industryId = industryService.create(new CreateIndustryRequest("Day Lock IT Industry " + unique())).id();
        skillCategoryId = skillCategoryService.create(new CreateSkillCategoryRequest("Day Lock IT Category "
                + unique())).id();
        designationId = designationService.create(new CreateDesignationRequest("Day Lock IT Designation " + unique(),
                Set.of(industryId), industryId, skillCategoryId)).id();
        var state = geography.listStates().stream()
                .filter(s -> !geography.listCities(s.id()).isEmpty())
                .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
        stateId = state.id();
        cityId = geography.listCities(stateId).get(0).id();
        minimumWageRateRepository.saveAndFlush(new MinimumWageRate(stateId, skillCategoryId, MIN_DAILY_WAGE,
                LocalDate.of(2020, 1, 1)));
    }

    /**
     * Deletes what the current test created, children first. First it waits until the day-credit listener has
     * attempted every credit publication about the test's assignments (an approval publishes one, AP-4), so the
     * listener never works on rows being deleted, and deletes those publications. Then the workers' credits (with their
     * lines), anomalies, running totals and eligibility decisions; the companies' month closes; the attendance rows
     * (their decisions go with them) and settled marks; the assignments, pay terms and vacancies. Workers and companies
     * that can't be deleted are only logged: they are inert. When the wait times out nothing is deleted: the test fails
     * there, and the listener may still be working on its rows.
     */
    @AfterEach
    void deleteTheTestsOwnRows() {
        try {
            List<UUID> assignmentIds = new ArrayList<>();
            for (UUID vacancyId : vacancyIds) {
                assignmentIds.addAll(jdbc.queryForList("SELECT id FROM vacancy_application WHERE vacancy_id = ?",
                        UUID.class, vacancyId));
            }
            CreditPublications.awaitAttempted(jdbc, assignmentIds);
            for (UUID assignmentId : assignmentIds) {
                jdbc.update("DELETE FROM event_publication WHERE listener_id = ? AND serialized_event LIKE ?",
                        CreditPublications.LISTENER_ID, "%" + assignmentId + "%");
            }
            for (UUID workerId : workerIds) {
                String credits = "(SELECT id FROM payroll_credit WHERE worker_id = ?)";
                jdbc.update("DELETE FROM payroll_credit_earning WHERE payroll_credit_id IN " + credits, workerId);
                jdbc.update("DELETE FROM payroll_credit_statutory WHERE payroll_credit_id IN " + credits, workerId);
                jdbc.update("DELETE FROM payroll_credit_deduction WHERE payroll_credit_id IN " + credits, workerId);
                jdbc.update("DELETE FROM payroll_anomaly WHERE worker_id = ?", workerId);
                // Frozen months (step 2c, V98; their rows go with them) point at the credits and the close rows.
                jdbc.update("DELETE FROM payroll_worker_month WHERE worker_id = ?", workerId);
                jdbc.update("DELETE FROM payroll_credit WHERE worker_id = ?", workerId);
                jdbc.update("DELETE FROM payroll_running_total WHERE worker_id = ?", workerId);
                jdbc.update("DELETE FROM statutory_eligibility WHERE worker_id = ?", workerId);
                jdbc.update("DELETE FROM worker_el_balance WHERE worker_id = ?", workerId);
            }
            for (UUID companyId : companyIds) {
                jdbc.update("DELETE FROM payroll_worker_month WHERE company_id = ?", companyId);
                jdbc.update("DELETE FROM payroll_month_close WHERE company_id = ?", companyId);
            }
            for (UUID assignmentId : assignmentIds) {
                jdbc.update("DELETE FROM attendance WHERE vacancy_application_id = ?", assignmentId);
                jdbc.update("DELETE FROM attendance_pay_progress WHERE vacancy_application_id = ?", assignmentId);
            }
            for (UUID vacancyId : vacancyIds) {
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
        for (UUID adminId : new UUID[]{makerId, checkerId}) {
            if (adminId != null) {
                bestEffort("DELETE FROM admin_user WHERE id = ?", adminId);
            }
        }
    }

    // ========================================================================= the paid day off and the entry

    /**
     * The paid day off first: a row-less Sunday of a Salary assignment is credited as a paid day off, and a manual
     * entry for it afterwards is refused with 422 DAY_CREDITED and the paid-day-off message (AP-6). Nothing is saved.
     */
    @Test
    void aManualEntryForASundayAlreadyPaidAsADayOffIsRefused() {
        UUID assignment = aSalaryAssignmentForOctober();
        AssignmentPayContext ctx = contextOf(assignment);
        LocalDate sunday = SUNDAYS.getFirst();

        DayCredit paidDayOff = creditor.creditPaidDayOff(sunday, ctx);

        assertThat(paidDayOff.creditsCreated()).as("the paid day off").isEqualTo(1);
        assertThat(paidDayOff.settled()).isTrue();
        Throwable refusal = catchThrowable(() -> enterFullDay(assignment, sunday));
        assertRefusedAsPaidDayOff(refusal, sunday);
        assertThat(attendanceOn(assignment, sunday)).as("no attendance saved").isEmpty();
        assertThat(creditsOn(assignment, sunday)).singleElement().satisfies(credit -> {
            assertThat(credit.type()).isEqualTo("SALARY_DAY");
            assertThat(credit.attendanceId()).as("a row-less paid day off").isNull();
            assertThat(credit.status()).as("Salary pay waits Pending (step 1i)").isEqualTo("PENDING");
            assertThat(credit.payrollMonth()).isEqualTo(OCT_1);
        });
    }

    /**
     * The entry first: the creditor finds the Sunday's row, waiting for its checker, and credits nothing yet
     * ({@code APPROVAL_PENDING}) - never a row-less paid day off next to the row. Once the checker approves, the
     * day-credit listener credits the row (AP-4): one SALARY_DAY credit with the row's id. The creditor asked again
     * then makes nothing more.
     */
    @Test
    void aSundayEnteredFirstIsCreditedFromItsRowNeverAsARowlessDayOff() {
        UUID assignment = aSalaryAssignmentForOctober();
        AssignmentPayContext ctx = contextOf(assignment);
        LocalDate sunday = SUNDAYS.getFirst();
        UUID rowId = enterFullDay(assignment, sunday).row().id();

        DayCredit whileWaiting = creditor.creditPaidDayOff(sunday, ctx);

        assertThat(whileWaiting.creditsCreated()).isZero();
        assertThat(whileWaiting.waiting()).isEqualTo(WaitingReason.APPROVAL_PENDING);
        assertThat(creditsOn(assignment, sunday)).as("nothing credited while the entry waits").isEmpty();

        approvals.approve(pendingManualEntry(rowId), checkerId, null, null, null);
        CreditPublications.awaitAttempted(jdbc, assignment);
        assertThat(CreditPublications.failed(jdbc, List.of(assignment))).as("failed credit publications").isZero();
        assertCreditedFromTheRow(assignment, sunday, rowId);

        DayCredit again = creditor.creditPaidDayOff(sunday, ctx);

        assertThat(again.creditsCreated()).as("everything is credited already").isZero();
        assertThat(again.settled()).isTrue();
        assertCreditedFromTheRow(assignment, sunday, rowId);
    }

    /**
     * The race (AP-6): on each Sunday of October an entry for the row-less Sunday and the paid day off for it start at
     * the same moment. Whichever gets the day lock first, the other sees what it did: the entry is refused with the
     * paid-day-off message, or the creditor finds the entry's row waiting and credits nothing. Never both a saved entry
     * and a row-less paid day off, and the creditor never fails.
     */
    @Test
    void aManualEntryRacingThePaidDayOffNeverLeavesBothAnEntryAndARowlessCredit() throws Exception {
        UUID assignment = aSalaryAssignmentForOctober();
        AssignmentPayContext ctx = contextOf(assignment);
        int creditorFirst = 0;
        for (LocalDate sunday : SUNDAYS) {
            Race<AttendanceDetailView, DayCredit> race = race(() -> enterFullDay(assignment, sunday),
                    () -> creditor.creditPaidDayOff(sunday, ctx));

            Attempt<AttendanceDetailView> entry = race.first();
            Attempt<DayCredit> paidDayOff = race.second();
            assertThat(paidDayOff.failure()).as("%s: the creditor never fails", sunday).isNull();
            Optional<UUID> row = attendanceOn(assignment, sunday);
            List<CreditRow> credits = creditsOn(assignment, sunday);
            assertThat(row.isPresent() && credits.stream().anyMatch(credit -> credit.attendanceId() == null))
                    .as("%s: never both a saved entry and a row-less paid day off", sunday).isFalse();
            if (entry.failure() != null) {
                creditorFirst++;
                assertRefusedAsPaidDayOff(entry.failure(), sunday);
                assertThat(row).as("%s: the refused entry saved nothing", sunday).isEmpty();
                assertThat(paidDayOff.result().creditsCreated()).as("%s: the paid day off", sunday).isEqualTo(1);
                assertThat(paidDayOff.result().settled()).isTrue();
                assertThat(credits).as("%s: one row-less SALARY_DAY credit", sunday).singleElement()
                        .satisfies(credit -> {
                            assertThat(credit.type()).isEqualTo("SALARY_DAY");
                            assertThat(credit.attendanceId()).isNull();
                        });
            } else {
                UUID rowId = entry.result().row().id();
                assertThat(row).as("%s: the entry's row", sunday).hasValue(rowId);
                assertThat(pendingManualEntry(rowId)).as("%s: the entry waits for its checker", sunday).isNotNull();
                assertThat(paidDayOff.result().creditsCreated()).as("%s: the creditor found the row waiting", sunday)
                        .isZero();
                assertThat(paidDayOff.result().waiting()).isEqualTo(WaitingReason.APPROVAL_PENDING);
                assertThat(credits).as("%s: nothing credited while the entry waits", sunday).isEmpty();
            }
        }
        log.info("Credited-day lock race: the paid day off came first on {} of {} Sundays", creditorFirst,
                SUNDAYS.size());
    }

    // =============================================================================== crediting a day with a row

    /**
     * An approval racing the crediting of its day (AP-6): a manual entry waits for its checker on a working day, then
     * the checker's approval and the crediting of that day start at the same moment. Both lock the day's row first, so
     * whatever the order the day ends with exactly one SALARY_DAY credit - made by the creditor when the approval came
     * first, else by the day-credit listener after the approval (AP-4) - the approval stands, and neither call fails.
     */
    @Test
    void anApprovalRacingTheCreditingOfItsDayMakesOneCredit() throws Exception {
        UUID assignment = aSalaryAssignmentForOctober();
        AssignmentPayContext ctx = contextOf(assignment);
        for (LocalDate day : WORKING_DAYS) {
            UUID rowId = enterFullDay(assignment, day).row().id();
            UUID manualEntry = pendingManualEntry(rowId);

            Race<AttendanceApprovalQueueItem, DayCredit> race = race(
                    () -> approvals.approve(manualEntry, checkerId, null, null, null),
                    () -> creditor.creditDay(rowId, ctx));

            assertThat(race.first().failure()).as("%s: the approval never fails", day).isNull();
            assertThat(race.second().failure()).as("%s: the crediting never fails", day).isNull();
            DayCredit crediting = race.second().result();
            if (!crediting.settled()) {
                // The crediting came first and found the entry still waiting for its checker.
                assertThat(crediting.waiting()).as("%s: what the day waited for", day)
                        .isEqualTo(WaitingReason.APPROVAL_PENDING);
                assertThat(crediting.creditsCreated()).isZero();
            }
            CreditPublications.awaitAttempted(jdbc, assignment);
            assertThat(CreditPublications.failed(jdbc, List.of(assignment))).as("failed credit publications").isZero();
            assertThat(decisionStatus(manualEntry)).as("%s: the approval stands", day).isEqualTo("APPROVED");
            assertThat(creditsOn(assignment, day)).as("%s: one credit", day).singleElement().satisfies(credit -> {
                assertThat(credit.type()).isEqualTo("SALARY_DAY");
                assertThat(credit.attendanceId()).isEqualTo(rowId);
                assertThat(credit.status()).as("Salary pay waits Pending (step 1i)").isEqualTo("PENDING");
            });
        }
    }

    /**
     * Two creditings of one final day at once (two walks, say): both lock the day's row first, so the second finds
     * the credit the first made - one SALARY_DAY credit, made by exactly one of them, and both report the day settled.
     * The rows are inserted with plain SQL, so no publication is involved.
     */
    @Test
    void twoCreditingsOfOneDayAtOnceMakeOneCredit() throws Exception {
        UUID assignment = aSalaryAssignmentForOctober();
        AssignmentPayContext ctx = contextOf(assignment);
        for (LocalDate day : WORKING_DAYS) {
            UUID rowId = punchedFullDay(assignment, day);

            Race<DayCredit, DayCredit> race = race(() -> creditor.creditDay(rowId, ctx),
                    () -> creditor.creditDay(rowId, ctx));

            assertThat(race.first().failure()).as("%s: the first crediting never fails", day).isNull();
            assertThat(race.second().failure()).as("%s: the second crediting never fails", day).isNull();
            List<DayCredit> results = List.of(race.first().result(), race.second().result());
            assertThat(results).as("%s: the credits each crediting made", day)
                    .extracting(DayCredit::creditsCreated).containsExactlyInAnyOrder(1, 0);
            assertThat(results).as("%s: both see the day settled", day)
                    .allSatisfy(result -> assertThat(result.settled()).isTrue());
            assertThat(creditsOn(assignment, day)).as("%s: one credit", day).singleElement().satisfies(credit -> {
                assertThat(credit.type()).isEqualTo("SALARY_DAY");
                assertThat(credit.attendanceId()).isEqualTo(rowId);
            });
        }
    }

    // ================================================================================================= fixture

    /**
     * A new worker assigned to a new 20,000 a month Salary vacancy of a new company (09:00-18:00, unpaid one-hour
     * lunch, Sunday off, no overtime, no trial), created and published through the services as an admin would and then
     * moved to the whole of October 2026: the vacancy's dates, the day its pay terms start and the day the worker
     * joined (midnight on 1 October, so day 1 is 1 October). Returns the assignment ({@code vacancy_application}) id.
     */
    private UUID aSalaryAssignmentForOctober() {
        CompanyView company = companyService.create(new CreateCompanyCommand("Day Lock IT Co " + unique(), industryId,
                null, null, List.of(new CompanyAddressInput(CompanyAddressType.REGISTERED_OFFICE, true,
                "1 Day Lock IT Street", null, stateId, cityId, "302001")), "Owner " + unique(),
                "owner-" + unique() + "@example.com", null));
        companyIds.add(company.id());
        companyService.updateStatus(company.id(), CompanyStatus.ACTIVE, "Credited-day lock integration test company");

        WorkerResponse worker = workerService.create(new CreateWorkerRequest("Day Lock IT", null, "Worker " + unique(),
                null, Gender.MALE, LocalDate.of(1990, 5, 15), uniqueMobile(), null, null, null, Set.of(designationId),
                designationId, Set.of(), null));
        workerIds.add(worker.id());
        workerService.activateAfterKycVerified(worker.id());

        LocalDate today = LocalDate.now(clock);
        UUID addressId = company.addresses().get(0).id();
        VacancyView draft = vacancyService.create(new CreateVacancyCommand(company.id(), addressId,
                designationId, VacancyType.SALARY, 1, MONTHLY_SALARY, today.plusDays(7), today.plusDays(37),
                SHIFT_START, SHIFT_END, 60, false, false, List.of(DayOfWeek.SUNDAY.name()), false, List.of(), false,
                null, null, false, false, null));
        vacancyIds.add(draft.id());
        vacancyService.publish(draft.id());
        UUID assignment = applications.directAssign(draft.id(), worker.id(), makerId).id();

        jdbc.update("UPDATE vacancy SET start_date = ?, end_date = ? WHERE id = ?", OCT_1, OCT_31, draft.id());
        jdbc.update("UPDATE vacancy_pay_structure SET effective_from = ? WHERE vacancy_id = ?", OCT_1, draft.id());
        jdbc.update("UPDATE vacancy_application SET responded_at = ? WHERE id = ?",
                OCT_1.atStartOfDay(clock.getZone()).toOffsetDateTime(), assignment);
        return assignment;
    }

    /** What crediting needs about the assignment, worked out outside any transaction, as the payroll walk does. */
    private AssignmentPayContext contextOf(UUID assignment) {
        return creditor.contextFor(assignmentLookup.get(assignment));
    }

    /**
     * The maker's manual entry of a full 09:00-18:00 shift on {@code date}: saved with a MANUAL_ENTRY request waiting
     * for the checker, so the day isn't final and nothing is published for it.
     */
    private AttendanceDetailView enterFullDay(UUID assignment, LocalDate date) {
        return manualAttendance.recordManualAttendance(assignment, date, at(date, SHIFT_START), at(date, SHIFT_END),
                makerId);
    }

    /** A final day: a 09:00-18:00 punch with no decision, inserted with plain SQL (nothing is published). */
    private UUID punchedFullDay(UUID assignment, LocalDate date) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method, "
                        + "check_in_at, check_out_at) VALUES (?, ?, ?, 'PRESENT', 'ONLINE_PUNCH', ?, ?)",
                id, assignment, date, offsetAt(date, SHIFT_START), offsetAt(date, SHIFT_END));
        return id;
    }

    /** An ACTIVE super-admin: may enter attendance and decide another admin's requests. */
    private UUID newSuperAdmin(String fullName) {
        return adminUsers.save(new AdminUser("day-lock-it-" + unique(), "day-lock-it-" + unique() + "@example.com",
                passwordEncoder.encode("Whatever@123"), fullName, null, true, false)).getId();
    }

    // ================================================================================================= reading

    /** One saved {@code payroll_credit} row of a day, read back with plain SQL. */
    private record CreditRow(String type, String status, UUID attendanceId, LocalDate payrollMonth) {
    }

    /** The assignment's credits on {@code date}, by type. */
    private List<CreditRow> creditsOn(UUID assignment, LocalDate date) {
        return jdbc.query("SELECT credit_type, status, attendance_id, payroll_month FROM payroll_credit "
                        + "WHERE vacancy_application_id = ? AND credit_date = ? ORDER BY credit_type",
                (rs, rowNum) -> new CreditRow(rs.getString("credit_type"), rs.getString("status"),
                        rs.getObject("attendance_id", UUID.class), rs.getObject("payroll_month", LocalDate.class)),
                assignment, date);
    }

    /** Every credit of the day carries the row, and one of them is the day's SALARY_DAY credit. */
    private void assertCreditedFromTheRow(UUID assignment, LocalDate date, UUID rowId) {
        List<CreditRow> credits = creditsOn(assignment, date);
        assertThat(credits).as("every credit of %s carries its row", date)
                .extracting(CreditRow::attendanceId).containsOnly(rowId);
        assertThat(credits).as("one SALARY_DAY credit on %s", date)
                .filteredOn(credit -> credit.type().equals("SALARY_DAY")).hasSize(1);
    }

    /** The attendance row of the assignment's {@code date}, if it has one. */
    private Optional<UUID> attendanceOn(UUID assignment, LocalDate date) {
        return jdbc.queryForList("SELECT id FROM attendance WHERE vacancy_application_id = ? AND attendance_date = ?",
                UUID.class, assignment, date).stream().findFirst();
    }

    /** The day's current MANUAL_ENTRY request that is still waiting (fails when there is none). */
    private UUID pendingManualEntry(UUID attendanceId) {
        return jdbc.queryForObject("SELECT id FROM attendance_approval WHERE attendance_id = ? "
                + "AND subject = 'MANUAL_ENTRY' AND status = 'PENDING' AND superseded_at IS NULL", UUID.class,
                attendanceId);
    }

    private String decisionStatus(UUID approvalId) {
        return jdbc.queryForObject("SELECT status FROM attendance_approval WHERE id = ?", String.class, approvalId);
    }

    /** The entry was refused because the Sunday is credited as a paid day off: 422 DAY_CREDITED, the exact message. */
    private static void assertRefusedAsPaidDayOff(Throwable refusal, LocalDate sunday) {
        assertThat(refusal).as("the entry for %s", sunday).isInstanceOfSatisfying(DayCreditedException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
            assertThat(e.getCode()).isEqualTo(DayCreditedException.DAY_CREDITED);
            assertThat(e.getMessage()).isEqualTo(PAID_DAY_OFF_REFUSAL.formatted(DAY.format(sunday)));
        });
    }

    // ================================================================================================ the race

    /** What one thread got: its answer, or the exception it ended with. */
    private record Attempt<T>(T result, Throwable failure) {
    }

    /** What the two threads of one race got, in the order the actions were given. */
    private record Race<A, B>(Attempt<A> first, Attempt<B> second) {
    }

    /**
     * Runs both actions at the same moment, each in its own thread with no surrounding transaction (both wait on one
     * latch, then start together), and returns what each got. {@code PayrollCreditConcurrencyIntegrationTest}'s race,
     * for actions of two result types.
     */
    private static <A, B> Race<A, B> race(Supplier<A> first, Supplier<B> second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<A> firstResult = pool.submit(() -> {
                ready.countDown();
                go.await();
                return first.get();
            });
            Future<B> secondResult = pool.submit(() -> {
                ready.countDown();
                go.await();
                return second.get();
            });
            assertThat(ready.await(30, TimeUnit.SECONDS)).as("both threads ready").isTrue();
            go.countDown();
            return new Race<>(attemptOf(firstResult), attemptOf(secondResult));
        } finally {
            pool.shutdownNow();
        }
    }

    private static <T> Attempt<T> attemptOf(Future<T> future) throws Exception {
        try {
            return new Attempt<>(future.get(180, TimeUnit.SECONDS), null);
        } catch (ExecutionException e) {
            return new Attempt<>(null, e.getCause());
        }
    }

    // ================================================================================================= helpers

    /** {@code time} on {@code date} in the application clock's zone (India time). */
    private Instant at(LocalDate date, LocalTime time) {
        return date.atTime(time).atZone(clock.getZone()).toInstant();
    }

    /** {@link #at}, as a JDBC-friendly timestamp with offset. */
    private OffsetDateTime offsetAt(LocalDate date, LocalTime time) {
        return date.atTime(time).atZone(clock.getZone()).toOffsetDateTime();
    }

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
