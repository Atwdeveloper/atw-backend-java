package in.anytimework.atwbackend.attendance;

import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceApprovalController;
import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceApprovalQueueController;
import in.anytimework.atwbackend.attendance.leave.api.admin.AdminLeaveApplicationController;
import in.anytimework.atwbackend.attendance.leave.api.admin.dto.AdjustElBalanceRequest;
import in.anytimework.atwbackend.attendance.leave.api.admin.dto.ApplyLeaveRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.ApproveAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceApprovalResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceReportRowResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.BulkRecordManualAttendanceRequest;
import in.anytimework.atwbackend.attendance.leave.api.admin.dto.DecideLeaveRequest;
import in.anytimework.atwbackend.attendance.leave.api.admin.dto.LeaveApplicationResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.ManualAttendanceResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.RecordManualAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.RecordUnitsCompletedRequest;
import in.anytimework.atwbackend.attendance.leave.api.admin.dto.WorkerElBalanceResponse;
import in.anytimework.atwbackend.attendance.application.DayCreditedException;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.EntryMethod;
import in.anytimework.atwbackend.company.api.admin.AdminCompanyController;
import in.anytimework.atwbackend.company.api.admin.dto.CompanyAddressRequest;
import in.anytimework.atwbackend.company.api.admin.dto.CompanyResponse;
import in.anytimework.atwbackend.company.api.admin.dto.CreateCompanyRequest;
import in.anytimework.atwbackend.company.api.admin.dto.UpdateCompanyStatusRequest;
import in.anytimework.atwbackend.company.domain.CompanyAddressType;
import in.anytimework.atwbackend.company.domain.CompanyStatus;
import in.anytimework.atwbackend.document.FileStorageTestConfig;
import in.anytimework.atwbackend.identity.api.role.dto.AdminRoleResponse;
import in.anytimework.atwbackend.identity.api.role.dto.CreateAdminRoleRequest;
import in.anytimework.atwbackend.identity.api.staff.dto.AdminStaffResponse;
import in.anytimework.atwbackend.identity.api.staff.dto.CreateAdminStaffRequest;
import in.anytimework.atwbackend.identity.application.AdminRoleService;
import in.anytimework.atwbackend.identity.application.AdminStaffService;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.kyc.application.WorkerIntakeService;
import in.anytimework.atwbackend.kyc.application.dto.AadhaarOtpChallengeDto;
import in.anytimework.atwbackend.kyc.application.dto.AadhaarVerificationResultDto;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateDesignationRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateIndustryRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateSkillCategoryRequest;
import in.anytimework.atwbackend.masterdata.application.DesignationService;
import in.anytimework.atwbackend.masterdata.application.IndustryService;
import in.anytimework.atwbackend.masterdata.application.SkillCategoryService;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRate;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRateRepository;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.vacancy.api.admin.AdminVacancyApplicationController;
import in.anytimework.atwbackend.vacancy.api.admin.AdminVacancyController;
import in.anytimework.atwbackend.vacancy.api.admin.dto.CreateVacancyRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.DirectAssignWorkerRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyApplicationResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyResponse;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndingService;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.worker.api.admin.dto.CreateWorkerRequest;
import in.anytimework.atwbackend.worker.api.admin.dto.WorkerResponse;
import in.anytimework.atwbackend.worker.application.WorkerService;
import in.anytimework.atwbackend.worker.domain.Gender;
import in.anytimework.atwbackend.worker.domain.WorkerStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

/**
 * Full controller-level coverage (calls the real, Spring-proxied controller bean directly, real Postgres -
 * same convention as {@code AdminVacancyApplicationControllerIntegrationTest}) for {@code
 * AdminAttendanceApprovalController}/{@code AdminLeaveApplicationController}'s core flows (manual entry and the
 * decision it opens, flagging a forgotten check-out, leave applications, EL balance, reports). Deciding those
 * requests (approve, reject, bulk approve) is the approvals queue's since payroll redesign step 1h-2, covered by
 * {@code AdminAttendanceApprovalQueueControllerIntegrationTest}. Authorization ITSELF is covered separately
 * by {@code AdminAttendanceAuthorizationIntegrationTest}; every call here nonetheless runs under a
 * throwaway super-admin {@code actingAs} context (never omitted) - {@code @PreAuthorize} intercepts every
 * proxied bean invocation regardless of whether it reached the controller via an HTTP request or a direct
 * test call, so SOME authenticated context is required even when authorization is not what this file is
 * testing.
 *
 * <p><b>Time.</b> The suite runs on the real clock, at any time of day (India time), and a manual entry must
 * fall inside its shift's check-in window (from {@code EARLIEST_CHECK_IN_HOURS} before the start to the end), on
 * one of the worker's employed days, and never in the future (step 1h-2). So most entries go on a past working day
 * of the everyday 09:00-18:00 shift, two or more days back, when the whole shift is over whatever the hour
 * ({@link #pastWorkingDays}); the forgotten check-out tests place their shift around the time they run
 * ({@link #aShiftStartedAgo}). The services stamp "today" on a new assignment, so the fixture moves the worker's
 * start {@value #EMPLOYED_DAYS_AGO} days back with plain SQL ({@link #backdateEmployment}).</p>
 *
 * <p><b>Maker-checker.</b> A manual entry waits for a DIFFERENT active admin holding {@code attendance.approve},
 * and is self-approved at once when no such admin exists. The shared test database always holds other tests'
 * active super-admins, so the "nobody else could approve" tests disable them inside a transaction that is
 * rolled back ({@link #withOnlyTheseAdminsActive}).</p>
 *
 * <p><b>Credits (payroll redesign step 1h-3).</b> A day is credited as soon as it is final: the change that leaves a
 * worked day final (here approving its manual entry, or its units) publishes it, and the day-credit listener credits it
 * after the commit, asynchronously (plan §18 AP-4). A test that reads credits first waits for the listener
 * ({@link CreditPublications}); a week-off nobody worked is paid only by the walk, which a test runs for its own
 * assignment ({@code PayrollCreditSweepService#sweepOne}, AP-3). After each test the credits of its own assignments are
 * deleted once the listener is done with them ({@link #deleteTheCreditsOfThisTestsAssignments}); the rest of the
 * fixture stays.</p>
 *
 * <p>The ONLINE check-in/check-out controller ({@code AdminAttendanceController}) has its own, separate
 * {@code AdminAttendanceControllerIntegrationTest} - the two classes were originally given the same name by
 * two concurrently-running build agents (one per controller), which silently collided on disk; this class
 * was renamed to match the controller it actually exercises.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(FileStorageTestConfig.class)
class AdminAttendanceApprovalControllerIntegrationTest {

    private static final String FIXED_DEV_OTP = "123456";

    /** The everyday fixture's shift (Sunday off). */
    private static final LocalTime SHIFT_START = LocalTime.of(9, 0);
    private static final LocalTime SHIFT_END = LocalTime.of(18, 0);
    /** Out an hour before the shift end: a plain day, no overtime. */
    private static final LocalTime PLAIN_CHECK_OUT = LocalTime.of(17, 0);
    /** Every shift here is nine hours long, like 09:00-18:00. */
    private static final int SHIFT_HOURS = 9;
    /** How many days ago the fixture's worker started (see {@link #backdateEmployment}). */
    private static final int EMPLOYED_DAYS_AGO = 10;

    /** Dates in attendance messages: "d MMM yyyy" in English, like {@code AttendanceService.DATE}. */
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    // The refusals of a credited day (plan §18 AP-6: 422, code DAY_CREDITED; %s is the day) and of an assignment whose
    // pay is settled (AP-1), copied word for word from CreditedDayLock, which is package-private.
    private static final String ENTRY_LOCKED = "The shift of %s is already credited to payroll, so its attendance is "
            + "locked and can't be entered again. Overtime or week-off work still waiting for a decision can be "
            + "approved (overtime with fewer minutes) or rejected; to change anything else, send a correction request "
            + "for the day.";
    private static final String PAID_DAY_OFF_LOCKED = "The week-off of %s is already credited to payroll as a paid day "
            + "off, so attendance can't be entered for it. To record work on it, send a correction request for the "
            + "day.";
    private static final String UNITS_LOCKED = "The shift of %s is already credited to payroll with its approved "
            + "units, so units can't be recorded again. To change the count, send a correction request for the day.";
    private static final String SETTLED = "This assignment's pay is settled, so attendance can't be entered or changed "
            + "here any more. A day already credited to payroll can still be corrected with a correction request.";

    @Autowired
    private AdminAttendanceApprovalController attendanceController;
    @Autowired
    private AdminAttendanceApprovalQueueController approvalQueueController;
    @Autowired
    private AdminLeaveApplicationController leaveController;
    @Autowired
    private in.anytimework.atwbackend.attendance.leave.application.LeaveLookup leaveLookup;
    @Autowired
    private AdminVacancyApplicationController vacancyApplicationController;
    @Autowired
    private AdminVacancyController vacancyController;
    @Autowired
    private AdminCompanyController companyController;
    @Autowired
    private IndustryService industryService;
    @Autowired
    private DesignationService designationService;
    @Autowired
    private SkillCategoryService skillCategoryService;
    @Autowired
    private MinimumWageRateRepository minimumWageRateRepository;
    @Autowired
    private GeographyLookupService geography;
    @Autowired
    private WorkerService workerService;
    @Autowired
    private WorkerIntakeService intakeService;
    @Autowired
    private PayrollSettingLookup payrollSettings;
    @Autowired
    private PayrollCreditSweepService sweepService;
    @Autowired
    private VacancyAssignmentEndingService assignmentEnding;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private AdminRoleService roleService;
    @Autowired
    private AdminStaffService staffService;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private Clock clock;

    /** The assignments this test made ({@link #anAssignmentFixture}): their credits are deleted after it. */
    private final List<AssignmentFixture> fixtures = new ArrayList<>();

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String uniqueMobile() {
        return "9" + String.valueOf(System.nanoTime()).substring(0, 9);
    }

    private static String uniqueAadhaar() {
        return String.valueOf(100000000000L + Math.abs(UUID.randomUUID().getMostSignificantBits() % 899999999999L));
    }

    // ---- time -------------------------------------------------------------------------------------

    /** {@code time} on {@code date} in the application clock's zone (India time). */
    private Instant at(LocalDate date, LocalTime time) {
        return date.atTime(time).atZone(clock.getZone()).toInstant();
    }

    /**
     * {@code count} different past working days (not Sunday, the fixture's week-off), newest first, starting two
     * days back: the whole 09:00-18:00 shift of each is over whatever the time of day, and every one is inside the
     * {@value #EMPLOYED_DAYS_AGO} employed days.
     */
    private List<LocalDate> pastWorkingDays(int count) {
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate day = LocalDate.now(clock).minusDays(2); days.size() < count; day = day.minusDays(1)) {
            if (day.getDayOfWeek() != DayOfWeek.SUNDAY) {
                days.add(day);
            }
        }
        return days;
    }

    private LocalDate aPastWorkingDay() {
        return pastWorkingDays(1).getFirst();
    }

    /** The newest Sunday (the everyday fixture's week-off) two or more days back: its whole shift is over. */
    private LocalDate aPastSunday() {
        return LocalDate.now(clock).minusDays(2).with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY));
    }

    /**
     * A {@value #SHIFT_HOURS}-hour shift placed around the time the test runs: it started {@code ago} before now
     * (India time, to the minute). Its {@code date} is the day it starts - the day its attendance belongs to, also
     * when it crosses midnight.
     */
    private Shift aShiftStartedAgo(Duration ago) {
        ZonedDateTime start = ZonedDateTime.now(clock).minus(ago).truncatedTo(ChronoUnit.MINUTES);
        ZonedDateTime end = start.plusHours(SHIFT_HOURS);
        return new Shift(start.toLocalDate(), start.toLocalTime(), end.toLocalTime(), start.toInstant(), end.toInstant());
    }

    /** A shift going on now: it started an hour ago. */
    private Shift aShiftGoingOnNow() {
        return aShiftStartedAgo(Duration.ofHours(1));
    }

    /**
     * A shift that ended half an hour ago: past its end, and well before its forgotten check-out cut-off (at least
     * one hour after the end, plan §18 AL-10), so an entry may still leave the day without a check-out.
     */
    private Shift aShiftThatJustEnded() {
        return aShiftStartedAgo(Duration.ofHours(SHIFT_HOURS).plusMinutes(30));
    }

    /** One shift's times; {@code startAt}/{@code endAt} are the instants of the shift of {@code date}. */
    private record Shift(LocalDate date, LocalTime start, LocalTime end, Instant startAt, Instant endAt) {
    }

    // ---- admins -----------------------------------------------------------------------------------

    /** Copied from {@code AdminVacancyApplicationAuthorizationIntegrationTest.actingAs} - see that class's own Javadoc. */
    private <T> T actingAs(UUID adminId, Supplier<T> action) {
        AdminUser admin = adminUsers.findById(adminId).orElseThrow();
        List<String> authorityCodes = admin.isSuperAdmin() ? List.of("SUPER_ADMIN") : adminUsers.findPermissionCodes(adminId);
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .claim("sub", adminId.toString())
                .claim("super_admin", admin.isSuperAdmin())
                .claim("authorities", authorityCodes)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        Authentication authentication = jwtAuthenticationConverter.convert(jwt);
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private UUID createSuperAdminActor() {
        AdminUser superAdmin = adminUsers.save(new AdminUser("attendance-it-actor-" + unique(),
                "attendance-it-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false));
        return superAdmin.getId();
    }

    /** An ACTIVE staff admin (not a super-admin) holding exactly these permissions - copied from {@code AdminAttendanceAuthorizationIntegrationTest}. */
    private UUID createStaffWithPermissions(String... codes) {
        UUID setupActor = createSuperAdminActor();
        AdminRoleResponse role = actingAs(setupActor, () -> roleService.create(
                new CreateAdminRoleRequest("Attendance IT Role " + unique(), null, List.of(codes)), "127.0.0.1", "JUnit"));
        AdminStaffResponse staff = actingAs(setupActor, () -> staffService.create(
                new CreateAdminStaffRequest(null, "attendance-it-staff-" + unique() + "@example.com", "Staff Approver", null,
                        List.of(role.id())), "127.0.0.1", "JUnit"));
        return staff.id();
    }

    /**
     * Runs {@code work} as if the given admins were the only ACTIVE admins. The shared test database always holds
     * other tests' active super-admins, any of whom could approve, so "nobody else could approve" (MS §7.4) can't
     * happen in it for real. Here every other ACTIVE admin is disabled first, inside one transaction that is rolled
     * back at the end: nothing is committed, the work included (the services join this transaction).
     */
    private <T> T withOnlyTheseAdminsActive(List<UUID> keptActive, Supplier<T> work) {
        TransactionTemplate rolledBack = new TransactionTemplate(transactionManager);
        return rolledBack.execute(status -> {
            status.setRollbackOnly();
            String placeholders = String.join(", ", Collections.nCopies(keptActive.size(), "?"));
            jdbc.update("UPDATE admin_user SET status = 'DISABLED' WHERE status = 'ACTIVE' AND id NOT IN ("
                    + placeholders + ")", keptActive.toArray());
            return work.get();
        });
    }

    // ---- fixture: a real ACCEPTED vacancy_application -----------------------------------------------

    private record AssignmentFixture(UUID vacancyId, UUID vacancyApplicationId, UUID workerId, UUID companyId) {
    }

    /** The everyday fixture: the 09:00-18:00 shift, Sunday off. */
    private AssignmentFixture anAssignmentFixture(UUID actor) {
        return anAssignmentFixture(actor, SHIFT_START, SHIFT_END, DayOfWeek.SUNDAY);
    }

    /**
     * A day the everyday fixture works, {@code days} from today (the Monday after, when that is its Sunday off): a
     * leave on a week-off draws no Earned Leave (plan §18 AQ-11), so a test that counts EL days must not land on one.
     */
    private LocalDate aWorkingDayIn(int days) {
        LocalDate day = LocalDate.now(clock).plusDays(days);
        return day.getDayOfWeek() == DayOfWeek.SUNDAY ? day.plusDays(1) : day;
    }

    /** The everyday shift and week-off on a PIECE_RATE vacancy paying 25.00 a unit. */
    private AssignmentFixture aPieceRateAssignmentFixture(UUID actor) {
        return anAssignmentFixture(actor, VacancyType.PIECE_RATE, new BigDecimal("25.00"), SHIFT_START, SHIFT_END,
                DayOfWeek.SUNDAY);
    }

    /** A fixture working {@code shift}'s hours, whose week-off is never the shift's own day. */
    private AssignmentFixture anAssignmentFixture(UUID actor, Shift shift) {
        return anAssignmentFixture(actor, shift.start(), shift.end(), shift.date().plusDays(3).getDayOfWeek());
    }

    /** A SALARY fixture, 20000.00 a month. */
    private AssignmentFixture anAssignmentFixture(UUID actor, LocalTime shiftStart, LocalTime shiftEnd, DayOfWeek weekOff) {
        return anAssignmentFixture(actor, VacancyType.SALARY, new BigDecimal("20000.00"), shiftStart, shiftEnd,
                weekOff);
    }

    /**
     * A published vacancy of {@code type} (a paid 30-minute lunch, no overtime) with one ACTIVE worker directly
     * assigned, employed since {@value #EMPLOYED_DAYS_AGO} days ago. Transport safety is confirmed because a shift
     * placed around the time the suite runs may be a night shift, which publish refuses without it. Kept in
     * {@link #fixtures} for the clean-up after the test.
     */
    private AssignmentFixture anAssignmentFixture(UUID actor, VacancyType type, BigDecimal payRate,
                                                  LocalTime shiftStart, LocalTime shiftEnd, DayOfWeek weekOff) {
        AssignmentFixture fixture = actingAs(actor, () -> {
            UUID industryId = industryService.create(new CreateIndustryRequest("Attendance IT Industry " + unique())).id();
            UUID skillCategoryId = skillCategoryService.create(new CreateSkillCategoryRequest("Attendance IT Category " + unique())).id();
            UUID designationId = designationService.create(new CreateDesignationRequest("Attendance IT Designation " + unique(),
                    Set.of(industryId), industryId, skillCategoryId)).id();
            var stateCity = geography.listStates().stream()
                    .filter(s -> !geography.listCities(s.id()).isEmpty())
                    .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
            UUID cityId = geography.listCities(stateCity.id()).get(0).id();
            minimumWageRateRepository.saveAndFlush(new MinimumWageRate(stateCity.id(), skillCategoryId,
                    new BigDecimal("650.00"), LocalDate.of(2020, 1, 1)));

            CompanyAddressRequest address = new CompanyAddressRequest(CompanyAddressType.REGISTERED_OFFICE, true,
                    "1 Attendance IT Street", null, stateCity.id(), cityId, "302001");
            CompanyResponse company = companyController.create(new CreateCompanyRequest("Attendance IT Co " + unique(),
                    industryId, null, null, List.of(address), "Owner " + unique(), "owner-" + unique() + "@example.com", null)).data();
            companyController.updateStatus(company.id(), new UpdateCompanyStatusRequest(CompanyStatus.ACTIVE, null));
            UUID addressId = company.addresses().get(0).id();

            LocalDate startDate = LocalDate.now(clock).plusDays(7);
            CreateVacancyRequest createRequest = new CreateVacancyRequest(company.id(), addressId, designationId,
                    type, 5, payRate, startDate, startDate.plusMonths(6),
                    shiftStart, shiftEnd, 30, true, true, Set.of(weekOff), false, List.of(), true, null, null, false, true, null);
            VacancyResponse draft = vacancyController.create(createRequest).data();
            VacancyResponse published = vacancyController.publish(draft.id()).data();

            AadhaarOtpChallengeDto challenge = intakeService.sendAadhaarOtp(uniqueAadhaar(), true, UUID.randomUUID().toString());
            AadhaarVerificationResultDto result = intakeService.verifyAadhaarOtp(challenge.verificationId(), FIXED_DEV_OTP);
            WorkerResponse worker = workerService.create(new CreateWorkerRequest("Attendance IT", null, "Worker " + unique(), null,
                    Gender.MALE, null, uniqueMobile(), null, null, null, Set.of(designationId), designationId, Set.of(),
                    result.verificationId()));
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertThat(workerService.get(worker.id()).status()).isEqualTo(WorkerStatus.ACTIVE));

            VacancyApplicationResponse application = vacancyApplicationController
                    .directAssign(published.id(), new DirectAssignWorkerRequest(worker.id())).data();
            return new AssignmentFixture(published.id(), application.id(), worker.id(), company.id());
        });
        fixtures.add(fixture);
        backdateEmployment(fixture, LocalDate.now(clock).minusDays(EMPLOYED_DAYS_AGO));
        return fixture;
    }

    /**
     * Moves the assignment's start back to {@code start} with plain SQL, the way {@code CreditTestFixture} does: the
     * services always stamp "today" (the vacancy starts in a week, the worker joins now), but a manual entry must fall
     * on one of the worker's employed days. Moved: the vacancy's start date, the day its locked pay terms start, and
     * the day the worker joined.
     */
    private void backdateEmployment(AssignmentFixture fixture, LocalDate start) {
        jdbc.update("UPDATE vacancy SET start_date = ? WHERE id = ?", start, fixture.vacancyId());
        jdbc.update("UPDATE vacancy_pay_structure SET effective_from = ? WHERE vacancy_id = ?", start, fixture.vacancyId());
        jdbc.update("UPDATE vacancy_application SET responded_at = ? WHERE id = ?",
                start.atStartOfDay(clock.getZone()).toOffsetDateTime(), fixture.vacancyApplicationId());
    }

    // ---- small helpers ----------------------------------------------------------------------------

    private ManualAttendanceResponse recordEntry(UUID admin, AssignmentFixture fixture, LocalDate day, Instant checkInAt,
                                                 Instant checkOutAt) {
        return actingAs(admin, () -> attendanceController.recordManualAttendance(new RecordManualAttendanceRequest(
                fixture.vacancyApplicationId(), day, checkInAt, checkOutAt)).data());
    }

    /** A plain 09:00-17:00 day on the everyday shift. */
    private ManualAttendanceResponse recordPlainDay(UUID admin, AssignmentFixture fixture, LocalDate day) {
        return recordEntry(admin, fixture, day, at(day, SHIFT_START), at(day, PLAIN_CHECK_OUT));
    }

    /** The day's current decision of {@code subject} (the response's {@code row.approvals}). */
    private static AttendanceApprovalResponse currentDecision(ManualAttendanceResponse response, ApprovalSubject subject) {
        return response.row().approvals().stream().filter(a -> a.subject() == subject).findFirst()
                .orElseThrow(() -> new AssertionError("The day has no current " + subject + " decision"));
    }

    /** One payroll credit of the test's own assignment, as the day-credit listener or the walk saved it. */
    private record Credit(String type, String status, LocalDate payrollMonth, UUID attendanceId) {
    }

    /** The assignment's credits for the work date {@code date}, by type. */
    private List<Credit> creditsOn(AssignmentFixture fixture, LocalDate date) {
        return jdbc.query("SELECT credit_type, status, payroll_month, attendance_id FROM payroll_credit "
                        + "WHERE vacancy_application_id = ? AND credit_date = ? ORDER BY credit_type",
                (rs, rowNum) -> new Credit(rs.getString("credit_type"), rs.getString("status"),
                        rs.getObject("payroll_month", LocalDate.class), rs.getObject("attendance_id", UUID.class)),
                fixture.vacancyApplicationId(), date);
    }

    /**
     * Waits until the day-credit listener has handled every day of {@code fixture} made final so far (it credits a day
     * after the commit that made it final, asynchronously: plan §18 AP-4), and checks that none failed.
     */
    private void awaitTheCredits(AssignmentFixture fixture) {
        CreditPublications.awaitAttempted(jdbc, fixture.vacancyApplicationId());
        assertThat(CreditPublications.failed(jdbc, List.of(fixture.vacancyApplicationId())))
                .as("credit publications that failed").isZero();
    }

    /** Checks a credited day's refusal (plan §18 AP-6): HTTP 422 with its own error code, DAY_CREDITED. */
    private void refusedAsCredited(DayCreditedException refusal) {
        assertThat(refusal.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(refusal.getCode()).isEqualTo(DayCreditedException.DAY_CREDITED);
    }

    /**
     * Deletes what payroll credited for this test's own assignments, once the day-credit listener is done with them:
     * the credits with their lines, the workers' running totals, anomalies and statutory eligibility, and the
     * assignments' credit publications. Everything else of the fixture stays, like every other integration test's.
     */
    @AfterEach
    void deleteTheCreditsOfThisTestsAssignments() {
        try {
            CreditPublications.awaitAttempted(jdbc,
                    fixtures.stream().map(AssignmentFixture::vacancyApplicationId).toList());
        } finally {
            fixtures.forEach(this::deleteCredits);
        }
    }

    private void deleteCredits(AssignmentFixture fixture) {
        UUID workerId = fixture.workerId();
        String credits = "(SELECT id FROM payroll_credit WHERE worker_id = ?)";
        jdbc.update("DELETE FROM payroll_credit_earning WHERE payroll_credit_id IN " + credits, workerId);
        jdbc.update("DELETE FROM payroll_credit_statutory WHERE payroll_credit_id IN " + credits, workerId);
        jdbc.update("DELETE FROM payroll_credit_deduction WHERE payroll_credit_id IN " + credits, workerId);
        jdbc.update("DELETE FROM payroll_anomaly WHERE worker_id = ?", workerId);
        jdbc.update("DELETE FROM payroll_credit WHERE worker_id = ?", workerId);
        jdbc.update("DELETE FROM payroll_running_total WHERE worker_id = ?", workerId);
        jdbc.update("DELETE FROM statutory_eligibility WHERE worker_id = ?", workerId);
        jdbc.update("DELETE FROM event_publication WHERE listener_id = ? AND serialized_event LIKE ?",
                CreditPublications.LISTENER_ID, "%" + fixture.vacancyApplicationId() + "%");
    }

    // =================================================================================================
    // manual entry
    // =================================================================================================

    @Test
    void recordManualAttendance_happyPath_createsPresentRow() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);
        LocalDate day = aPastWorkingDay();
        Instant checkIn = at(day, SHIFT_START);
        Instant checkOut = at(day, PLAIN_CHECK_OUT);

        ManualAttendanceResponse response = recordEntry(actor, fixture, day, checkIn, checkOut);

        assertThat(response.row().vacancyApplicationId()).isEqualTo(fixture.vacancyApplicationId());
        assertThat(response.row().attendanceDate()).isEqualTo(day);
        assertThat(response.row().status()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(response.row().entryMethod()).isEqualTo(EntryMethod.MANUAL);
        assertThat(response.row().checkInAt()).isEqualTo(checkIn);
        assertThat(response.row().checkOutAt()).isEqualTo(checkOut);
        assertThat(response.row().overtimeMinutes()).isNull();
        assertThat(response.recordedBy().id()).isEqualTo(actor);
        assertThat(response.row().approvals()).extracting(AttendanceApprovalResponse::subject)
                .containsExactly(ApprovalSubject.MANUAL_ENTRY);
        AttendanceApprovalResponse entry = currentDecision(response, ApprovalSubject.MANUAL_ENTRY);
        assertThat(entry.requestedBy().id()).isEqualTo(actor);
        assertThat(entry.enteredCheckInAt()).isEqualTo(checkIn);
        assertThat(entry.enteredCheckOutAt()).isEqualTo(checkOut);
        assertThat(response.approvalHistory()).extracting(AttendanceApprovalResponse::id).containsExactly(entry.id());
        assertThat(response.adjustments()).isEmpty();
    }

    @Test
    void recordManualAttendance_outsideTheCheckInWindow_outsideTheEmployedDays_orStillToCome_isRefused() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);
        LocalDate day = aPastWorkingDay();
        int earliestHours = payrollSettings.getNumber(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, day).intValue();
        Instant windowOpens = at(day, SHIFT_START).minus(Duration.ofHours(earliestHours));

        assertThatThrownBy(() -> recordEntry(actor, fixture, day, windowOpens.minus(Duration.ofMinutes(1)), at(day, PLAIN_CHECK_OUT)))
                .as("a minute before the shift's check-in window opens")
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("check-in window");
        assertThatThrownBy(() -> recordEntry(actor, fixture, day, at(day, SHIFT_END), at(day, SHIFT_END.plusHours(1))))
                .as("a check-in at the shift end belongs to no window (plan §18 AN-1)")
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("check-in window");
        LocalDate beforeEmployed = LocalDate.now(clock).minusDays(EMPLOYED_DAYS_AGO + 1);
        assertThatThrownBy(() -> recordEntry(actor, fixture, beforeEmployed, at(beforeEmployed, SHIFT_START),
                at(beforeEmployed, PLAIN_CHECK_OUT)))
                .as("a day before the worker started")
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("outside this assignment's working days");
        assertThatThrownBy(() -> recordEntry(actor, fixture, day, at(day, SHIFT_START), clock.instant().plus(Duration.ofHours(1))))
                .as("a check-out still to come")
                .isInstanceOf(ValidationException.class);

        ManualAttendanceResponse atTheOpening = recordEntry(actor, fixture, day, windowOpens, at(day, PLAIN_CHECK_OUT));

        assertThat(atTheOpening.row().checkInAt()).as("the window's first minute is inside it").isEqualTo(windowOpens);
    }

    @Test
    void recordManualAttendance_anotherActiveApproverExists_waitsForTheirDecision() {
        UUID maker = createSuperAdminActor();
        createStaffWithPermissions("attendance.approve"); // the other, ACTIVE admin who can decide it
        AssignmentFixture fixture = anAssignmentFixture(maker);

        ManualAttendanceResponse recorded = recordPlainDay(maker, fixture, aPastWorkingDay());

        AttendanceApprovalResponse entry = currentDecision(recorded, ApprovalSubject.MANUAL_ENTRY);
        assertThat(entry.status()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(entry.requestedBy().id()).isEqualTo(maker);
        assertThat(entry.decidedBy()).isNull();
        assertThat(entry.decidedAt()).isNull();
    }

    @Test
    void recordManualAttendance_noOtherActiveApprover_isSelfApprovedAtOnce() {
        UUID maker = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(maker);
        LocalDate day = aPastWorkingDay();

        ManualAttendanceResponse recorded = withOnlyTheseAdminsActive(List.of(maker),
                () -> recordPlainDay(maker, fixture, day));

        AttendanceApprovalResponse entry = currentDecision(recorded, ApprovalSubject.MANUAL_ENTRY);
        assertThat(entry.status()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(entry.requestedBy().id()).isEqualTo(maker);
        assertThat(entry.decidedBy().id()).isEqualTo(maker);
        assertThat(entry.decidedAt()).isNotNull();
    }

    @Test
    void recordManualAttendance_aDisabledApproverDoesNotCount_soTheEntryIsSelfApproved() {
        UUID maker = createSuperAdminActor();
        UUID approver = createStaffWithPermissions("attendance.approve");
        AssignmentFixture fixture = anAssignmentFixture(maker);
        List<LocalDate> days = pastWorkingDays(2);

        withOnlyTheseAdminsActive(List.of(maker, approver), () -> {
            // While the approver is ACTIVE, the maker's entry waits for them.
            ManualAttendanceResponse waiting = recordPlainDay(maker, fixture, days.get(0));
            assertThat(currentDecision(waiting, ApprovalSubject.MANUAL_ENTRY).status()).isEqualTo(ApprovalStatus.PENDING);

            // A DISABLED admin can't log in, so can't approve: with the approver disabled, nobody else could.
            jdbc.update("UPDATE admin_user SET status = 'DISABLED' WHERE id = ?", approver);
            ManualAttendanceResponse alone = recordPlainDay(maker, fixture, days.get(1));
            assertThat(currentDecision(alone, ApprovalSubject.MANUAL_ENTRY).status()).isEqualTo(ApprovalStatus.SELF_APPROVED);
            return null;
        });
    }

    @Test
    void recordManualAttendanceBulk_oneUnknownAssignment_partialSuccess() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);
        LocalDate day = aPastWorkingDay();
        UUID unknownAssignment = UUID.randomUUID();
        var request = new BulkRecordManualAttendanceRequest(List.of(fixture.vacancyApplicationId(), unknownAssignment),
                day, at(day, SHIFT_START), at(day, PLAIN_CHECK_OUT));

        var result = actingAs(actor, () -> attendanceController.recordManualAttendanceBulk(request).data());

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).singleElement().satisfies(failure -> {
            assertThat(failure.id()).isEqualTo(unknownAssignment);
            assertThat(failure.reason()).isNotBlank();
        });
    }

    // =================================================================================================
    // forgotten check-out (flagged here, decided in the approvals queue)
    // =================================================================================================

    @Test
    void markForgottenCheckout_beforeTheShiftEnds_isRefused() {
        UUID recorder = createSuperAdminActor();
        UUID flagger = createSuperAdminActor();
        Shift shift = aShiftGoingOnNow();
        AssignmentFixture fixture = anAssignmentFixture(recorder, shift);
        ManualAttendanceResponse open = recordEntry(recorder, fixture, shift.date(), shift.startAt(), null);

        assertThatThrownBy(() -> actingAs(flagger, () -> attendanceController.markForgottenCheckout(open.row().id())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("hasn't ended yet");
    }

    @Test
    void markForgottenCheckout_afterTheShiftEnded_prefillsTheShiftEnd_andRecordsTheCallerAsTheRequester() {
        UUID recorder = createSuperAdminActor();
        UUID flagger = createSuperAdminActor();
        Shift shift = aShiftThatJustEnded();
        AssignmentFixture fixture = anAssignmentFixture(recorder, shift);
        ManualAttendanceResponse open = recordEntry(recorder, fixture, shift.date(), shift.startAt(), null);
        assertThat(open.row().checkOutAt()).isNull();

        ManualAttendanceResponse flagged = actingAs(flagger, () -> attendanceController.markForgottenCheckout(open.row().id()).data());

        assertThat(flagged.row().checkOutPrefilled()).isTrue();
        assertThat(flagged.row().checkOutAt()).isEqualTo(shift.endAt());
        assertThat(flagged.row().overtimeMinutes()).isNull();
        AttendanceApprovalResponse flag = currentDecision(flagged, ApprovalSubject.FORGOTTEN_CHECKOUT);
        assertThat(flag.status()).as("a forgotten check-out always waits for a person").isEqualTo(ApprovalStatus.PENDING);
        assertThat(flag.requestedBy().id()).isEqualTo(flagger);
    }

    @Test
    void recordManualAttendance_onAFlaggedDay_waitsForTheFlagsDecision_thenStaysCappedAtTheShiftEnd() {
        UUID recorder = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        Shift shift = aShiftThatJustEnded();
        AssignmentFixture fixture = anAssignmentFixture(recorder, shift);
        ManualAttendanceResponse open = recordEntry(recorder, fixture, shift.date(), shift.startAt(), null);
        ManualAttendanceResponse flagged = actingAs(approver, () -> attendanceController.markForgottenCheckout(open.row().id()).data());
        UUID flagId = currentDecision(flagged, ApprovalSubject.FORGOTTEN_CHECKOUT).id();
        Instant leftEarlier = shift.endAt().minus(Duration.ofHours(1));
        Instant afterTheShiftEnd = shift.endAt().plus(Duration.ofMinutes(15));

        // While the forgotten check-out waits for its decision, the day can't be entered again.
        assertThatThrownBy(() -> recordEntry(recorder, fixture, shift.date(), shift.startAt(), leftEarlier))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("waiting for a decision");

        // Once it is approved, an entry may correct the day, but never move its check-out past the shift end.
        actingAs(approver, () -> approvalQueueController.approve(flagId, null));
        assertThatThrownBy(() -> recordEntry(recorder, fixture, shift.date(), shift.startAt(), afterTheShiftEnd))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("can't be later than the shift end");

        ManualAttendanceResponse corrected = recordEntry(recorder, fixture, shift.date(), shift.startAt(), leftEarlier);

        assertThat(corrected.row().checkOutAt()).isEqualTo(leftEarlier);
        assertThat(corrected.row().checkOutPrefilled()).as("a flagged day stays flagged").isTrue();
        assertThat(corrected.row().approvals()).extracting(AttendanceApprovalResponse::subject)
                .containsExactly(ApprovalSubject.MANUAL_ENTRY);
        assertThat(corrected.approvalHistory())
                .extracting(AttendanceApprovalResponse::subject, AttendanceApprovalResponse::status)
                .containsExactlyInAnyOrder(
                        tuple(ApprovalSubject.MANUAL_ENTRY, ApprovalStatus.CANCELLED),
                        tuple(ApprovalSubject.FORGOTTEN_CHECKOUT, ApprovalStatus.APPROVED),
                        tuple(ApprovalSubject.MANUAL_ENTRY, ApprovalStatus.PENDING));
    }

    @Test
    void history_afterAForgottenCheckOutIsApprovedWithAnEarlierTime_showsEveryDecisionAndTheAdjustment() {
        UUID recorder = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        Shift shift = aShiftThatJustEnded();
        AssignmentFixture fixture = anAssignmentFixture(recorder, shift);
        ManualAttendanceResponse open = recordEntry(recorder, fixture, shift.date(), shift.startAt(), null);
        ManualAttendanceResponse flagged = actingAs(approver, () -> attendanceController.markForgottenCheckout(open.row().id()).data());
        UUID flagId = currentDecision(flagged, ApprovalSubject.FORGOTTEN_CHECKOUT).id();
        Instant leftEarlier = shift.endAt().minus(Duration.ofMinutes(30));

        actingAs(approver, () -> approvalQueueController.approve(flagId, new ApproveAttendanceRequest(null, null, leftEarlier)));
        ManualAttendanceResponse history = actingAs(recorder, () -> attendanceController.history(open.row().id()).data());

        assertThat(history.row().id()).isEqualTo(open.row().id());
        assertThat(history.row().checkOutAt()).isEqualTo(leftEarlier);
        assertThat(history.recordedBy().id()).isEqualTo(recorder);
        assertThat(history.approvalHistory())
                .extracting(AttendanceApprovalResponse::subject, AttendanceApprovalResponse::status)
                .containsExactlyInAnyOrder(
                        tuple(ApprovalSubject.MANUAL_ENTRY, ApprovalStatus.PENDING),
                        tuple(ApprovalSubject.FORGOTTEN_CHECKOUT, ApprovalStatus.APPROVED));
        assertThat(history.adjustments()).as("the approver's move of the pre-filled check-out, readable again")
                .singleElement().satisfies(adjustment -> {
                    assertThat(adjustment.fieldName()).isEqualTo("check_out_at");
                    assertThat(adjustment.newValue()).isEqualTo(leftEarlier.toString());
                    assertThat(adjustment.changedBy().id()).isEqualTo(approver);
                });
    }

    @Test
    void recordManualAttendance_checkOutAtOrAfterTheCutOff_isRefused_theLimitAPunchHas() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);
        LocalDate day = aPastWorkingDay();
        // The shift's check-out cut-off is FORGOTTEN_CHECKOUT_CUTOFF_HOURS after its end (4 by default, 12 at most), so a
        // check-out 13 hours after the shift end is past it whatever the setting; the day is two days back, so that
        // check-out is never still to come.
        Instant checkIn = at(day, SHIFT_START);

        assertThatThrownBy(() -> recordEntry(actor, fixture, day, checkIn, checkIn.plus(Duration.ofHours(SHIFT_HOURS + 13))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("stops taking check-outs");
    }

    // =================================================================================================
    // reports
    // =================================================================================================

    @Test
    void dailyReport_findsTheRecordedRowOnThatDate() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);
        LocalDate date = aPastWorkingDay();
        recordPlainDay(actor, fixture, date);

        var page = actingAs(actor, () -> attendanceController.dailyReport(
                date, fixture.vacancyApplicationId(), null, null, null, PageRequest.of(0, 20)).data());
        var absences = actingAs(actor, () -> attendanceController.dailyReport(
                date, fixture.vacancyApplicationId(), null, null, AttendanceStatus.ABSENT_UNEXCUSED, PageRequest.of(0, 20)).data());

        assertThat(page.content()).singleElement().satisfies(row -> {
            assertThat(row.vacancyApplicationId()).isEqualTo(fixture.vacancyApplicationId());
            assertThat(row.status()).isEqualTo(AttendanceStatus.PRESENT);
            assertThat(row.approvals()).extracting(AttendanceApprovalResponse::subject)
                    .containsExactly(ApprovalSubject.MANUAL_ENTRY);
        });
        assertThat(absences.content()).as("the status filter").isEmpty();
    }

    @Test
    void monthlyRegister_byVacancyApplicationId_returnsRowsInThatMonth() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);
        LocalDate date = aPastWorkingDay();
        recordPlainDay(actor, fixture, date);

        var rows = actingAs(actor, () -> attendanceController.monthlyRegister(fixture.vacancyApplicationId(), null, YearMonth.from(date)).data());

        assertThat(rows).extracting(AttendanceReportRowResponse::attendanceDate).contains(date);
    }

    @Test
    void monthlyRegister_withBothIdentifiers_isRejected() {
        UUID actor = createSuperAdminActor();

        assertThatThrownBy(() -> actingAs(actor, () -> attendanceController.monthlyRegister(UUID.randomUUID(), UUID.randomUUID(), YearMonth.now(clock))))
                .isInstanceOf(Exception.class);
    }

    // =================================================================================================
    // a day credited to payroll, and an assignment whose pay is settled (payroll redesign step 1h-3)
    // =================================================================================================

    @Test
    void recordManualAttendance_onADayAlreadyCredited_isRefusedWithDayCredited_andTheDayShowsAsCredited() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(maker);
        LocalDate day = aPastWorkingDay();
        ManualAttendanceResponse recorded = recordPlainDay(maker, fixture, day);
        assertThat(recorded.row().credited()).as("still waiting for its decision").isFalse();

        // Approving the entry makes the day final, and payroll credits it in the background (plan §18 AP-4).
        actingAs(approver, () -> approvalQueueController.approve(
                currentDecision(recorded, ApprovalSubject.MANUAL_ENTRY).id(), null));
        awaitTheCredits(fixture);
        assertThat(creditsOn(fixture, day))
                .extracting(Credit::type, Credit::status, Credit::payrollMonth, Credit::attendanceId)
                .containsExactly(tuple("SALARY_DAY", "PENDING", day.withDayOfMonth(1), recorded.row().id()));

        // AP-6: a credited day is locked. Entering it again is refused with its own code, and changes nothing.
        assertThatThrownBy(() -> recordEntry(maker, fixture, day, at(day, SHIFT_START), at(day, SHIFT_END)))
                .isInstanceOfSatisfying(DayCreditedException.class, this::refusedAsCredited)
                .hasMessage(ENTRY_LOCKED.formatted(DATE.format(day)));

        // The 'credited' flag: in the day's detail, the daily listing and the monthly register.
        ManualAttendanceResponse detail = actingAs(maker,
                () -> attendanceController.history(recorded.row().id()).data());
        assertThat(detail.row().credited()).isTrue();
        assertThat(detail.row().checkOutAt()).as("the refused entry changed nothing")
                .isEqualTo(at(day, PLAIN_CHECK_OUT));
        var listed = actingAs(maker, () -> attendanceController.dailyReport(day, fixture.vacancyApplicationId(), null,
                null, null, PageRequest.of(0, 20)).data());
        assertThat(listed.content()).singleElement().satisfies(row -> assertThat(row.credited()).isTrue());
        var register = actingAs(maker, () -> attendanceController.monthlyRegister(fixture.vacancyApplicationId(), null,
                YearMonth.from(day)).data());
        assertThat(register).filteredOn(row -> row.attendanceDate().equals(day)).singleElement()
                .satisfies(row -> assertThat(row.credited()).isTrue());
    }

    @Test
    void recordManualAttendance_onAWeekOffAlreadyPaidAsADayOff_isRefusedWithDayCredited() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(maker);
        LocalDate sunday = aPastSunday();
        LocalDate saturday = sunday.minusDays(1);
        // Day 1 is the Saturday before it, entered and still waiting for its decision: the worker came, so the walk
        // doesn't wait for day 1, but the Sunday, which has no row, waits for the Saturday's decision, since a rejected
        // entry would make the Saturday an absence (plan §18 AP-8, review MONEY-1).
        backdateEmployment(fixture, saturday);
        ManualAttendanceResponse entered = recordPlainDay(maker, fixture, saturday);
        sweepService.sweepOne(fixture.vacancyApplicationId());
        assertThat(creditsOn(fixture, sunday)).as("the Saturday's entry still waits").isEmpty();
        // Approved, the Saturday is credited in the background, and the next walk pays the Sunday as a Salary day off.
        actingAs(approver, () -> approvalQueueController.approve(
                currentDecision(entered, ApprovalSubject.MANUAL_ENTRY).id(), null));
        awaitTheCredits(fixture);
        sweepService.sweepOne(fixture.vacancyApplicationId());
        assertThat(creditsOn(fixture, sunday))
                .extracting(Credit::type, Credit::status, Credit::payrollMonth, Credit::attendanceId)
                .containsExactly(tuple("SALARY_DAY", "PENDING", sunday.withDayOfMonth(1), null));

        // AP-6: the week-off paid as a day off is locked. It can't be entered as worked any more, and nothing is saved.
        assertThatThrownBy(() -> recordPlainDay(maker, fixture, sunday))
                .isInstanceOfSatisfying(DayCreditedException.class, this::refusedAsCredited)
                .hasMessage(PAID_DAY_OFF_LOCKED.formatted(DATE.format(sunday)));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attendance WHERE vacancy_application_id = ? "
                + "AND attendance_date = ?", Integer.class, fixture.vacancyApplicationId(), sunday)).isZero();
    }

    @Test
    void recordUnitsCompleted_onADayAlreadyCredited_isRefusedWithDayCredited() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = aPieceRateAssignmentFixture(maker);
        LocalDate day = aPastWorkingDay();
        ManualAttendanceResponse entered = recordPlainDay(maker, fixture, day);
        ManualAttendanceResponse counted = actingAs(maker, () -> attendanceController.recordUnitsCompleted(
                entered.row().id(), new RecordUnitsCompletedRequest(new BigDecimal("40"))).data());
        // A Piece Rate day is final once its entry and its units are decided; then payroll credits it (plan §18 AP-4).
        actingAs(approver, () -> approvalQueueController.approve(
                currentDecision(entered, ApprovalSubject.MANUAL_ENTRY).id(), null));
        actingAs(approver, () -> approvalQueueController.approve(currentDecision(counted, ApprovalSubject.UNITS).id(),
                new ApproveAttendanceRequest(null, new BigDecimal("30"), null)));
        awaitTheCredits(fixture);
        assertThat(creditsOn(fixture, day)).extracting(Credit::type, Credit::status, Credit::attendanceId)
                .containsExactly(tuple("DAY", "RELEASED", entered.row().id()));

        // AP-6: the units were credited with the day, so they can't be recorded again; the day keeps its count.
        assertThatThrownBy(() -> actingAs(maker, () -> attendanceController.recordUnitsCompleted(entered.row().id(),
                new RecordUnitsCompletedRequest(new BigDecimal("45")))))
                .isInstanceOfSatisfying(DayCreditedException.class, this::refusedAsCredited)
                .hasMessage(UNITS_LOCKED.formatted(DATE.format(day)));
        ManualAttendanceResponse detail = actingAs(maker,
                () -> attendanceController.history(entered.row().id()).data());
        assertThat(detail.row().unitsCompleted()).isEqualByComparingTo("40");
    }

    @Test
    void recordManualAttendance_andUnits_onAnAssignmentWhosePayIsSettled_areRefused() {
        UUID maker = createSuperAdminActor();
        AssignmentFixture fixture = aPieceRateAssignmentFixture(maker);
        List<LocalDate> days = pastWorkingDays(2);
        ManualAttendanceResponse entered = recordPlainDay(maker, fixture, days.get(0));
        // Settled the way the sweep settles a finished assignment: its vacancy ended yesterday.
        LocalDate endDate = LocalDate.now(clock).minusDays(1);
        jdbc.update("UPDATE vacancy SET end_date = ? WHERE id = ?", endDate, fixture.vacancyId());
        assertThat(assignmentEnding.markPayrollSettled(fixture.vacancyApplicationId(), endDate)).isTrue();

        // AP-1: once the pay is settled no attendance changes (422), neither a new entry nor an existing day's units.
        assertThatThrownBy(() -> recordPlainDay(maker, fixture, days.get(1)))
                .isInstanceOfSatisfying(BusinessRuleException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT))
                .hasMessage(SETTLED);
        assertThatThrownBy(() -> actingAs(maker, () -> attendanceController.recordUnitsCompleted(entered.row().id(),
                new RecordUnitsCompletedRequest(new BigDecimal("12")))))
                .isInstanceOfSatisfying(BusinessRuleException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT))
                .hasMessage(SETTLED);
    }

    // =================================================================================================
    // leave applications + EL balance
    // =================================================================================================

    @Test
    void applyLeave_duplicateForSameDate_isRejected() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);
        LocalDate leaveDate = LocalDate.now(clock).plusDays(15);
        actingAs(actor, () -> leaveController.apply(new ApplyLeaveRequest(fixture.vacancyApplicationId(), leaveDate)));

        assertThatThrownBy(() -> actingAs(actor, () -> leaveController.apply(new ApplyLeaveRequest(fixture.vacancyApplicationId(), leaveDate))))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void decideLeave_approved_withElBalance_consumesOneDayVisibleOnBalanceEndpoint() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);
        actingAs(actor, () -> leaveController.adjustElBalance(new AdjustElBalanceRequest(fixture.workerId(), fixture.companyId(), new BigDecimal("5"))));
        LeaveApplicationResponse applied = actingAs(actor, () -> leaveController.apply(
                new ApplyLeaveRequest(fixture.vacancyApplicationId(), aWorkingDayIn(15))).data());

        LeaveApplicationResponse decided = actingAs(actor, () -> leaveController.decide(applied.id(), new DecideLeaveRequest(true)).data());

        assertThat(decided.elApplied()).isTrue();
        WorkerElBalanceResponse balance = actingAs(actor, () -> leaveController.getElBalance(fixture.workerId(), fixture.companyId()).data());
        assertThat(balance.elDaysUsed()).isEqualByComparingTo("1");
        assertThat(balance.elDaysAvailable()).isEqualByComparingTo("4");
    }

    @Test
    void decideLeave_approved_excusesAnOtherwiseUnexcusedAbsence_viaTheRealLeaveLookupWiring() {
        // Proves LeaveApplicationService is genuinely wired as the live LeaveLookup bean (not the removed
        // always-false placeholder): an approved leave for a date must read back as "leave, not absence"
        // through the exact seam AttendanceService.closeOutMissedDays depends on.
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);
        LocalDate leaveDate = LocalDate.now(clock).plusDays(20);
        LeaveApplicationResponse applied = actingAs(actor, () -> leaveController.apply(
                new ApplyLeaveRequest(fixture.vacancyApplicationId(), leaveDate)).data());
        actingAs(actor, () -> leaveController.decide(applied.id(), new DecideLeaveRequest(true)));

        boolean excused = leaveLookup.hasApprovedOrPendingLeave(fixture.vacancyApplicationId(), leaveDate);

        assertThat(excused).isTrue();
    }

    @Test
    void adjustElBalance_belowAlreadyUsed_isRejected() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);
        actingAs(actor, () -> leaveController.adjustElBalance(new AdjustElBalanceRequest(fixture.workerId(), fixture.companyId(), new BigDecimal("3"))));
        LeaveApplicationResponse applied = actingAs(actor, () -> leaveController.apply(
                new ApplyLeaveRequest(fixture.vacancyApplicationId(), aWorkingDayIn(16))).data());
        actingAs(actor, () -> leaveController.decide(applied.id(), new DecideLeaveRequest(true))); // consumes 1, leaving 1 used / 2 available

        assertThatThrownBy(() -> actingAs(actor, () ->
                leaveController.adjustElBalance(new AdjustElBalanceRequest(fixture.workerId(), fixture.companyId(), BigDecimal.ZERO))))
                .isInstanceOf(Exception.class);
    }
}
