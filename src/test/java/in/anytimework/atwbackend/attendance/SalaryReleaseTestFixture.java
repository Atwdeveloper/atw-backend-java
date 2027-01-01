package in.anytimework.atwbackend.attendance;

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
import in.anytimework.atwbackend.vacancy.application.UpdateVacancyCommand;
import in.anytimework.atwbackend.vacancy.application.VacancyApplicationService;
import in.anytimework.atwbackend.vacancy.application.VacancyService;
import in.anytimework.atwbackend.vacancy.application.VacancyView;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.worker.api.admin.dto.CreateWorkerRequest;
import in.anytimework.atwbackend.worker.api.admin.dto.WorkerResponse;
import in.anytimework.atwbackend.worker.application.WorkerService;
import in.anytimework.atwbackend.worker.domain.Gender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.awaitility.Awaitility.await;

/**
 * Builds and removes the data of attendance's Salary release integration tests (payroll redesign step 1i):
 * {@code ExitReleaseIntegrationTest} and {@code NightlySalaryReleaseIntegrationTest}. Shaped like payroll's
 * {@code CreditTestFixture}, which was written for payroll's own tests (step 2a-1 made part of it public for the
 * correction replay test).
 *
 * <p><b>What it creates, and how.</b> A company, a worker and a published vacancy with the worker directly assigned go
 * through the real services an admin uses. Only what a real service always stamps with "today" is then moved with plain
 * SQL: the vacancy's dates, the day its pay terms start and the day the worker joined (midnight IST on the start date).
 * Every vacancy runs 09:00-18:00 with an unpaid one-hour lunch and one week-off day the test picks. Attendance rows are
 * inserted directly: the punch and approval flows are not what these tests are about.</p>
 *
 * <p><b>Master data</b> (an admin, an industry, a skill category, a designation and a minimum wage of 300 a day for that
 * skill category) is created once per test class ({@link #createMasterData()}) and removed by
 * {@link #deleteMasterData()}, with the companies the class made. Each test's workers, vacancies, credits, month closes
 * and exit markers are deleted by {@link #cleanUp()}.</p>
 *
 * <p>The tests commit to the shared local {@code atw_test} database instead of rolling back (the listeners and the
 * releases run in transactions of their own), and delete their own rows afterwards.</p>
 */
final class SalaryReleaseTestFixture {

    private static final Logger log = LoggerFactory.getLogger(SalaryReleaseTestFixture.class);

    /** India Standard Time: the application clock's zone. Every payroll date is an IST date. */
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final LocalTime SHIFT_START = LocalTime.of(9, 0);
    static final LocalTime SHIFT_END = LocalTime.of(18, 0);
    private static final int LUNCH_MINUTES = 60;
    /** A Salary of 20,000 a month: always above the minimum wage (20,000 / 31 = 645.16 a day). */
    static final BigDecimal SALARY = new BigDecimal("20000.00");
    /** A Daily rate of 1,000 a day. */
    static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");
    private static final BigDecimal MIN_DAILY_WAGE = new BigDecimal("300.00");
    private static final LocalDate WORKER_DATE_OF_BIRTH = LocalDate.of(1990, 5, 15);

    private static final RowMapper<CreditRow> CREDIT_ROW = (rs, rowNum) -> new CreditRow(
            rs.getObject("credit_date", LocalDate.class), rs.getString("credit_type"), rs.getString("status"),
            rs.getString("release_kind"), rs.getObject("released_at", OffsetDateTime.class),
            rs.getObject("payroll_month", LocalDate.class), rs.getString("updated_by"));

    private final JdbcTemplate jdbc;
    private final AdminUserRepository adminUsers;
    private final PasswordEncoder passwordEncoder;
    private final IndustryService industryService;
    private final SkillCategoryService skillCategoryService;
    private final DesignationService designationService;
    private final MinimumWageRateRepository minimumWageRateRepository;
    private final GeographyLookupService geography;
    private final CompanyService companyService;
    private final WorkerService workerService;
    private final VacancyService vacancyService;
    private final VacancyApplicationService applications;

    private UUID adminId;
    private UUID industryId;
    private UUID skillCategoryId;
    private UUID designationId;
    private UUID stateId;
    private UUID cityId;
    private final List<UUID> companyIds = new ArrayList<>();

    /** What the current test created; {@link #cleanUp()} deletes it and forgets it. */
    private final Set<UUID> workerIds = new LinkedHashSet<>();
    private final Set<UUID> vacancyIds = new LinkedHashSet<>();

    SalaryReleaseTestFixture(ApplicationContext context) {
        this.jdbc = context.getBean(JdbcTemplate.class);
        this.adminUsers = context.getBean(AdminUserRepository.class);
        this.passwordEncoder = context.getBean(PasswordEncoder.class);
        this.industryService = context.getBean(IndustryService.class);
        this.skillCategoryService = context.getBean(SkillCategoryService.class);
        this.designationService = context.getBean(DesignationService.class);
        this.minimumWageRateRepository = context.getBean(MinimumWageRateRepository.class);
        this.geography = context.getBean(GeographyLookupService.class);
        this.companyService = context.getBean(CompanyService.class);
        this.workerService = context.getBean(WorkerService.class);
        this.vacancyService = context.getBean(VacancyService.class);
        this.applications = context.getBean(VacancyApplicationService.class);
    }

    // ================================================================================================ the records

    /** A company and the address its vacancies are at. */
    record Company(UUID id, UUID addressId) {
    }

    /** One worker's assignment to one vacancy. */
    record Assignment(UUID applicationId, UUID vacancyId, UUID workerId, UUID companyId) {
    }

    /**
     * One saved {@code payroll_credit} row, read back with plain SQL: the day worked, the money state (HELD, PENDING,
     * RELEASED, FORFEITED), how and when a RELEASED one was released (AT_ONCE, MONTH_RELEASE, EXIT), the 1st of the
     * month it is paid in, and who changed it last ({@code system} after an automatic release).
     */
    record CreditRow(LocalDate date, String type, String status, String releaseKind, OffsetDateTime releasedAt,
                     LocalDate payrollMonth, String updatedBy) {
    }

    /** A Salary assignment's exit marker: ENDED (every day) or VACANCY_END_DATE (days up to {@code releasedThrough}). */
    record ExitMarker(String exitKind, LocalDate releasedThrough) {
    }

    /** A company-month's close row: its state and who closed its earnings ({@code null} = the System). */
    record MonthClose(String state, UUID earningsClosedByAdminId, OffsetDateTime earningsClosedAt) {
    }

    // ============================================================================================= master data

    /** Creates the data every test of a class shares; its minimum wage applies from 2020 on. */
    void createMasterData() {
        adminId = adminUsers.save(new AdminUser("salary-release-it-" + unique(),
                "salary-release-it-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Salary Release IT Actor", null, true, false)).getId();
        industryId = industryService.create(new CreateIndustryRequest("Salary Release IT Industry " + unique())).id();
        skillCategoryId = skillCategoryService.create(
                new CreateSkillCategoryRequest("Salary Release IT Category " + unique())).id();
        designationId = designationService.create(new CreateDesignationRequest(
                "Salary Release IT Designation " + unique(), Set.of(industryId), industryId, skillCategoryId)).id();
        var state = geography.listStates().stream()
                .filter(s -> !geography.listCities(s.id()).isEmpty())
                .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
        stateId = state.id();
        cityId = geography.listCities(stateId).get(0).id();
        minimumWageRateRepository.saveAndFlush(new MinimumWageRate(stateId, skillCategoryId, MIN_DAILY_WAGE,
                LocalDate.of(2020, 1, 1)));
    }

    /** The admin created with the master data (removals and approvals need one). */
    UUID adminId() {
        return adminId;
    }

    /** A new ACTIVE company; {@link #deleteMasterData()} deletes it. */
    Company newCompany() {
        CompanyView company = companyService.create(new CreateCompanyCommand("Salary Release IT Co " + unique(),
                industryId, null, null, List.of(new CompanyAddressInput(CompanyAddressType.REGISTERED_OFFICE, true,
                "1 Salary Release IT Street", null, stateId, cityId, "302001")), "Owner " + unique(),
                "owner-" + unique() + "@example.com", null));
        companyIds.add(company.id());
        companyService.updateStatus(company.id(), CompanyStatus.ACTIVE, "Salary release integration test company");
        return new Company(company.id(), company.addresses().get(0).id());
    }

    /** Soft-deletes the company the way an admin does: suspended first, then deleted ({@code deleted_at} is set). */
    void softDelete(Company company) {
        companyService.updateStatus(company.id(), CompanyStatus.SUSPENDED, "Salary release integration test");
        companyService.delete(company.id());
    }

    /** A new ACTIVE worker with the test designation, activated the way the KYC listener does it. */
    UUID newWorker() {
        WorkerResponse worker = workerService.create(new CreateWorkerRequest("Salary Release IT", null,
                "Worker " + unique(), null, Gender.MALE, WORKER_DATE_OF_BIRTH, uniqueMobile(), null, null, null,
                Set.of(designationId), designationId, Set.of(), null));
        workerIds.add(worker.id());
        workerService.activateAfterKycVerified(worker.id());
        return worker.id();
    }

    // =============================================================================================== vacancies

    /**
     * Creates, publishes and fills a one-worker vacancy (no trial, no overtime, no auto refill) for a new worker, then
     * moves it to [{@code start}, {@code end}]: the vacancy dates, its pay terms period and the day the worker joined
     * (midnight IST on {@code start}). Created with future dates first, as an admin would, and moved afterwards.
     */
    Assignment assign(Company company, VacancyType type, BigDecimal payRate, LocalDate start, LocalDate end,
                      DayOfWeek weekOff) {
        UUID workerId = newWorker();
        LocalDate today = LocalDate.now(IST);
        VacancyView draft = vacancyService.create(new CreateVacancyCommand(company.id(), company.addressId(),
                designationId, type, 1, payRate, today.plusDays(7), today.plusDays(37), SHIFT_START, SHIFT_END,
                LUNCH_MINUTES, false, false, List.of(weekOff.name()), false, List.of(), false, null, null, false,
                false, null));
        vacancyIds.add(draft.id());
        vacancyService.publish(draft.id());
        UUID applicationId = applications.directAssign(draft.id(), workerId, adminId).id();

        jdbc.update("UPDATE vacancy SET start_date = ?, end_date = ? WHERE id = ?", start, end, draft.id());
        jdbc.update("UPDATE vacancy_pay_structure SET effective_from = ? WHERE vacancy_id = ?", start, draft.id());
        jdbc.update("UPDATE vacancy_application SET responded_at = ? WHERE id = ?",
                start.atStartOfDay(IST).toOffsetDateTime(), applicationId);
        return new Assignment(applicationId, draft.id(), workerId, company.id());
    }

    /**
     * Moves the vacancy's end date later through the real update (every other field sent back unchanged). It runs
     * on today's clock, so it refuses a vacancy whose end date has passed (plan §18 BC-1).
     */
    void extendVacancy(UUID vacancyId, LocalDate newEndDate) {
        VacancyView v = vacancyService.get(vacancyId);
        vacancyService.update(vacancyId, new UpdateVacancyCommand(v.designationId(), v.companyAddressId(),
                v.vacancyType(), v.shiftStartTime(), v.shiftEndTime(), v.lunchDurationMinutes(), v.lunchPaid(),
                v.foodProvided(), v.weekOffDays().stream().map(DayOfWeek::name).toList(), v.overtimeAllowed(),
                v.payValues(), v.transportSafetyConfirmed(), v.startDate(), v.trialPeriodDays(), v.trialPeriodHours(),
                v.trialPeriodPaid(), v.autoRefillEnabled(), v.minimumRating(), v.payRate(), v.headcountRequired(),
                newEndDate));
    }

    /**
     * Sets the vacancy's end date with plain SQL: how a test makes an end date "pass" (the real update only ever moves
     * it later), as if the days up to it had gone by.
     */
    void moveVacancyEndDate(UUID vacancyId, LocalDate endDate) {
        jdbc.update("UPDATE vacancy SET end_date = ? WHERE id = ?", endDate, vacancyId);
    }

    /** When payroll finished with the assignment ({@code payroll_settled_at}); {@code null} while it isn't settled. */
    OffsetDateTime payrollSettledAt(UUID applicationId) {
        return jdbc.queryForObject("SELECT payroll_settled_at FROM vacancy_application WHERE id = ?",
                OffsetDateTime.class, applicationId);
    }

    // ============================================================================================== attendance

    /** A whole 09:00-18:00 PRESENT day with no decision about it (final as it is). Returns the row id. */
    UUID present(Assignment a, LocalDate date) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method, "
                        + "check_in_at, check_out_at) VALUES (?, ?, ?, 'PRESENT', 'ONLINE_PUNCH', ?, ?)",
                id, a.applicationId(), date, at(date, SHIFT_START), at(date, SHIFT_END));
        return id;
    }

    /** A day the worker checked in for at 09:00 and never checked out of (an open day). Returns the row id. */
    UUID checkedInOnly(Assignment a, LocalDate date) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method, "
                        + "check_in_at, check_in_face_verified, check_in_face_score) "
                        + "VALUES (?, ?, ?, 'PRESENT', 'ONLINE_PUNCH', ?, TRUE, 0.9)",
                id, a.applicationId(), date, at(date, SHIFT_START));
        return id;
    }

    /** The day's current, still pending forgotten check-out decision, once the system has flagged it. */
    Optional<UUID> pendingForgottenCheckout(UUID attendanceId) {
        return jdbc.queryForList("SELECT id FROM attendance_approval WHERE attendance_id = ? "
                        + "AND subject = 'FORGOTTEN_CHECKOUT' AND status = 'PENDING' AND superseded_at IS NULL",
                UUID.class, attendanceId).stream().findFirst();
    }

    // ================================================================================================= reading

    /** The assignment's credits, oldest day first (and by type within a day). */
    List<CreditRow> credits(UUID applicationId) {
        return jdbc.query("SELECT credit_date, credit_type, status, release_kind, released_at, payroll_month, "
                + "updated_by FROM payroll_credit WHERE vacancy_application_id = ? ORDER BY credit_date, credit_type",
                CREDIT_ROW, applicationId);
    }

    /** The assignment's exit marker; empty while its worker hasn't left. */
    Optional<ExitMarker> exitMarker(UUID applicationId) {
        return jdbc.query("SELECT exit_kind, released_through FROM payroll_exit_release "
                        + "WHERE vacancy_application_id = ?",
                (rs, rowNum) -> new ExitMarker(rs.getString("exit_kind"),
                        rs.getObject("released_through", LocalDate.class)), applicationId)
                .stream().findFirst();
    }

    /** The company-month's close row; empty when the month has none (it is OPEN). */
    Optional<MonthClose> monthClose(UUID companyId, YearMonth month) {
        return jdbc.query("SELECT state, earnings_closed_by_admin_id, earnings_closed_at FROM payroll_month_close "
                        + "WHERE company_id = ? AND period_month = ?",
                (rs, rowNum) -> new MonthClose(rs.getString("state"),
                        rs.getObject("earnings_closed_by_admin_id", UUID.class),
                        rs.getObject("earnings_closed_at", OffsetDateTime.class)), companyId, month.atDay(1))
                .stream().findFirst();
    }

    // ================================================================================================ clean-up

    /**
     * Waits (up to 30 seconds) until every listener has attempted every publication about these assignments: the
     * day-credit listener, the exit listener and the open-day flagging all run after their transaction commits.
     */
    void awaitPublicationsAttempted(Collection<UUID> assignmentIds) {
        if (assignmentIds.isEmpty()) {
            return;
        }
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100)).until(() -> {
            int onTheirWay = 0;
            for (UUID id : assignmentIds) {
                Integer count = jdbc.queryForObject("SELECT count(*) FROM event_publication WHERE serialized_event "
                        + "LIKE ? AND status IN ('PUBLISHED', 'PROCESSING', 'RESUBMITTED')", Integer.class,
                        "%" + id + "%");
                onTheirWay += count == null ? 0 : count;
            }
            return onTheirWay == 0;
        });
    }

    /**
     * Deletes what the current test created, children first. First it waits until every listener is done with the
     * test's assignments ({@link #awaitPublicationsAttempted}), then deletes their publications (a FAILED one would
     * otherwise stay in the shared outbox); then the credits' lines, anomalies, credits, running totals and
     * eligibility decisions of the test's workers; the month closes of the class's companies; the attendance rows
     * (their decisions go with them) and leave; the exit markers, applications, pay terms and vacancies; finally the
     * workers. Payroll rows are deleted strictly (a failure fails the test); a worker that can't be deleted is only
     * logged.
     */
    void cleanUp() {
        try {
            List<UUID> assignmentIds = new ArrayList<>();
            for (UUID vacancyId : vacancyIds) {
                assignmentIds.addAll(jdbc.queryForList("SELECT id FROM vacancy_application WHERE vacancy_id = ?",
                        UUID.class, vacancyId));
            }
            awaitPublicationsAttempted(assignmentIds);
            for (UUID assignmentId : assignmentIds) {
                jdbc.update("DELETE FROM event_publication WHERE serialized_event LIKE ?", "%" + assignmentId + "%");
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
            }
            for (UUID companyId : companyIds) {
                jdbc.update("DELETE FROM payroll_worker_month WHERE company_id = ?", companyId);
                jdbc.update("DELETE FROM payroll_month_close WHERE company_id = ?", companyId);
            }
            for (UUID vacancyId : vacancyIds) {
                String assignments = "(SELECT id FROM vacancy_application WHERE vacancy_id = ?)";
                jdbc.update("DELETE FROM attendance WHERE vacancy_application_id IN " + assignments, vacancyId);
                jdbc.update("DELETE FROM leave_application WHERE vacancy_application_id IN " + assignments, vacancyId);
            }
            for (UUID workerId : workerIds) {
                jdbc.update("DELETE FROM worker_deduction WHERE worker_id = ?", workerId);
                jdbc.update("DELETE FROM worker_el_balance WHERE worker_id = ?", workerId);
            }
            for (UUID vacancyId : vacancyIds) {
                jdbc.update("DELETE FROM payroll_exit_release WHERE vacancy_application_id IN "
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
        } finally {
            workerIds.clear();
            vacancyIds.clear();
        }
    }

    /** Deletes the class's master data and companies, newest first; anything still referenced is only logged. */
    void deleteMasterData() {
        if (skillCategoryId != null) {
            bestEffort("DELETE FROM minimum_wage_rate WHERE skill_category_id = ?", skillCategoryId);
        }
        for (UUID companyId : companyIds) {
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
        companyIds.clear();
    }

    private void bestEffort(String sql, UUID id) {
        try {
            jdbc.update(sql, id);
        } catch (RuntimeException e) {
            log.warn("Test clean-up left a row behind ({} with {}): {}", sql, id, e.getMessage());
        }
    }

    // ================================================================================================= helpers

    /** {@code time} IST on {@code date}, as a JDBC-friendly timestamp with offset. */
    static OffsetDateTime at(LocalDate date, LocalTime time) {
        return date.atTime(time).atZone(IST).toOffsetDateTime();
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String uniqueMobile() {
        return "9" + String.format("%09d", ThreadLocalRandom.current().nextInt(1_000_000_000));
    }
}
