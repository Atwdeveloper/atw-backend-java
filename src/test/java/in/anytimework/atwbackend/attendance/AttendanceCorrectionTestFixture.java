package in.anytimework.atwbackend.attendance;

import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.attendance.jobs.application.SweepOutcome;
import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import static org.awaitility.Awaitility.await;

/**
 * Builds and removes the data of the attendance correction integration tests (payroll redesign step 2a-2):
 * {@code AttendanceCorrectionIntegrationTest}, {@code AttendanceCorrectionRefusalsIntegrationTest} and
 * {@code AttendanceCorrectionConcurrencyIntegrationTest}. Shaped like {@code SalaryReleaseTestFixture} and payroll's
 * {@code CreditTestFixture}.
 *
 * <p><b>What it creates, and how.</b> A company, a worker and a published vacancy with the worker directly assigned go
 * through the real services an admin uses. Only what a real service always stamps with "today" is then moved with plain
 * SQL: the vacancy's dates, the day its pay terms start and the day the worker joined (midnight IST on the start date).
 * Every vacancy runs 09:00-18:00 with an unpaid one-hour lunch and Sunday off. Attendance rows and the decisions about
 * them are inserted directly, as attendance would have saved them; the days are then credited by the real walk
 * ({@link #sweep}), so each correction starts from credits payroll really made.</p>
 *
 * <p><b>Master data</b> (three super-admins - the maker, the checker and a second checker - an industry, a skill
 * category, a designation and a minimum wage of 300 a day) is created once per test class ({@link #createMasterData()})
 * and removed by {@link #deleteMasterData()}, with the companies the class made. Each test's workers, vacancies,
 * attendance, credits, correction headers and month closes are deleted by {@link #cleanUp()}.</p>
 *
 * <p>The tests commit to the shared local {@code atw_test} database instead of rolling back (the listeners and the
 * walk run in transactions of their own), and delete their own rows afterwards. The database password comes from the
 * test profile's configuration, as in every other integration test.</p>
 */
final class AttendanceCorrectionTestFixture {

    private static final Logger log = LoggerFactory.getLogger(AttendanceCorrectionTestFixture.class);

    /** India Standard Time: the application clock's zone. Every attendance and payroll date is an IST date. */
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final LocalTime SHIFT_START = LocalTime.of(9, 0);
    static final LocalTime SHIFT_END = LocalTime.of(18, 0);
    private static final int LUNCH_MINUTES = 60;
    private static final BigDecimal MIN_DAILY_WAGE = new BigDecimal("300.00");
    private static final LocalDate WORKER_DATE_OF_BIRTH = LocalDate.of(1990, 5, 15);
    /** A company's own attendance setting starts here: before every day the tests use. */
    private static final LocalDate SETTING_FROM = LocalDate.of(2026, 1, 1);
    private static final Duration PUBLICATIONS_TIMEOUT = Duration.ofSeconds(30);

    /** October 2026: Thursday the 1st, Saturday the 3rd, Sunday the 4th (a week-off), Monday the 5th. */
    static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    static final LocalDate OCT_3 = LocalDate.of(2026, 10, 3);
    static final LocalDate OCT_4 = LocalDate.of(2026, 10, 4);
    static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    static final LocalDate OCT_6 = LocalDate.of(2026, 10, 6);
    static final LocalDate OCT_7 = LocalDate.of(2026, 10, 7);
    static final LocalDate OCT_8 = LocalDate.of(2026, 10, 8);
    static final LocalDate OCT_31 = LocalDate.of(2026, 10, 31);

    private static final RowMapper<CreditRow> CREDIT_ROW = (rs, rowNum) -> new CreditRow(
            rs.getObject("id", UUID.class), rs.getObject("credit_date", LocalDate.class), rs.getString("credit_type"),
            rs.getString("status"), rs.getString("release_kind"), rs.getObject("payroll_month", LocalDate.class),
            rs.getBigDecimal("gross_amount"), rs.getObject("overtime_minutes", Integer.class),
            rs.getObject("corrects_credit_id", UUID.class), rs.getObject("payroll_correction_id", UUID.class));

    private static final RowMapper<DayRow> DAY_ROW = (rs, rowNum) -> new DayRow(rs.getObject("id", UUID.class),
            rs.getObject("attendance_date", LocalDate.class), rs.getString("status"), rs.getString("entry_method"),
            instantOrNull(rs, "check_in_at"), instantOrNull(rs, "check_out_at"),
            rs.getObject("overtime_minutes", Integer.class), rs.getBigDecimal("units_completed"),
            rs.getObject("recorded_by_admin_id", UUID.class), rs.getBoolean("check_out_prefilled"));

    private static final RowMapper<Decision> DECISION = (rs, rowNum) -> new Decision(rs.getObject("id", UUID.class),
            rs.getString("subject"), rs.getString("status"), rs.getObject("requested_by_admin_id", UUID.class),
            rs.getObject("decided_by_admin_id", UUID.class), rs.getObject("requested_minutes", Integer.class),
            rs.getObject("approved_minutes", Integer.class), rs.getBigDecimal("requested_units"),
            rs.getBigDecimal("approved_units"), rs.getString("reject_reason"),
            rs.getObject("superseded_at") == null);

    private static final RowMapper<CorrectionHeader> HEADER = (rs, rowNum) -> new CorrectionHeader(
            rs.getObject("id", UUID.class), rs.getObject("attendance_approval_id", UUID.class),
            rs.getObject("credit_date", LocalDate.class), rs.getString("reason"),
            rs.getObject("requested_by_admin_id", UUID.class), rs.getObject("approved_by_admin_id", UUID.class),
            rs.getBoolean("self_approved"), rs.getString("fingerprint"), rs.getString("change_summary"));

    private static final RowMapper<Adjustment> ADJUSTMENT = (rs, rowNum) -> new Adjustment(
            rs.getString("field_name"), rs.getString("old_value"), rs.getString("new_value"),
            rs.getObject("changed_by_admin_id", UUID.class), rs.getString("reason"));

    private final JdbcTemplate jdbc;
    private final AdminUserRepository adminUsers;
    private final PasswordEncoder passwordEncoder;
    private final JwtAuthenticationConverter jwtAuthenticationConverter;
    private final PlatformTransactionManager transactionManager;
    private final IndustryService industryService;
    private final SkillCategoryService skillCategoryService;
    private final DesignationService designationService;
    private final MinimumWageRateRepository minimumWageRateRepository;
    private final GeographyLookupService geography;
    private final CompanyService companyService;
    private final WorkerService workerService;
    private final VacancyService vacancyService;
    private final VacancyApplicationService applications;
    private final PayrollCreditSweepService sweepService;

    private UUID makerId;
    private UUID checkerId;
    private UUID secondCheckerId;
    private UUID industryId;
    private UUID skillCategoryId;
    private UUID designationId;
    private UUID stateId;
    private UUID cityId;
    private final List<UUID> companyIds = new ArrayList<>();

    /** What the current test created; {@link #cleanUp()} deletes it and forgets it. */
    private final Set<UUID> workerIds = new LinkedHashSet<>();
    private final Set<UUID> vacancyIds = new LinkedHashSet<>();

    AttendanceCorrectionTestFixture(ApplicationContext context) {
        this.jdbc = context.getBean(JdbcTemplate.class);
        this.adminUsers = context.getBean(AdminUserRepository.class);
        this.passwordEncoder = context.getBean(PasswordEncoder.class);
        this.jwtAuthenticationConverter = context.getBean(JwtAuthenticationConverter.class);
        this.transactionManager = context.getBean(PlatformTransactionManager.class);
        this.industryService = context.getBean(IndustryService.class);
        this.skillCategoryService = context.getBean(SkillCategoryService.class);
        this.designationService = context.getBean(DesignationService.class);
        this.minimumWageRateRepository = context.getBean(MinimumWageRateRepository.class);
        this.geography = context.getBean(GeographyLookupService.class);
        this.companyService = context.getBean(CompanyService.class);
        this.workerService = context.getBean(WorkerService.class);
        this.vacancyService = context.getBean(VacancyService.class);
        this.applications = context.getBean(VacancyApplicationService.class);
        this.sweepService = context.getBean(PayrollCreditSweepService.class);
    }

    // ================================================================================================ the records

    /** A company and the address its vacancies are at. */
    record Company(UUID id, UUID addressId) {
    }

    /** One worker's assignment to one vacancy. */
    record Assignment(UUID applicationId, UUID vacancyId, UUID workerId, UUID companyId) {
    }

    /**
     * One saved {@code payroll_credit} row, read back with plain SQL: an original (DAY, SALARY_DAY, OVERTIME,
     * WEEK_OFF_WORK) or a CORRECTION, which names the original it corrects and the correction header it belongs to.
     */
    record CreditRow(UUID id, LocalDate date, String type, String status, String releaseKind, LocalDate payrollMonth,
                     BigDecimal gross, Integer overtimeMinutes, UUID correctsCreditId, UUID payrollCorrectionId) {
    }

    /** One attendance row as it is stored (the times as instants). */
    record DayRow(UUID id, LocalDate date, String status, String entryMethod, Instant checkInAt, Instant checkOutAt,
                  Integer overtimeMinutes, BigDecimal unitsCompleted, UUID recordedByAdminId,
                  boolean checkOutPrefilled) {
    }

    /** One {@code attendance_approval} row: a decision about a day, or a correction request. */
    record Decision(UUID id, String subject, String status, UUID requestedBy, UUID decidedBy, Integer requestedMinutes,
                    Integer approvedMinutes, BigDecimal requestedUnits, BigDecimal approvedUnits, String rejectReason,
                    boolean current) {
    }

    /** One {@code payroll_correction} header: what an approved correction request posted. */
    record CorrectionHeader(UUID id, UUID attendanceApprovalId, LocalDate creditDate, String reason, UUID requestedBy,
                            UUID approvedBy, boolean selfApproved, String fingerprint, String changeSummary) {
    }

    /** One {@code attendance_adjustment} row: a field a correction changed, with its old and new value. */
    record Adjustment(String fieldName, String oldValue, String newValue, UUID changedBy, String reason) {
    }

    // ============================================================================================= master data

    /** Creates the data every test of a class shares; its minimum wage applies from 2020 on. */
    void createMasterData() {
        makerId = newSuperAdmin("maker", "Correction IT Maker");
        checkerId = newSuperAdmin("checker", "Correction IT Checker");
        secondCheckerId = newSuperAdmin("checker2", "Correction IT Second Checker");
        industryId = industryService.create(new CreateIndustryRequest("Correction IT Industry " + unique())).id();
        skillCategoryId = skillCategoryService.create(
                new CreateSkillCategoryRequest("Correction IT Category " + unique())).id();
        designationId = designationService.create(new CreateDesignationRequest(
                "Correction IT Designation " + unique(), Set.of(industryId), industryId, skillCategoryId)).id();
        var state = geography.listStates().stream()
                .filter(s -> !geography.listCities(s.id()).isEmpty())
                .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
        stateId = state.id();
        cityId = geography.listCities(stateId).get(0).id();
        minimumWageRateRepository.saveAndFlush(new MinimumWageRate(stateId, skillCategoryId, MIN_DAILY_WAGE,
                LocalDate.of(2020, 1, 1)));
    }

    private UUID newSuperAdmin(String role, String fullName) {
        String name = "correction-it-" + role + "-" + unique();
        return adminUsers.save(new AdminUser(name, name + "@example.com", passwordEncoder.encode("Whatever@123"),
                fullName, null, true, false)).getId();
    }

    /** The super-admin who previews and submits corrections (the maker). */
    UUID makerId() {
        return makerId;
    }

    /** A super-admin other than the maker, who decides the maker's requests (the checker). */
    UUID checkerId() {
        return checkerId;
    }

    /** A third super-admin: the second checker of the concurrency tests. */
    UUID secondCheckerId() {
        return secondCheckerId;
    }

    /** A new ACTIVE company with the platform's attendance settings (overtime Manual, the rest Auto). */
    Company newCompany() {
        CompanyView company = companyService.create(new CreateCompanyCommand("Correction IT Co " + unique(),
                industryId, null, null, List.of(new CompanyAddressInput(CompanyAddressType.REGISTERED_OFFICE, true,
                "1 Correction IT Street", null, stateId, cityId, "302001")), "Owner " + unique(),
                "owner-" + unique() + "@example.com", null));
        companyIds.add(company.id());
        companyService.updateStatus(company.id(), CompanyStatus.ACTIVE, "Correction integration test company");
        return new Company(company.id(), company.addresses().get(0).id());
    }

    /**
     * A new ACTIVE company with its own attendance setting from 1 Jan 2026: a 30-minute grace, these overtime and
     * week-off work modes, late arrival and normal day Auto. A setting saved through the API takes effect the next day
     * only, so the row is put in directly with a past start, as if it had been saved back then.
     */
    Company newCompany(ApprovalMode overtimeMode, ApprovalMode weekOffWorkMode) {
        Company company = newCompany();
        jdbc.update("INSERT INTO attendance_setting (id, company_id, grace_minutes, late_arrival_approval_mode, "
                        + "overtime_approval_mode, week_off_work_approval_mode, normal_day_approval_mode, "
                        + "effective_from) VALUES (?, ?, 30, 'AUTO', ?, ?, 'AUTO', ?)",
                UUID.randomUUID(), company.id(), overtimeMode.name(), weekOffWorkMode.name(), SETTING_FROM);
        return company;
    }

    // =============================================================================================== vacancies

    /** A one-worker vacancy without a trial, Sunday off, from {@code start} to {@code end} (see {@link #assign}). */
    Assignment assign(Company company, VacancyType type, BigDecimal payRate, LocalDate start, LocalDate end,
                      boolean overtimeAllowed) {
        return assign(company, type, payRate, start, end, overtimeAllowed, null, false);
    }

    /** A one-worker vacancy with an unpaid trial of {@code trialHours} hours, no overtime, Sunday off. */
    Assignment assignWithUnpaidTrial(Company company, VacancyType type, BigDecimal payRate, LocalDate start,
                                     LocalDate end, int trialHours) {
        return assign(company, type, payRate, start, end, false, trialHours, false);
    }

    /**
     * Creates, publishes and fills a one-worker vacancy for a new worker, then moves it to [{@code start}, {@code end}]:
     * the vacancy dates, its pay terms period and the day the worker joined (midnight IST on {@code start}). Created
     * with future dates first, as an admin would, and moved afterwards. Overtime Pay, when allowed, starts after its
     * default hour, so overtime counts from 60 minutes past the shift end (more than the 30-minute grace).
     */
    private Assignment assign(Company company, VacancyType type, BigDecimal payRate, LocalDate start, LocalDate end,
                              boolean overtimeAllowed, Integer trialHours, boolean trialPaid) {
        UUID workerId = newWorker();
        LocalDate today = LocalDate.now(IST);
        VacancyView draft = vacancyService.create(new CreateVacancyCommand(company.id(), company.addressId(),
                designationId, type, 1, payRate, today.plusDays(7), today.plusDays(37), SHIFT_START, SHIFT_END,
                LUNCH_MINUTES, false, false, List.of(DayOfWeek.SUNDAY.name()), overtimeAllowed, List.of(), false,
                null, trialHours, trialPaid, false, null));
        vacancyIds.add(draft.id());
        vacancyService.publish(draft.id());
        UUID applicationId = applications.directAssign(draft.id(), workerId, makerId).id();

        jdbc.update("UPDATE vacancy SET start_date = ?, end_date = ? WHERE id = ?", start, end, draft.id());
        jdbc.update("UPDATE vacancy_pay_structure SET effective_from = ? WHERE vacancy_id = ?", start, draft.id());
        jdbc.update("UPDATE vacancy_application SET responded_at = ? WHERE id = ?",
                start.atStartOfDay(IST).toOffsetDateTime(), applicationId);
        return new Assignment(applicationId, draft.id(), workerId, company.id());
    }

    private UUID newWorker() {
        WorkerResponse worker = workerService.create(new CreateWorkerRequest("Correction IT", null,
                "Worker " + unique(), null, Gender.MALE, WORKER_DATE_OF_BIRTH, uniqueMobile(), null, null, null,
                Set.of(designationId), designationId, Set.of(), null));
        workerIds.add(worker.id());
        workerService.activateAfterKycVerified(worker.id());
        return worker.id();
    }

    // ============================================================================================== attendance

    /**
     * A PRESENT day punched online from {@code checkIn} to {@code checkOut} (IST), with these recorded overtime minutes
     * ({@code null} for none) and no decision about it, so final as it is. Returns the row id.
     */
    UUID present(Assignment a, LocalDate date, LocalTime checkIn, LocalTime checkOut, Integer overtimeMinutes) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method, "
                        + "check_in_at, check_out_at, overtime_minutes) "
                        + "VALUES (?, ?, ?, 'PRESENT', 'ONLINE_PUNCH', ?, ?, ?)",
                id, a.applicationId(), date, at(date, checkIn), at(date, checkOut),
                new SqlParameterValue(Types.INTEGER, overtimeMinutes));
        return id;
    }

    /** A PRESENT day whose check-in and check-out were both verified by face. Returns the row id. */
    UUID presentFaceVerified(Assignment a, LocalDate date, LocalTime checkIn, LocalTime checkOut) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method, "
                        + "check_in_at, check_in_face_verified, check_in_face_score, check_out_at, "
                        + "check_out_face_verified, check_out_face_score) "
                        + "VALUES (?, ?, ?, 'PRESENT', 'ONLINE_PUNCH', ?, TRUE, 0.95, ?, TRUE, 0.95)",
                id, a.applicationId(), date, at(date, checkIn), at(date, checkOut));
        return id;
    }

    /**
     * A forgotten check-out the checker approved: checked in at 09:00, its check-out stamped by the system at the shift
     * end (18:00, prefilled), and an APPROVED forgotten check-out decision. Returns the row id.
     */
    UUID approvedForgottenCheckout(Assignment a, LocalDate date) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method, "
                        + "check_in_at, check_out_at, check_out_prefilled) "
                        + "VALUES (?, ?, ?, 'PRESENT', 'ONLINE_PUNCH', ?, ?, TRUE)",
                id, a.applicationId(), date, at(date, SHIFT_START), at(date, SHIFT_END));
        jdbc.update("INSERT INTO attendance_approval (id, attendance_id, subject, status, requested_at, "
                        + "decided_by_admin_id, decided_at) VALUES (?, ?, 'FORGOTTEN_CHECKOUT', 'APPROVED', now(), ?, "
                        + "now())", UUID.randomUUID(), id, checkerId);
        return id;
    }

    /** An unexcused absence the close-out recorded. Returns the row id. */
    UUID absent(Assignment a, LocalDate date) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method) "
                + "VALUES (?, ?, ?, 'ABSENT_UNEXCUSED', 'SYSTEM_DERIVED')", id, a.applicationId(), date);
        return id;
    }

    /**
     * A whole 09:00-18:00 Piece Rate day with {@code units} recorded by the maker and approved in full by the checker
     * (an APPROVED units decision). Returns the row id.
     */
    UUID presentWithApprovedUnits(Assignment a, LocalDate date, BigDecimal units) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method, "
                        + "check_in_at, check_out_at, units_completed, units_recorded_by_admin_id) "
                        + "VALUES (?, ?, ?, 'PRESENT', 'ONLINE_PUNCH', ?, ?, ?, ?)",
                id, a.applicationId(), date, at(date, SHIFT_START), at(date, SHIFT_END), units, makerId);
        jdbc.update("INSERT INTO attendance_approval (id, attendance_id, subject, status, requested_by_admin_id, "
                        + "requested_at, requested_units, approved_units, decided_by_admin_id, decided_at) "
                        + "VALUES (?, ?, 'UNITS', 'APPROVED', ?, now(), ?, ?, ?, now())",
                UUID.randomUUID(), id, makerId, units, units, checkerId);
        return id;
    }

    /** An overtime decision still waiting for an approver, on the minutes recorded. Returns the decision's id. */
    UUID pendingOvertime(UUID attendanceId, int requestedMinutes) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance_approval (id, attendance_id, subject, status, requested_at, "
                + "requested_minutes) VALUES (?, ?, 'OVERTIME', 'PENDING', now(), ?)", id, attendanceId,
                requestedMinutes);
        return id;
    }

    /** An overtime decision the checker approved for {@code approvedMinutes}. Returns the decision's id. */
    UUID approvedOvertime(UUID attendanceId, int requestedMinutes, int approvedMinutes) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance_approval (id, attendance_id, subject, status, requested_at, "
                        + "requested_minutes, approved_minutes, decided_by_admin_id, decided_at) "
                        + "VALUES (?, ?, 'OVERTIME', 'APPROVED', now(), ?, ?, ?, now())",
                id, attendanceId, requestedMinutes, approvedMinutes, checkerId);
        return id;
    }

    /** A leave application for the day, approved silently (nobody decided it, no Earned Leave drawn). */
    void silentlyApprovedLeave(Assignment a, LocalDate date) {
        jdbc.update("INSERT INTO leave_application (id, vacancy_application_id, leave_date, applied_at, status) "
                + "VALUES (?, ?, ?, now(), 'SILENTLY_APPROVED')", UUID.randomUUID(), a.applicationId(), date);
    }

    // ================================================================================================= payroll

    /** The real walk of the assignment (plan §18 AP-5): it credits every final day, in transactions of its own. */
    SweepOutcome sweep(Assignment a) {
        return sweepService.sweepOne(a.applicationId());
    }

    /** The assignment's settled mark (the last day of its unbroken run of settled days); empty while it has none. */
    Optional<LocalDate> settledThrough(Assignment a) {
        return jdbc.query("SELECT settled_through FROM attendance_pay_progress WHERE vacancy_application_id = ?",
                        (rs, rowNum) -> rs.getObject("settled_through", LocalDate.class), a.applicationId())
                .stream().filter(Objects::nonNull).findFirst();
    }

    /** Puts the assignment's settled mark on {@code date} with plain SQL (it must have one already). */
    void moveSettledMark(Assignment a, LocalDate date) {
        int updated = jdbc.update("UPDATE attendance_pay_progress SET settled_through = ? "
                + "WHERE vacancy_application_id = ?", date, a.applicationId());
        if (updated != 1) {
            throw new IllegalStateException("Assignment " + a.applicationId() + " has no settled mark to move");
        }
    }

    /** When payroll finished with the assignment ({@code payroll_settled_at}); {@code null} while it isn't settled. */
    OffsetDateTime payrollSettledAt(Assignment a) {
        return jdbc.queryForObject("SELECT payroll_settled_at FROM vacancy_application WHERE id = ?",
                OffsetDateTime.class, a.applicationId());
    }

    /** Why the assignment ended, or {@code null} while it is still active. */
    String endedReason(Assignment a) {
        return jdbc.queryForObject("SELECT assignment_ended_reason FROM vacancy_application WHERE id = ?",
                String.class, a.applicationId());
    }

    // ================================================================================================= reading

    /** Every credit of the assignment, originals and corrections, oldest day first (by type, then age, within one). */
    List<CreditRow> credits(Assignment a) {
        return jdbc.query("SELECT id, credit_date, credit_type, status, release_kind, payroll_month, gross_amount, "
                + "overtime_minutes, corrects_credit_id, payroll_correction_id FROM payroll_credit "
                + "WHERE vacancy_application_id = ? ORDER BY credit_date, credit_type, created_at, id",
                CREDIT_ROW, a.applicationId());
    }

    /** The assignment's original credits only (every type but CORRECTION). */
    List<CreditRow> originals(Assignment a) {
        return credits(a).stream().filter(c -> !"CORRECTION".equals(c.type())).toList();
    }

    /** The assignment's CORRECTION credits only. */
    List<CreditRow> corrections(Assignment a) {
        return credits(a).stream().filter(c -> "CORRECTION".equals(c.type())).toList();
    }

    /** The one original credit of {@code type} on {@code date}. */
    CreditRow original(Assignment a, LocalDate date, String type) {
        return originals(a).stream().filter(c -> c.date().equals(date) && c.type().equals(type)).findFirst()
                .orElseThrow(() -> new AssertionError("No " + type + " credit on " + date));
    }

    /** The gross of an original and every correction of it: what the day pays for that type now. */
    BigDecimal chainGross(Assignment a, CreditRow original) {
        return credits(a).stream()
                .filter(c -> c.id().equals(original.id()) || original.id().equals(c.correctsCreditId()))
                .map(CreditRow::gross)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * The sum of a credit's earning lines inside the pay rate (6 decimals): for a CORRECTION credit, the change in the
     * pay rate's own earnings. A credit's gross also counts the Benefits paid on top of the pay rate, so an exact amount
     * the pay rate decides (800 x 60/540, 4 units x 25) is asserted on this, as payroll's own tests do.
     */
    BigDecimal insidePayRateOf(UUID creditId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(amount), 0) FROM payroll_credit_earning "
                + "WHERE payroll_credit_id = ? AND inside_pay_rate", BigDecimal.class, creditId);
    }

    /** The correction header the approval of this request posted; empty while nothing was posted. */
    Optional<CorrectionHeader> header(UUID attendanceApprovalId) {
        return jdbc.query("SELECT id, attendance_approval_id, credit_date, reason, requested_by_admin_id, "
                + "approved_by_admin_id, self_approved, fingerprint, change_summary FROM payroll_correction "
                + "WHERE attendance_approval_id = ?", HEADER, attendanceApprovalId).stream().findFirst();
    }

    /** How many correction headers the assignment has. */
    int headerCount(Assignment a) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payroll_correction WHERE vacancy_application_id = ?",
                Integer.class, a.applicationId());
        return count == null ? 0 : count;
    }

    /** The attendance row as stored. */
    DayRow day(UUID attendanceId) {
        return jdbc.queryForObject("SELECT * FROM attendance WHERE id = ?", DAY_ROW, attendanceId);
    }

    /** The assignment's attendance row of {@code date}; empty while it has none. */
    Optional<DayRow> day(Assignment a, LocalDate date) {
        return jdbc.query("SELECT * FROM attendance WHERE vacancy_application_id = ? AND attendance_date = ?",
                DAY_ROW, a.applicationId(), date).stream().findFirst();
    }

    /** One decision or request, whatever its state. */
    Decision decision(UUID approvalId) {
        return jdbc.queryForObject("SELECT * FROM attendance_approval WHERE id = ?", DECISION, approvalId);
    }

    /** The day's current (not superseded) decisions and requests, oldest first. */
    List<Decision> currentDecisions(UUID attendanceId) {
        return jdbc.query("SELECT * FROM attendance_approval WHERE attendance_id = ? AND superseded_at IS NULL "
                + "ORDER BY requested_at, subject", DECISION, attendanceId);
    }

    /** The day's current decision about {@code subject}. */
    Decision currentDecision(UUID attendanceId, String subject) {
        return currentDecisions(attendanceId).stream().filter(d -> d.subject().equals(subject)).findFirst()
                .orElseThrow(() -> new AssertionError("No current " + subject + " decision on " + attendanceId));
    }

    /** The ids of the assignment's pending requests other than corrections (what billing day may approve). */
    List<UUID> pendingRequestsOtherThanCorrections(Assignment a) {
        return jdbc.queryForList("SELECT ap.id FROM attendance_approval ap JOIN attendance at "
                + "ON at.id = ap.attendance_id WHERE at.vacancy_application_id = ? AND ap.status = 'PENDING' "
                + "AND ap.subject <> 'CORRECTION'", UUID.class, a.applicationId());
    }

    /** The fields corrections changed on the day, by field name. */
    List<Adjustment> adjustments(UUID attendanceId) {
        return jdbc.query("SELECT field_name, old_value, new_value, changed_by_admin_id, reason "
                + "FROM attendance_adjustment WHERE attendance_id = ? ORDER BY field_name, created_at",
                ADJUSTMENT, attendanceId);
    }

    // ============================================================================================ who is acting

    /**
     * Runs {@code action} as this admin, signed in the way the API's JWT filter signs one in (a super-admin carries
     * SUPER_ADMIN, anyone else their permission codes), so the controllers' {@code @PreAuthorize} checks and
     * {@code CurrentAdmin} see them. The sign-in belongs to the calling thread only.
     */
    <T> T actingAs(UUID adminId, Supplier<T> action) {
        AdminUser admin = adminUsers.findById(adminId).orElseThrow();
        List<String> authorityCodes = admin.isSuperAdmin() ? List.of("SUPER_ADMIN")
                : adminUsers.findPermissionCodes(adminId);
        Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").claim("sub", adminId.toString())
                .claim("super_admin", admin.isSuperAdmin()).claim("authorities", authorityCodes)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build();
        Authentication authentication = jwtAuthenticationConverter.convert(jwt);
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /**
     * Runs {@code work} in one transaction that is always rolled back, in which every other ACTIVE admin is disabled:
     * the shared database always holds other active super-admins, so this is how a test makes {@code keptActive} the
     * only approvers (plan §18 AS-55). Everything {@code work} writes is rolled back with it, so it must assert inside,
     * through the answers it gets or reads that run in the same transaction (a JPA query flushes first).
     */
    <T> T withOnlyTheseAdminsActive(List<UUID> keptActive, Supplier<T> work) {
        TransactionTemplate rolledBack = new TransactionTemplate(transactionManager);
        return rolledBack.execute(status -> {
            status.setRollbackOnly();
            String placeholders = String.join(", ", Collections.nCopies(keptActive.size(), "?"));
            jdbc.update("UPDATE admin_user SET status = 'DISABLED' WHERE status = 'ACTIVE' AND id NOT IN ("
                    + placeholders + ")", keptActive.toArray());
            return work.get();
        });
    }

    // ================================================================================================ clean-up

    /**
     * Waits (up to 30 seconds) until every listener has attempted every publication about the assignment: the
     * day-credit listener (after a correction's approval, AS-54), the exit listeners (after an auto-exit) all run after
     * their transaction commits.
     */
    void awaitPublicationsAttempted(Assignment a) {
        awaitPublicationsAttempted(List.of(a.applicationId()));
    }

    private void awaitPublicationsAttempted(Collection<UUID> assignmentIds) {
        if (assignmentIds.isEmpty()) {
            return;
        }
        await().atMost(PUBLICATIONS_TIMEOUT).pollInterval(Duration.ofMillis(100)).until(() -> {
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
     * test's assignments, then deletes their publications (a FAILED one would otherwise stay in the shared outbox);
     * then the credits' lines, anomalies, CORRECTION credits (they reference the originals and the headers), the other
     * credits, running totals and eligibility decisions of the test's workers; the correction headers (they reference
     * the correction requests); the month closes of the class's companies; the attendance rows (their decisions,
     * requests and adjustments go with them) and leave; the exit markers, applications, pay terms and vacancies;
     * finally the workers. Payroll rows are deleted strictly (a failure fails the test); a worker that can't be deleted
     * is only logged.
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
                jdbc.update("DELETE FROM payroll_credit WHERE worker_id = ? AND credit_type = 'CORRECTION'", workerId);
                jdbc.update("DELETE FROM payroll_credit WHERE worker_id = ?", workerId);
                jdbc.update("DELETE FROM payroll_running_total WHERE worker_id = ?", workerId);
                jdbc.update("DELETE FROM statutory_eligibility WHERE worker_id = ?", workerId);
            }
            for (UUID assignmentId : assignmentIds) {
                jdbc.update("DELETE FROM payroll_correction WHERE vacancy_application_id = ?", assignmentId);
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

    /** Deletes the class's master data, companies and admins, newest first; anything still referenced is logged. */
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
        for (UUID adminId : new UUID[]{secondCheckerId, checkerId, makerId}) {
            if (adminId != null) {
                bestEffort("DELETE FROM admin_user WHERE id = ?", adminId);
            }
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

    /** {@code time} IST on {@code date}, as the instant the API takes and answers with. */
    static Instant instant(LocalDate date, LocalTime time) {
        return date.atTime(time).atZone(IST).toInstant();
    }

    private static Instant instantOrNull(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String uniqueMobile() {
        return "9" + String.format("%09d", ThreadLocalRandom.current().nextInt(1_000_000_000));
    }
}
