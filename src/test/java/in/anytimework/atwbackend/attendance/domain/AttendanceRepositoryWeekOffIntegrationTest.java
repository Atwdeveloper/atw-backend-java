package in.anytimework.atwbackend.attendance.domain;

import in.anytimework.atwbackend.attendance.CreditPublications;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The attendance queries that leave unworked week-offs out (payroll redesign step 1h-3, plan §18 AP-3 as built): a
 * {@code WEEK_OFF} row - left by a manual entry on a week-off that was rejected - says the worker did NOT work that
 * day, so it counts no more than a week-off with no row. {@link AttendanceRepository#findLatestAttendanceDate} ("has
 * the worker come yet?": the close-out's day-1 no-show check, the payroll walk's wait for day 1) and
 * {@link AttendanceRepository#findLatestAttendanceDateOnOrBefore} (an ended assignment's leaving day) never return a
 * {@code WEEK_OFF} row's date, while every other status counts: a day worked, a paid leave day and both absences. The
 * auto-exit's run of absences
 * ({@link AttendanceRepository#findByVacancyApplicationIdAndStatusNotOrderByAttendanceDateDesc} with
 * {@code WEEK_OFF}) skips such a row too, so it neither breaks nor extends the run.
 *
 * <p>Each test makes its own assignment through the real services (its own company, worker and Salary vacancy, Sunday
 * off, the dates moved to October 2026 with plain SQL, as {@code CreditTestFixture} does), inserts its attendance rows
 * with plain SQL (no decision, nothing published), commits, and deletes what it made afterwards.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttendanceRepositoryWeekOffIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(AttendanceRepositoryWeekOffIntegrationTest.class);

    /** October 2026: the 4th, 11th, 18th and 25th are Sundays (the vacancy's week-off). */
    private static final LocalDate OCT_1 = LocalDate.of(2026, 10, 1);
    private static final LocalDate OCT_2 = LocalDate.of(2026, 10, 2);
    private static final LocalDate OCT_4 = LocalDate.of(2026, 10, 4);
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate OCT_7 = LocalDate.of(2026, 10, 7);
    private static final LocalDate OCT_8 = LocalDate.of(2026, 10, 8);
    private static final LocalDate OCT_9 = LocalDate.of(2026, 10, 9);
    private static final LocalDate OCT_10 = LocalDate.of(2026, 10, 10);
    private static final LocalDate OCT_11 = LocalDate.of(2026, 10, 11);
    private static final LocalDate OCT_12 = LocalDate.of(2026, 10, 12);
    private static final LocalDate OCT_18 = LocalDate.of(2026, 10, 18);
    private static final LocalDate OCT_31 = LocalDate.of(2026, 10, 31);
    private static final LocalTime SHIFT_START = LocalTime.of(9, 0);
    private static final LocalTime SHIFT_END = LocalTime.of(18, 0);

    @Autowired
    private AttendanceRepository attendances;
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
        adminId = adminUsers.save(new AdminUser("week-off-it-" + unique(), "week-off-it-" + unique() + "@example.com",
                passwordEncoder.encode("Whatever@123"), "Week-off IT Actor", null, true, false)).getId();
        industryId = industryService.create(new CreateIndustryRequest("Week-off IT Industry " + unique())).id();
        skillCategoryId = skillCategoryService.create(new CreateSkillCategoryRequest("Week-off IT Category "
                + unique())).id();
        designationId = designationService.create(new CreateDesignationRequest("Week-off IT Designation " + unique(),
                Set.of(industryId), industryId, skillCategoryId)).id();
        var state = geography.listStates().stream()
                .filter(s -> !geography.listCities(s.id()).isEmpty())
                .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
        stateId = state.id();
        cityId = geography.listCities(stateId).get(0).id();
        minimumWageRateRepository.saveAndFlush(new MinimumWageRate(stateId, skillCategoryId,
                new BigDecimal("300.00"), LocalDate.of(2020, 1, 1)));
    }

    /**
     * Deletes what the current test created, children first: the attendance rows, then the assignments and their
     * vacancies. Rows inserted with plain SQL publish nothing; the wait for the day-credit listener (AP-4) is there in
     * case that ever changes, and returns at once.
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
        if (adminId != null) {
            bestEffort("DELETE FROM admin_user WHERE id = ?", adminId);
        }
    }

    // ===================================================================================== the latest-day queries

    /** An assignment whose only rows are unworked week-offs has no day recorded: the worker never came. */
    @Test
    void theLatestDayQueriesFindNothingWhenEveryRowIsAWeekOff() {
        UUID assignment = anAssignment();
        row(assignment, OCT_4, AttendanceStatus.WEEK_OFF);
        row(assignment, OCT_11, AttendanceStatus.WEEK_OFF);

        assertThat(attendances.findLatestAttendanceDate(assignment)).isEmpty();
        assertThat(attendances.findLatestAttendanceDateOnOrBefore(assignment, OCT_31)).isEmpty();
        assertThat(attendances.findLatestAttendanceDateOnOrBefore(assignment, OCT_11)).as("on a week-off row")
                .isEmpty();
    }

    /**
     * Week-off rows among other days are skipped: the latest day is the newest other row, also when asked on a
     * week-off row's own date or after the newest week-off row.
     */
    @Test
    void theLatestDayQueriesLeaveWeekOffRowsOut() {
        UUID assignment = anAssignment();
        row(assignment, OCT_2, AttendanceStatus.PRESENT);
        row(assignment, OCT_5, AttendanceStatus.ABSENT_UNEXCUSED);
        row(assignment, OCT_11, AttendanceStatus.WEEK_OFF);
        row(assignment, OCT_12, AttendanceStatus.ABSENT_EXCUSED);
        row(assignment, OCT_18, AttendanceStatus.WEEK_OFF);

        assertThat(attendances.findLatestAttendanceDate(assignment)).as("the newest row is a week-off")
                .hasValue(OCT_12);
        assertThat(attendances.findLatestAttendanceDateOnOrBefore(assignment, OCT_31)).as("after every row")
                .hasValue(OCT_12);
        assertThat(attendances.findLatestAttendanceDateOnOrBefore(assignment, OCT_18)).as("on the newest week-off row")
                .hasValue(OCT_12);
        assertThat(attendances.findLatestAttendanceDateOnOrBefore(assignment, OCT_12)).as("on a day recorded")
                .hasValue(OCT_12);
        assertThat(attendances.findLatestAttendanceDateOnOrBefore(assignment, OCT_11)).as("on the older week-off row")
                .hasValue(OCT_5);
        assertThat(attendances.findLatestAttendanceDateOnOrBefore(assignment, OCT_4)).as("between two days recorded")
                .hasValue(OCT_2);
        assertThat(attendances.findLatestAttendanceDateOnOrBefore(assignment, OCT_1)).as("before every row")
                .isEmpty();
    }

    /**
     * Every status but {@code WEEK_OFF} is a day recorded: a day worked, a paid leave day and both absences each count
     * as the latest day, with a week-off row after them.
     */
    @ParameterizedTest
    @EnumSource(value = AttendanceStatus.class, names = "WEEK_OFF", mode = EnumSource.Mode.EXCLUDE)
    void everyOtherStatusCountsAsADayRecorded(AttendanceStatus status) {
        UUID assignment = anAssignment();
        row(assignment, OCT_9, status);
        row(assignment, OCT_11, AttendanceStatus.WEEK_OFF);

        assertThat(attendances.findLatestAttendanceDate(assignment)).hasValue(OCT_9);
        assertThat(attendances.findLatestAttendanceDateOnOrBefore(assignment, OCT_11)).hasValue(OCT_9);
        assertThat(attendances.findLatestAttendanceDateOnOrBefore(assignment, OCT_9)).as("on the day itself")
                .hasValue(OCT_9);
        assertThat(attendances.findLatestAttendanceDateOnOrBefore(assignment, OCT_8)).as("before it").isEmpty();
    }

    // ======================================================================================= the run of absences

    /**
     * The auto-exit's run of absences skips a week-off row, newest first and no more rows than asked for: with a
     * week-off row between Saturday's and Monday's absences, the last three days recorded are three absences in a row.
     */
    @Test
    void theAbsenceRunQuerySkipsWeekOffRows() {
        UUID assignment = anAssignment();
        row(assignment, OCT_7, AttendanceStatus.PRESENT);
        row(assignment, OCT_8, AttendanceStatus.ABSENT_UNEXCUSED);
        row(assignment, OCT_9, AttendanceStatus.ABSENT_UNEXCUSED);
        row(assignment, OCT_10, AttendanceStatus.ABSENT_UNEXCUSED);
        row(assignment, OCT_11, AttendanceStatus.WEEK_OFF);
        row(assignment, OCT_12, AttendanceStatus.ABSENT_UNEXCUSED);

        List<Attendance> lastThree = attendances.findByVacancyApplicationIdAndStatusNotOrderByAttendanceDateDesc(
                assignment, AttendanceStatus.WEEK_OFF, PageRequest.of(0, 3));
        List<Attendance> all = attendances.findByVacancyApplicationIdAndStatusNotOrderByAttendanceDateDesc(
                assignment, AttendanceStatus.WEEK_OFF, PageRequest.of(0, 10));

        assertThat(lastThree).extracting(Attendance::getAttendanceDate).containsExactly(OCT_12, OCT_10, OCT_9);
        assertThat(lastThree).extracting(Attendance::getStatus).containsOnly(AttendanceStatus.ABSENT_UNEXCUSED);
        assertThat(all).extracting(Attendance::getAttendanceDate)
                .containsExactly(OCT_12, OCT_10, OCT_9, OCT_8, OCT_7);
    }

    // ================================================================================================= fixture

    /**
     * A new worker assigned to a new 20,000 a month Salary vacancy of a new company (09:00-18:00, Sunday off), created
     * and published through the services, then moved to October 2026 with plain SQL. Returns the assignment
     * ({@code vacancy_application}) id.
     */
    private UUID anAssignment() {
        CompanyView company = companyService.create(new CreateCompanyCommand("Week-off IT Co " + unique(), industryId,
                null, null, List.of(new CompanyAddressInput(CompanyAddressType.REGISTERED_OFFICE, true,
                "1 Week-off IT Street", null, stateId, cityId, "302001")), "Owner " + unique(),
                "owner-" + unique() + "@example.com", null));
        companyIds.add(company.id());
        companyService.updateStatus(company.id(), CompanyStatus.ACTIVE, "Week-off attendance integration test company");

        WorkerResponse worker = workerService.create(new CreateWorkerRequest("Week-off IT", null, "Worker " + unique(),
                null, Gender.MALE, LocalDate.of(1990, 5, 15), uniqueMobile(), null, null, null, Set.of(designationId),
                designationId, Set.of(), null));
        workerIds.add(worker.id());
        workerService.activateAfterKycVerified(worker.id());

        LocalDate today = LocalDate.now(clock);
        UUID addressId = company.addresses().get(0).id();
        VacancyView draft = vacancyService.create(new CreateVacancyCommand(company.id(), addressId, designationId,
                VacancyType.SALARY, 1, new BigDecimal("20000.00"), today.plusDays(7), today.plusDays(37), SHIFT_START,
                SHIFT_END, 60, false, false, List.of(DayOfWeek.SUNDAY.name()), false, List.of(), false, null, null,
                false, false, null));
        vacancyIds.add(draft.id());
        vacancyService.publish(draft.id());
        UUID assignment = applications.directAssign(draft.id(), worker.id(), adminId).id();

        jdbc.update("UPDATE vacancy SET start_date = ?, end_date = ? WHERE id = ?", OCT_1, OCT_31, draft.id());
        jdbc.update("UPDATE vacancy_pay_structure SET effective_from = ? WHERE vacancy_id = ?", OCT_1, draft.id());
        jdbc.update("UPDATE vacancy_application SET responded_at = ? WHERE id = ?",
                OCT_1.atStartOfDay(clock.getZone()).toOffsetDateTime(), assignment);
        return assignment;
    }

    /**
     * One attendance row, inserted with plain SQL as attendance would have saved it, without decisions: a day worked
     * is a 09:00-18:00 punch; a {@code WEEK_OFF} row is a rejected manual entry (its times cleared); any other status
     * is a day the system recorded with no times.
     */
    private void row(UUID assignment, LocalDate date, AttendanceStatus status) {
        if (status == AttendanceStatus.PRESENT) {
            jdbc.update("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method, "
                            + "check_in_at, check_out_at) VALUES (?, ?, ?, 'PRESENT', 'ONLINE_PUNCH', ?, ?)",
                    UUID.randomUUID(), assignment, date, offsetAt(date, SHIFT_START), offsetAt(date, SHIFT_END));
        } else {
            jdbc.update("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method) "
                            + "VALUES (?, ?, ?, ?, ?)", UUID.randomUUID(), assignment, date, status.name(),
                    (status == AttendanceStatus.WEEK_OFF ? EntryMethod.MANUAL : EntryMethod.SYSTEM_DERIVED).name());
        }
    }

    // ================================================================================================= helpers

    /** {@code time} on {@code date} in the application clock's zone (India time), for a timestamp column. */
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
