package in.anytimework.atwbackend.vacancy.application;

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
import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup;
import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup.RunningVacancy;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayFacts;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayTermsService;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayOptionsView;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayTermsServiceImpl;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.worker.api.admin.dto.CreateWorkerRequest;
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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The vacancy module's side of payroll's {@link RunningVacancyLookup} (payroll redesign steps 2d and 2e), against the
 * real database: which vacancies run on a date, all of them or among the ids asked about (PUBLISHED, with an end date
 * on or after it; never a draft, a cancelled or a completed one), whose workers count as assigned to them (an active
 * assignment: accepted and not ended; never a pending, rejected or withdrawn application, nor an assignment that
 * ended), and that a vacancy's pay facts are the ones its cost preview quotes.
 *
 * <p>Everything goes through the real services an admin would use (company, worker, vacancy create and publish,
 * direct assign), with one company and one designation for the class. Only what no service writes yet is set with
 * plain SQL: a cancelled or completed status, an ended assignment (so none of the events a real removal publishes is
 * sent) and the applications that were never accepted. Each test deletes its own vacancies, applications and workers
 * afterwards, and the class's master data goes at the end. Other tests' vacancies share the database, so every
 * assertion looks only at this test's own vacancies.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RunningVacancyLookupAdapterIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(RunningVacancyLookupAdapterIntegrationTest.class);

    /** Every vacancy here runs 09:00-18:00 with an unpaid one-hour lunch, Sunday off. */
    private static final LocalTime SHIFT_START = LocalTime.of(9, 0);
    private static final LocalTime SHIFT_END = LocalTime.of(18, 0);
    private static final int LUNCH_MINUTES = 60;
    private static final BigDecimal DAILY_RATE = new BigDecimal("1200.00");
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");

    @Autowired
    private RunningVacancyLookup lookup;
    @Autowired
    private VacancyService vacancyService;
    @Autowired
    private VacancyApplicationService applications;
    @Autowired
    private VacancyPayTermsService vacancyPayTerms;
    @Autowired
    private VacancyPayTermsServiceImpl vacancyPayOptions;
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

    private UUID adminId;
    private UUID industryId;
    private UUID skillCategoryId;
    private UUID designationId;
    private UUID companyId;
    private UUID addressId;

    /** What the current test created; {@link #deleteTheTestsOwnRows()} deletes it and forgets it. */
    private final List<UUID> vacancyIds = new ArrayList<>();
    private final List<UUID> workerIds = new ArrayList<>();

    // ================================================================================================ lifecycle

    /**
     * An admin, an industry, a skill category with a minimum wage of 300 a day (from 2020, so every vacancy here can
     * publish), a designation in that category, and one ACTIVE company with its registered office in a seeded state.
     */
    @BeforeAll
    void createMasterData() {
        adminId = adminUsers.save(new AdminUser("running-it-" + unique(), "running-it-" + unique() + "@example.com",
                passwordEncoder.encode("Whatever@123"), "Running IT Actor", null, true, false)).getId();
        industryId = industryService.create(new CreateIndustryRequest("Running IT Industry " + unique())).id();
        skillCategoryId = skillCategoryService.create(new CreateSkillCategoryRequest("Running IT Category "
                + unique())).id();
        designationId = designationService.create(new CreateDesignationRequest("Running IT Designation " + unique(),
                Set.of(industryId), industryId, skillCategoryId)).id();
        var state = geography.listStates().stream()
                .filter(s -> !geography.listCities(s.id()).isEmpty())
                .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
        UUID stateId = state.id();
        UUID cityId = geography.listCities(stateId).get(0).id();
        minimumWageRateRepository.saveAndFlush(new MinimumWageRate(stateId, skillCategoryId,
                new BigDecimal("300.00"), LocalDate.of(2020, 1, 1)));
        CompanyView company = companyService.create(new CreateCompanyCommand("Running IT Co " + unique(), industryId,
                null, null, List.of(new CompanyAddressInput(CompanyAddressType.REGISTERED_OFFICE, true,
                "1 Running IT Street", null, stateId, cityId, "302001")), "Owner " + unique(),
                "owner-" + unique() + "@example.com", null));
        companyId = company.id();
        addressId = company.addresses().get(0).id();
        companyService.updateStatus(companyId, CompanyStatus.ACTIVE, "Running vacancy lookup integration test company");
    }

    /**
     * Deletes what the current test created, children first: the applications, the pay terms payroll locked at
     * publish, the vacancies (their status history and the company's picks go with them: ON DELETE CASCADE), then the
     * workers. Nothing here publishes an event, so there is no listener to wait for.
     */
    @AfterEach
    void deleteTheTestsOwnRows() {
        try {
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
        } finally {
            vacancyIds.clear();
            workerIds.clear();
        }
    }

    /**
     * Deletes the class's master data; anything still referenced elsewhere is only logged. A change notice another
     * test's change sent in the background may name this company, so its recipient rows go first.
     */
    @AfterAll
    void deleteMasterData() {
        if (skillCategoryId != null) {
            bestEffort("DELETE FROM minimum_wage_rate WHERE skill_category_id = ?", skillCategoryId);
        }
        if (companyId != null) {
            bestEffort("DELETE FROM attendance_setting WHERE company_id = ?", companyId);
            bestEffort("DELETE FROM payroll_change_notice_recipient WHERE company_id = ?", companyId);
            bestEffort("DELETE FROM company WHERE id = ?", companyId);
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

    // ===================================================================================== running vacancies

    /**
     * Running means PUBLISHED with an end date on or after the day asked about, the end date itself included; the
     * start date doesn't matter. A draft, a cancelled and a completed vacancy never run, whatever their dates. The
     * vacancies come by vacancy code.
     */
    @Test
    void findsThePublishedVacanciesWhoseEndDateIsOnOrAfterTheDay_byCode() {
        LocalDate today = LocalDate.now(clock);
        UUID first = publishedDaily(today.plusDays(7), today.plusDays(60), 1, List.of());
        UUID second = publishedDaily(today.plusDays(7), today.plusDays(60), 1, List.of());
        UUID endsOnDay20 = publishedDaily(today.plusDays(7), today.plusDays(20), 1, List.of());
        draftDaily(today.plusDays(7), today.plusDays(60), 1, List.of());
        UUID cancelled = publishedDaily(today.plusDays(7), today.plusDays(60), 1, List.of());
        UUID completed = publishedDaily(today.plusDays(7), today.plusDays(60), 1, List.of());
        jdbc.update("UPDATE vacancy SET status = 'CANCELLED' WHERE id = ?", cancelled);
        jdbc.update("UPDATE vacancy SET status = 'COMPLETED' WHERE id = ?", completed);

        assertThat(ownIds(lookup.findPublishedRunningOnOrAfter(today))).as("before any has started")
                .containsExactly(first, second, endsOnDay20);
        assertThat(ownIds(lookup.findPublishedRunningOnOrAfter(today.plusDays(20)))).as("on the end date")
                .containsExactly(first, second, endsOnDay20);
        assertThat(ownIds(lookup.findPublishedRunningOnOrAfter(today.plusDays(21)))).as("the day after the end date")
                .containsExactly(first, second);
        assertThat(own(lookup.findPublishedRunningOnOrAfter(today))).extracting(RunningVacancy::vacancyCode)
                .isSorted();
    }

    /**
     * Only the worker of an active assignment counts (accepted and not ended): never one whose assignment ended, nor
     * a pending, rejected or withdrawn application. A running vacancy nobody is assigned to has no workers. Every other
     * value is the vacancy's own, its pay type included.
     */
    @Test
    void carriesTheWorkersOfActiveAssignmentsOnly() {
        LocalDate today = LocalDate.now(clock);
        UUID daily = publishedDaily(today.plusDays(7), today.plusDays(60), 5, List.of());
        UUID salaryNobodyAssigned = publishedSalary(today.plusDays(7), today.plusDays(60));
        UUID active = newWorker();
        UUID alsoActive = newWorker();
        UUID ended = newWorker();
        applications.directAssign(daily, active, adminId);
        applications.directAssign(daily, alsoActive, adminId);
        UUID endedAssignment = applications.directAssign(daily, ended, adminId).id();
        jdbc.update("UPDATE vacancy_application SET assignment_ended_at = now(), "
                + "assignment_ended_reason = 'AUTO_EXIT_ABSENCE' WHERE id = ?", endedAssignment);
        neverAccepted(daily, newWorker(), "PENDING");
        neverAccepted(daily, newWorker(), "REJECTED");
        neverAccepted(daily, newWorker(), "WITHDRAWN");

        Map<UUID, RunningVacancy> running = own(lookup.findPublishedRunningOnOrAfter(today)).stream()
                .collect(Collectors.toMap(RunningVacancy::vacancyId, Function.identity()));

        VacancyView dailyView = vacancyService.get(daily);
        assertThat(running.get(daily)).isEqualTo(new RunningVacancy(daily, dailyView.vacancyCode(), companyId,
                addressId, designationId, PayStructureType.DAILY, today.plusDays(7), today.plusDays(60), SHIFT_START,
                SHIFT_END, Set.of(active, alsoActive)));
        assertThat(running.get(salaryNobodyAssigned)).isNotNull();
        assertThat(running.get(salaryNobodyAssigned).vacancyType()).isEqualTo(PayStructureType.SALARY);
        assertThat(running.get(salaryNobodyAssigned).activeWorkerIds()).isEmpty();
    }

    // ============================================================================== running vacancies by id

    /**
     * {@link RunningVacancyLookup#findRunning} (payroll redesign step 2e) answers for the ids asked about only, with
     * the rule and the rows of {@link RunningVacancyLookup#findPublishedRunningOnOrAfter}: the PUBLISHED ones whose end
     * date is on or after the day (the end date itself included), by vacancy code, each with the workers of its
     * active assignments. An unknown id, a draft, a cancelled vacancy and one that ended before the day are left out,
     * an id asked twice comes once, and a running vacancy nobody asked about is never added.
     */
    @Test
    void findRunning_keepsOnlyTheAskedVacanciesRunningOnTheDay_byCode_withTheirWorkers() {
        LocalDate today = LocalDate.now(clock);
        UUID first = publishedDaily(today.plusDays(7), today.plusDays(60), 3, List.of());
        UUID second = publishedDaily(today.plusDays(7), today.plusDays(60), 1, List.of());
        UUID endsOnDay20 = publishedDaily(today.plusDays(7), today.plusDays(20), 1, List.of());
        UUID draft = draftDaily(today.plusDays(7), today.plusDays(60), 1, List.of());
        UUID cancelled = publishedDaily(today.plusDays(7), today.plusDays(60), 1, List.of());
        UUID notAsked = publishedDaily(today.plusDays(7), today.plusDays(60), 1, List.of());
        jdbc.update("UPDATE vacancy SET status = 'CANCELLED' WHERE id = ?", cancelled);
        UUID worker = newWorker();
        UUID otherWorker = newWorker();
        applications.directAssign(first, worker, adminId);
        applications.directAssign(first, otherWorker, adminId);
        // Out of code order, one id twice and one that is no vacancy at all.
        List<UUID> asked = List.of(endsOnDay20, draft, cancelled, second, first, UUID.randomUUID(), second);

        assertThat(lookup.findRunning(asked, today.plusDays(20))).as("on the end date of one")
                .extracting(RunningVacancy::vacancyId).containsExactly(first, second, endsOnDay20);
        assertThat(lookup.findRunning(asked, today.plusDays(21))).as("the day after that end date")
                .extracting(RunningVacancy::vacancyId).containsExactly(first, second);

        Map<UUID, RunningVacancy> byId = lookup.findRunning(asked, today).stream()
                .collect(Collectors.toMap(RunningVacancy::vacancyId, Function.identity()));
        assertThat(byId).containsOnlyKeys(first, second, endsOnDay20).doesNotContainKey(notAsked);
        assertThat(byId.get(first).activeWorkerIds()).containsExactlyInAnyOrder(worker, otherWorker);
        assertThat(byId.get(second).activeWorkerIds()).isEmpty();
        assertThat(byId.values()).as("the very rows the date-only lookup gives")
                .containsExactlyInAnyOrderElementsOf(own(lookup.findPublishedRunningOnOrAfter(today)).stream()
                        .filter(v -> byId.containsKey(v.vacancyId())).toList());
        assertThat(lookup.findRunning(List.of(), today)).as("nothing asked").isEmpty();
    }

    /**
     * More ids than one IN list carries are read a chunk at a time, and the vacancies still come back as one list by
     * vacancy code, whichever chunk each id fell in.
     */
    @Test
    void findRunning_readsManyIdsInChunks_andStillListsThemByCode() {
        LocalDate today = LocalDate.now(clock);
        UUID first = publishedDaily(today.plusDays(7), today.plusDays(60), 1, List.of());
        UUID second = publishedDaily(today.plusDays(7), today.plusDays(60), 1, List.of());
        List<UUID> asked = new ArrayList<>();
        asked.add(second); // in the first chunk
        for (int i = 0; i < RunningVacancyLookupAdapter.IN_LIST_CHUNK + 200; i++) {
            asked.add(UUID.randomUUID());
        }
        asked.add(first); // in the second chunk

        assertThat(lookup.findRunning(asked, today)).extracting(RunningVacancy::vacancyId)
                .containsExactly(first, second);
    }

    // ============================================================================================== pay facts

    /**
     * A vacancy's pay facts are its own values and the company's pick, the same facts its cost preview quotes: the
     * cost preview of a published vacancy (on its locked terms) and of a draft (on today's version, where the pick
     * counts) equals a quote of these facts. An unknown id is left out.
     */
    @Test
    void payFactsAreTheFactsTheCostPreviewQuotes_andAnUnknownIdIsLeftOut() {
        LocalDate today = LocalDate.now(clock);
        VacancyPayOptionsView.Option option = editableDailyOption();
        BigDecimal midpoint = option.lowerLimit().add(option.upperLimit()).divide(BigDecimal.TWO, 2, RoundingMode.HALF_UP);
        List<VacancyPayValue> pick = List.of(new VacancyPayValue(option.componentId(), midpoint, null));
        UUID published = publishedDaily(today.plusDays(7), today.plusDays(60), 1, pick);
        UUID draft = draftDaily(today.plusDays(7), today.plusDays(60), 1, pick);

        Map<UUID, VacancyPayFacts> facts = lookup.payFacts(List.of(published, draft, UUID.randomUUID()));

        assertThat(facts).containsOnlyKeys(published, draft);
        for (UUID id : List.of(published, draft)) {
            VacancyView v = vacancyService.get(id);
            assertThat(facts.get(id)).as("the vacancy's own facts").isEqualTo(new VacancyPayFacts(
                    PayStructureType.DAILY, companyId, addressId, designationId, v.payRate(), SHIFT_START, SHIFT_END,
                    LUNCH_MINUTES, false, Set.of(DayOfWeek.SUNDAY), isOvertime(pick), v.payValues(), null, null));
            assertThat(facts.get(id).payValues()).as("the company's pick").extracting(VacancyPayValue::componentId)
                    .containsExactly(option.componentId());
        }
        assertThat(vacancyPayTerms.previewLocked(published, facts.get(published)))
                .isEqualTo(vacancyService.costPreview(published).quote());
        assertThat(vacancyPayTerms.preview(facts.get(draft))).isEqualTo(vacancyService.costPreview(draft).quote());
        assertThat(lookup.payFacts(List.of())).isEmpty();
    }

    // ================================================================================================= fixture

    private UUID publishedDaily(LocalDate start, LocalDate end, int headcount, List<VacancyPayValue> picks) {
        UUID id = draftDaily(start, end, headcount, picks);
        vacancyService.publish(id);
        return id;
    }

    private UUID draftDaily(LocalDate start, LocalDate end, int headcount, List<VacancyPayValue> picks) {
        return draft(VacancyType.DAILY, DAILY_RATE, start, end, headcount, picks);
    }

    private UUID publishedSalary(LocalDate start, LocalDate end) {
        UUID id = draft(VacancyType.SALARY, MONTHLY_SALARY, start, end, 1, List.of());
        vacancyService.publish(id);
        return id;
    }

    /** A DRAFT vacancy of the class's company and designation, no trial; overtime allowed only for an Overtime Pay pick. */
    private UUID draft(VacancyType type, BigDecimal payRate, LocalDate start, LocalDate end, int headcount,
                       List<VacancyPayValue> picks) {
        VacancyView draft = vacancyService.create(new CreateVacancyCommand(companyId, addressId, designationId, type,
                headcount, payRate, start, end, SHIFT_START, SHIFT_END, LUNCH_MINUTES, false, false,
                List.of(DayOfWeek.SUNDAY.name()), type == VacancyType.DAILY && isOvertime(picks), picks, false, null,
                null, false, false, null));
        vacancyIds.add(draft.id());
        return draft.id();
    }

    /**
     * A new ACTIVE worker with the class's designation. Created without Aadhaar e-KYC, then activated directly with
     * the method the KYC listener calls ({@link WorkerService#activateAfterKycVerified}) - KYC is not under test.
     */
    private UUID newWorker() {
        UUID id = workerService.create(new CreateWorkerRequest("Running IT", null, "Worker " + unique(), null,
                Gender.MALE, LocalDate.of(1990, 5, 15), uniqueMobile(), null, null, null, Set.of(designationId),
                designationId, Set.of(), null)).id();
        workerIds.add(id);
        workerService.activateAfterKycVerified(id);
        return id;
    }

    /** A worker's application that was never accepted, inserted as the (not yet built) self-apply flow would save it. */
    private void neverAccepted(UUID vacancyId, UUID workerId, String status) {
        jdbc.update("INSERT INTO vacancy_application (id, vacancy_id, worker_id, status, source) "
                + "VALUES (?, ?, ?, ?, 'WORKER_APPLIED')", UUID.randomUUID(), vacancyId, workerId, status);
    }

    /**
     * A Daily Pay Structure value the company may pick today (payroll's pay options): the first editable option other
     * than Overtime Pay, else Overtime Pay. Since step 2f Festival Pay is never editable (each festival sets its own
     * multiplier), so with the seeds this is Overtime Pay, and a vacancy picking it allows overtime ({@link #isOvertime}).
     */
    private VacancyPayOptionsView.Option editableDailyOption() {
        List<VacancyPayOptionsView.Option> editable = vacancyPayOptions.payOptions(PayStructureType.DAILY).options()
                .stream().filter(VacancyPayOptionsView.Option::editable).toList();
        return editable.stream().filter(o -> o.kind() != ComponentKind.OVERTIME_PAY).findFirst()
                .orElseGet(() -> editable.stream().findFirst().orElseThrow(
                        () -> new IllegalStateException("The Daily Pay Structure in force has no company choice")));
    }

    /** Whether one of {@code picks} is Overtime Pay's (a pick of it needs overtime allowed). */
    private boolean isOvertime(List<VacancyPayValue> picks) {
        Set<UUID> overtime = vacancyPayOptions.payOptions(PayStructureType.DAILY).options().stream()
                .filter(o -> o.kind() == ComponentKind.OVERTIME_PAY).map(VacancyPayOptionsView.Option::componentId)
                .collect(Collectors.toSet());
        return picks.stream().anyMatch(p -> overtime.contains(p.componentId()));
    }

    /** This test's own vacancies among the running ones, in the order the lookup returned them. */
    private List<RunningVacancy> own(List<RunningVacancy> running) {
        return running.stream().filter(v -> vacancyIds.contains(v.vacancyId())).toList();
    }

    private List<UUID> ownIds(List<RunningVacancy> running) {
        return own(running).stream().map(RunningVacancy::vacancyId).toList();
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
