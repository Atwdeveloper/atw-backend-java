package in.anytimework.atwbackend.attendance;

import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceApprovalController;
import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceApprovalQueueController;
import in.anytimework.atwbackend.attendance.api.admin.dto.ApproveAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceApprovalQueueItemResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceApprovalResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceApprovalSummaryResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.BulkApproveAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.ManualAttendanceResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.RecordManualAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.RejectAttendanceRequest;
import in.anytimework.atwbackend.attendance.application.DayCreditedException;
import in.anytimework.atwbackend.attendance.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.attendance.application.PayrollSweepResult.Waiting;
import in.anytimework.atwbackend.attendance.application.PayrollSweepResult.WaitingReason;
import in.anytimework.atwbackend.attendance.application.SweepOutcome;
import in.anytimework.atwbackend.attendance.application.lookup.AttendanceLookupService;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.AttendancePayProgressRepository;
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
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.kyc.application.WorkerIntakeService;
import in.anytimework.atwbackend.kyc.application.dto.AadhaarOtpChallengeDto;
import in.anytimework.atwbackend.kyc.application.dto.AadhaarVerificationResultDto;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateDesignationRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateIndustryRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateMinimumWageRateRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateSkillCategoryRequest;
import in.anytimework.atwbackend.masterdata.application.DesignationService;
import in.anytimework.atwbackend.masterdata.application.IndustryService;
import in.anytimework.atwbackend.masterdata.application.MinimumWageRateService;
import in.anytimework.atwbackend.masterdata.application.SkillCategoryService;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.vacancy.api.admin.AdminVacancyApplicationController;
import in.anytimework.atwbackend.vacancy.api.admin.AdminVacancyController;
import in.anytimework.atwbackend.vacancy.api.admin.dto.CreateVacancyRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.DirectAssignWorkerRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyApplicationResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyResponse;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndedEvent;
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
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

/**
 * Full controller-level coverage (calls the real, Spring-proxied controller bean directly, real Postgres - same
 * convention as {@code AdminAttendanceApprovalControllerIntegrationTest}) for {@code
 * AdminAttendanceApprovalQueueController}, the attendance approvals queue added by payroll redesign step 1h-2 (plan §18
 * AL-2, AJ-11, AJ-13, AJ-14, AN-2): listing and counting the decisions that wait for a person, and approving or
 * rejecting them one at a time or several at once. The requests are opened the way an admin opens them, through
 * {@code AdminAttendanceApprovalController}: a manual entry (a {@code MANUAL_ENTRY} decision, plus {@code OVERTIME}
 * when its times record overtime) or a forgotten check-out flag. Also covers the one reader outside this module that a
 * waiting decision changes: the uniform module's worked-days count ({@code AttendanceLookupService#countDistinctWorkedDays}).
 * Authorization ITSELF is {@code AdminAttendanceAuthorizationIntegrationTest}'s; every call here still runs under a
 * throwaway super-admin {@code actingAs} context, because {@code @PreAuthorize} checks every proxied call.
 *
 * <p><b>Maker-checker.</b> Most tests use two super-admins: the maker enters the day and the approver decides it. The
 * approver being there is also what keeps the maker's entry waiting (with nobody else able to approve, an entry is
 * self-approved at once - covered by the other class).</p>
 *
 * <p><b>Time and isolation.</b> The suite runs on the real clock, at any time of day (India time), so the entries go on
 * past working days of an everyday 09:00-18:00 shift, two or more days back ({@link #pastWorkingDays}), and the
 * forgotten check-out test places its shift around the time it runs ({@link #aShiftThatJustEnded}). A manual entry must
 * fall on one of the worker's employed days, so the fixture moves the worker's start {@value #EMPLOYED_DAYS_AGO} days
 * back with plain SQL ({@link #backdateEmployment}). The shared test database holds other tests' requests, so every list
 * and count here is narrowed to the test's own assignment, vacancy or company.</p>
 *
 * <p><b>Credits (payroll redesign step 1h-3).</b> A day is credited as soon as it is final: an approval or a rejection
 * that leaves a worked day final publishes it, and the day-credit listener credits it after the commit, asynchronously
 * (plan §18 AP-4). A test that reads credits first waits for the listener ({@link CreditPublications}); a week-off
 * nobody worked is paid only by the walk, which a test runs for its own assignment
 * ({@code PayrollCreditSweepService#sweepOne}, AP-3). After each test the credits of its own assignments are deleted
 * once the listener is done with them ({@link #deleteTheCreditsOfThisTestsAssignments}); the rest of the fixture
 * stays.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(FileStorageTestConfig.class)
class AdminAttendanceApprovalQueueControllerIntegrationTest {

    private static final String FIXED_DEV_OTP = "123456";

    /** The everyday fixture's shift (Sunday off). */
    private static final LocalTime SHIFT_START = LocalTime.of(9, 0);
    private static final LocalTime SHIFT_END = LocalTime.of(18, 0);
    /** Out an hour before the shift end: a plain day, no overtime. */
    private static final LocalTime PLAIN_CHECK_OUT = LocalTime.of(17, 0);
    /**
     * Out three hours after the shift end, so an overtime vacancy's day records overtime: past the 30-minute grace and
     * past the hour after which the seeded Overtime Pay starts counting (the fixture sends no pay values of its own, so
     * the vacancy takes that default).
     */
    private static final LocalTime OVERTIME_CHECK_OUT = LocalTime.of(21, 0);
    /** Every shift here is nine hours long, like 09:00-18:00. */
    private static final int SHIFT_HOURS = 9;
    /** How many days ago the fixture's worker started (see {@link #backdateEmployment}). */
    private static final int EMPLOYED_DAYS_AGO = 10;

    /** Dates in attendance messages: "d MMM yyyy" in English, like {@code AttendanceService.DATE}. */
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    // Two refusals of a credited day (plan §18 AP-6: 422, code DAY_CREDITED; %s is the day), copied word for word from
    // CreditedDayLock, which is package-private.
    private static final String DECISION_LOCKED = "The shift of %s is already credited to payroll, so this request "
            + "can't be decided any more: on a credited day only overtime, week-off work and correction requests can "
            + "still be approved or rejected. To change anything else, send a correction request for the day.";
    private static final String PAID_DAY_OFF_LOCKED = "The week-off of %s is already credited to payroll as a paid day "
            + "off, so attendance can't be entered for it. To record work on it, send a correction request for the "
            + "day.";

    @Autowired
    private AdminAttendanceApprovalQueueController approvalQueueController;
    @Autowired
    private AdminAttendanceApprovalController attendanceController;
    @Autowired
    private AttendanceLookupService attendanceLookup;
    @Autowired
    private PayrollCreditSweepService sweepService;
    @Autowired
    private AttendancePayProgressRepository payProgress;
    @Autowired
    private PayrollSettingLookup payrollSettings;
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
    private MinimumWageRateService minimumWageRateService;
    @Autowired
    private GeographyLookupService geography;
    @Autowired
    private WorkerService workerService;
    @Autowired
    private WorkerIntakeService intakeService;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private JdbcTemplate jdbc;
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
     * A {@value #SHIFT_HOURS}-hour shift that ended half an hour ago (India time, to the minute): past its end, and
     * well before its forgotten check-out cut-off (at least one hour after the end, plan §18 AL-10), so an entry may
     * still leave the day without a check-out. Its {@code date} is the day it starts - the day its attendance belongs
     * to, also when it crosses midnight.
     */
    private Shift aShiftThatJustEnded() {
        ZonedDateTime start = ZonedDateTime.now(clock).minusHours(SHIFT_HOURS).minusMinutes(30).truncatedTo(ChronoUnit.MINUTES);
        ZonedDateTime end = start.plusHours(SHIFT_HOURS);
        return new Shift(start.toLocalDate(), start.toLocalTime(), end.toLocalTime(), start.toInstant(), end.toInstant());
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
        AdminUser superAdmin = adminUsers.save(new AdminUser("attendance-queue-it-" + unique(),
                "attendance-queue-it-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Queue Actor", null, true, false));
        return superAdmin.getId();
    }

    // ---- fixture: a real ACCEPTED vacancy_application -----------------------------------------------

    private record AssignmentFixture(UUID vacancyId, UUID vacancyApplicationId, UUID workerId, UUID companyId,
                                     String workerCode) {
    }

    /** The everyday fixture: the 09:00-18:00 shift, Sunday off, no overtime. */
    private AssignmentFixture anAssignmentFixture(UUID actor) {
        return anAssignmentFixture(actor, SHIFT_START, SHIFT_END, DayOfWeek.SUNDAY, false);
    }

    /** The everyday fixture with overtime allowed (the company's overtime mode is the default, Manual). */
    private AssignmentFixture anOvertimeAssignmentFixture(UUID actor) {
        return anAssignmentFixture(actor, SHIFT_START, SHIFT_END, DayOfWeek.SUNDAY, true);
    }

    /**
     * The everyday shift and week-off on a DAILY vacancy. 1200.00 a day clears the minimum wage (650.00 for 8 hours)
     * after payroll carves the Benefits out of it, for the 9 paid hours (as in
     * {@code AdminVacancyApplicationControllerIntegrationTest}).
     */
    private AssignmentFixture aDailyAssignmentFixture(UUID actor) {
        return anAssignmentFixture(actor, VacancyType.DAILY, new BigDecimal("1200.00"), SHIFT_START, SHIFT_END,
                DayOfWeek.SUNDAY, false);
    }

    /** A fixture working {@code shift}'s hours, whose week-off is never the shift's own day. */
    private AssignmentFixture anAssignmentFixture(UUID actor, Shift shift) {
        return anAssignmentFixture(actor, shift.start(), shift.end(), shift.date().plusDays(3).getDayOfWeek(), false);
    }

    /** A SALARY fixture, 20000.00 a month. */
    private AssignmentFixture anAssignmentFixture(UUID actor, LocalTime shiftStart, LocalTime shiftEnd,
                                                  DayOfWeek weekOff, boolean overtimeAllowed) {
        return anAssignmentFixture(actor, VacancyType.SALARY, new BigDecimal("20000.00"), shiftStart, shiftEnd, weekOff,
                overtimeAllowed);
    }

    /**
     * A published vacancy of {@code type} (a paid 30-minute lunch) with one ACTIVE worker directly assigned, employed
     * since {@value #EMPLOYED_DAYS_AGO} days ago. Transport safety is confirmed because a shift placed around the time
     * the suite runs may be a night shift, which publish refuses without it. Kept in {@link #fixtures} for the clean-up
     * after the test.
     */
    private AssignmentFixture anAssignmentFixture(UUID actor, VacancyType type, BigDecimal payRate,
                                                  LocalTime shiftStart, LocalTime shiftEnd, DayOfWeek weekOff,
                                                  boolean overtimeAllowed) {
        AssignmentFixture fixture = actingAs(actor, () -> {
            UUID industryId = industryService.create(new CreateIndustryRequest("Queue IT Industry " + unique())).id();
            UUID skillCategoryId = skillCategoryService.create(new CreateSkillCategoryRequest("Queue IT Category " + unique())).id();
            UUID designationId = designationService.create(new CreateDesignationRequest("Queue IT Designation " + unique(),
                    Set.of(industryId), industryId, skillCategoryId)).id();
            var stateCity = geography.listStates().stream()
                    .filter(s -> !geography.listCities(s.id()).isEmpty())
                    .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
            UUID cityId = geography.listCities(stateCity.id()).get(0).id();
            minimumWageRateService.create(new CreateMinimumWageRateRequest(stateCity.id(), skillCategoryId,
                    new BigDecimal("650.00"), LocalDate.of(2020, 1, 1)));

            CompanyAddressRequest address = new CompanyAddressRequest(CompanyAddressType.REGISTERED_OFFICE, true,
                    "1 Queue IT Street", null, stateCity.id(), cityId, "302001");
            CompanyResponse company = companyController.create(new CreateCompanyRequest("Queue IT Co " + unique(),
                    industryId, null, null, List.of(address), "Owner " + unique(), "owner-" + unique() + "@example.com", null)).data();
            companyController.updateStatus(company.id(), new UpdateCompanyStatusRequest(CompanyStatus.ACTIVE, null));
            UUID addressId = company.addresses().get(0).id();

            LocalDate startDate = LocalDate.now(clock).plusDays(7);
            CreateVacancyRequest createRequest = new CreateVacancyRequest(company.id(), addressId, designationId,
                    type, 5, payRate, startDate, startDate.plusMonths(6),
                    shiftStart, shiftEnd, 30, true, true, Set.of(weekOff), overtimeAllowed, List.of(), true, null, null,
                    false, true, null);
            VacancyResponse draft = vacancyController.create(createRequest).data();
            VacancyResponse published = vacancyController.publish(draft.id()).data();

            AadhaarOtpChallengeDto challenge = intakeService.sendAadhaarOtp(uniqueAadhaar(), true, UUID.randomUUID().toString());
            AadhaarVerificationResultDto result = intakeService.verifyAadhaarOtp(challenge.verificationId(), FIXED_DEV_OTP);
            WorkerResponse worker = workerService.create(new CreateWorkerRequest("Queue IT", null, "Worker " + unique(), null,
                    Gender.MALE, null, uniqueMobile(), null, null, null, Set.of(designationId), designationId, Set.of(),
                    result.verificationId()));
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertThat(workerService.get(worker.id()).status()).isEqualTo(WorkerStatus.ACTIVE));

            VacancyApplicationResponse application = vacancyApplicationController
                    .directAssign(published.id(), new DirectAssignWorkerRequest(worker.id())).data();
            return new AssignmentFixture(published.id(), application.id(), worker.id(), company.id(), worker.workerCode());
        });
        fixtures.add(fixture);
        backdateEmployment(fixture, LocalDate.now(clock).minusDays(EMPLOYED_DAYS_AGO));
        return fixture;
    }

    /**
     * Moves the assignment's start back to {@code start} with plain SQL, the way {@code CreditTestFixture} does: the
     * services always stamp "today" (the vacancy starts in a week, the worker joins now), but a manual entry must fall
     * on one of the worker's employed days. Moved: the vacancy's start date, the day its locked pay terms start (so the
     * overtime terms apply on those days), and the day the worker joined.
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

    /** A 09:00-21:00 day: three hours of overtime on an overtime vacancy. */
    private ManualAttendanceResponse recordOvertimeDay(UUID admin, AssignmentFixture fixture, LocalDate day) {
        return recordEntry(admin, fixture, day, at(day, SHIFT_START), at(day, OVERTIME_CHECK_OUT));
    }

    /** The day's current decision of {@code subject} (the response's {@code row.approvals}). */
    private static AttendanceApprovalResponse currentDecision(ManualAttendanceResponse response, ApprovalSubject subject) {
        return response.row().approvals().stream().filter(a -> a.subject() == subject).findFirst()
                .orElseThrow(() -> new AssertionError("The day has no current " + subject + " decision"));
    }

    /** The id of the manual entry's own decision: the {@code approvalId} to approve or reject. */
    private static UUID manualEntryId(ManualAttendanceResponse response) {
        return currentDecision(response, ApprovalSubject.MANUAL_ENTRY).id();
    }

    /** The queue as {@code admin} sees it, filtered like the endpoint (a {@code null} filter is left out). */
    private List<AttendanceApprovalQueueItemResponse> listQueue(UUID admin, ApprovalStatus status, ApprovalSubject subject,
                                                                UUID companyId, UUID vacancyId, UUID vacancyApplicationId,
                                                                LocalDate from, LocalDate to, Boolean overdue) {
        return actingAs(admin, () -> approvalQueueController.list(status, subject, companyId, vacancyId,
                vacancyApplicationId, from, to, overdue, PageRequest.of(0, 50)).data().content());
    }

    /** One assignment's requests in {@code status} ({@code null}: the endpoint's default, PENDING). */
    private List<AttendanceApprovalQueueItemResponse> queueOf(UUID admin, AssignmentFixture fixture, ApprovalStatus status) {
        return listQueue(admin, status, null, null, null, fixture.vacancyApplicationId(), null, null, null);
    }

    /** One payroll credit of the test's own assignment, as the day-credit listener or the walk saved it. */
    private record Credit(String type, String status, LocalDate payrollMonth, UUID attendanceId,
                          Integer overtimeMinutes) {
    }

    /** The assignment's credits for the work date {@code date}, by type. */
    private List<Credit> creditsOn(AssignmentFixture fixture, LocalDate date) {
        return jdbc.query("SELECT credit_type, status, payroll_month, attendance_id, overtime_minutes "
                        + "FROM payroll_credit WHERE vacancy_application_id = ? AND credit_date = ? "
                        + "ORDER BY credit_type",
                (rs, rowNum) -> new Credit(rs.getString("credit_type"), rs.getString("status"),
                        rs.getObject("payroll_month", LocalDate.class), rs.getObject("attendance_id", UUID.class),
                        rs.getObject("overtime_minutes", Integer.class)),
                fixture.vacancyApplicationId(), date);
    }

    /** The work dates of all the assignment's credits, oldest first (a date once for each credit on it). */
    private List<LocalDate> creditDates(AssignmentFixture fixture) {
        return jdbc.query("SELECT credit_date FROM payroll_credit WHERE vacancy_application_id = ? "
                        + "ORDER BY credit_date, credit_type",
                (rs, rowNum) -> rs.getObject("credit_date", LocalDate.class), fixture.vacancyApplicationId());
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

    /**
     * The company's week-off work waits for an approver (Manual) from {@code from} on. A setting saved through the API
     * takes effect the next day only, so the test puts in the company's own row with a past start, as if it had been
     * saved back then. Everything else is the platform default: a 30-minute grace, overtime Manual, the rest Auto.
     */
    private void weekOffWorkNeedsApprovalFrom(AssignmentFixture fixture, LocalDate from) {
        jdbc.update("INSERT INTO attendance_setting (id, company_id, grace_minutes, late_arrival_approval_mode, "
                        + "overtime_approval_mode, week_off_work_approval_mode, normal_day_approval_mode, "
                        + "effective_from) VALUES (?, ?, 30, 'AUTO', 'MANUAL', 'MANUAL', 'AUTO', ?)",
                UUID.randomUUID(), fixture.companyId(), from);
    }

    /** Why the assignment ended, or {@code null} while it is still active. */
    private String endedReason(AssignmentFixture fixture) {
        return jdbc.queryForObject("SELECT assignment_ended_reason FROM vacancy_application WHERE id = ?", String.class,
                fixture.vacancyApplicationId());
    }

    /**
     * Waits until the assignment's ending has been handled, then deletes the ending's event publication. The event is
     * handled after the ending commits, asynchronously ({@code VacancyAssignmentEndedListener}, which flags the open
     * days as forgotten check-outs; no day is open in these tests, so it flags nothing): waiting keeps it from running
     * on into what follows, or into the next test.
     */
    private void awaitTheEndedEvent(AssignmentFixture fixture) {
        String endedEvent = VacancyAssignmentEndedEvent.class.getName();
        String ofThisAssignment = "%" + fixture.vacancyApplicationId() + "%";
        try {
            await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject("SELECT count(*) "
                    + "FROM event_publication WHERE event_type = ? AND serialized_event LIKE ? "
                    + "AND completion_date IS NULL", Integer.class, endedEvent, ofThisAssignment) == 0);
        } finally {
            jdbc.update("DELETE FROM event_publication WHERE event_type = ? AND serialized_event LIKE ?", endedEvent,
                    ofThisAssignment);
        }
    }

    // =================================================================================================
    // list
    // =================================================================================================

    @Test
    void list_byDefault_showsAWaitingManualEntry_withTheWorkerAndTheDay() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(maker);
        LocalDate day = aPastWorkingDay();
        Instant checkIn = at(day, SHIFT_START);
        Instant checkOut = at(day, PLAIN_CHECK_OUT);
        ManualAttendanceResponse recorded = recordEntry(maker, fixture, day, checkIn, checkOut);

        List<AttendanceApprovalQueueItemResponse> waiting = queueOf(approver, fixture, null);

        assertThat(waiting).singleElement().satisfies(item -> {
            assertThat(item.approval().id()).isEqualTo(manualEntryId(recorded));
            assertThat(item.approval().attendanceId()).isEqualTo(recorded.row().id());
            assertThat(item.approval().subject()).isEqualTo(ApprovalSubject.MANUAL_ENTRY);
            assertThat(item.approval().status()).isEqualTo(ApprovalStatus.PENDING);
            assertThat(item.approval().requestedBy().id()).isEqualTo(maker);
            assertThat(item.approval().requestedAt()).isNotNull();
            assertThat(item.approval().enteredCheckInAt()).isEqualTo(checkIn);
            assertThat(item.approval().enteredCheckOutAt()).isEqualTo(checkOut);
            assertThat(item.approval().decidedBy()).isNull();
            assertThat(item.approval().overdue()).isFalse();
            assertThat(item.vacancyApplicationId()).isEqualTo(fixture.vacancyApplicationId());
            assertThat(item.vacancyId()).isEqualTo(fixture.vacancyId());
            assertThat(item.companyId()).isEqualTo(fixture.companyId());
            assertThat(item.workerId()).isEqualTo(fixture.workerId());
            assertThat(item.workerCode()).isEqualTo(fixture.workerCode());
            assertThat(item.workerName()).isNotBlank().isNotEqualTo("Unknown worker");
            assertThat(item.attendanceDate()).isEqualTo(day);
            assertThat(item.attendanceStatus()).isEqualTo(AttendanceStatus.PRESENT);
            assertThat(item.entryMethod()).isEqualTo(EntryMethod.MANUAL);
            assertThat(item.checkInAt()).isEqualTo(checkIn);
            assertThat(item.checkOutAt()).isEqualTo(checkOut);
            assertThat(item.checkOutPrefilled()).isFalse();
            assertThat(item.overtimeMinutes()).isNull();
        });
        // The other filters narrow the same queue.
        assertThat(listQueue(approver, null, null, null, fixture.vacancyId(), null, null, null, null))
                .as("by vacancy").hasSize(1);
        assertThat(listQueue(approver, null, null, fixture.companyId(), null, null, null, null, null))
                .as("by company").hasSize(1);
        assertThat(listQueue(approver, null, null, null, null, fixture.vacancyApplicationId(), day, day, null))
                .as("dated that day").hasSize(1);
        assertThat(listQueue(approver, null, null, null, null, fixture.vacancyApplicationId(), day.plusDays(1), null, null))
                .as("dated from the next day").isEmpty();
        assertThat(listQueue(approver, null, ApprovalSubject.OVERTIME, null, null, fixture.vacancyApplicationId(), null, null, null))
                .as("another subject").isEmpty();
        assertThat(listQueue(approver, null, null, null, null, fixture.vacancyApplicationId(), null, null, true))
                .as("overdue only after 24 hours (plan §18 AL-6)").isEmpty();
    }

    @Test
    void list_overdueWithAStatusOtherThanPending_isRefused() {
        UUID admin = createSuperAdminActor();

        assertThatThrownBy(() -> listQueue(admin, ApprovalStatus.APPROVED, null, null, null, null, null, null, true))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("overdue applies to pending requests only");
    }

    @Test
    void list_sortedByAFieldThatIsNotSortable_isRefused() {
        UUID admin = createSuperAdminActor();

        assertThatThrownBy(() -> actingAs(admin, () -> approvalQueueController.list(null, null, null, null, null, null,
                null, null, PageRequest.of(0, 20, Sort.by("attendanceDate")))))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("Cannot sort by 'attendanceDate'");
    }

    @Test
    void list_fromAfterTo_isRefused() {
        UUID admin = createSuperAdminActor();
        LocalDate today = LocalDate.now(clock);

        assertThatThrownBy(() -> listQueue(admin, null, null, null, null, null, today, today.minusDays(1), null))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("from must be on or before to");
    }

    // =================================================================================================
    // summary
    // =================================================================================================

    @Test
    void summary_countsTheWaitingRequestsPerSubject_listingEverySubject() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anOvertimeAssignmentFixture(maker);
        List<LocalDate> days = pastWorkingDays(2);
        recordPlainDay(maker, fixture, days.get(0));
        ManualAttendanceResponse overtimeDay = recordOvertimeDay(maker, fixture, days.get(1));

        AttendanceApprovalSummaryResponse summary = actingAs(approver, () ->
                approvalQueueController.summary(null, null, fixture.vacancyApplicationId()).data());

        assertThat(summary.pending()).isEqualTo(3);
        assertThat(summary.overdue()).isZero();
        assertThat(summary.bySubject())
                .extracting(AttendanceApprovalSummaryResponse.SubjectCount::subject,
                        AttendanceApprovalSummaryResponse.SubjectCount::pending,
                        AttendanceApprovalSummaryResponse.SubjectCount::overdue)
                .containsExactly(
                        tuple(ApprovalSubject.MANUAL_ENTRY, 2L, 0L),
                        tuple(ApprovalSubject.FORGOTTEN_CHECKOUT, 0L, 0L),
                        tuple(ApprovalSubject.LATE_ARRIVAL, 0L, 0L),
                        tuple(ApprovalSubject.NORMAL_DAY, 0L, 0L),
                        tuple(ApprovalSubject.OVERTIME, 1L, 0L),
                        tuple(ApprovalSubject.WEEK_OFF_WORK, 0L, 0L),
                        tuple(ApprovalSubject.UNITS, 0L, 0L),
                        tuple(ApprovalSubject.CORRECTION, 0L, 0L));

        // A decided request stops counting; narrowing by the company gives the same counts (its only assignment).
        actingAs(approver, () -> approvalQueueController.approve(currentDecision(overtimeDay, ApprovalSubject.OVERTIME).id(), null));
        AttendanceApprovalSummaryResponse afterOne = actingAs(approver, () ->
                approvalQueueController.summary(fixture.companyId(), null, null).data());

        assertThat(afterOne.pending()).isEqualTo(2);
        assertThat(afterOne.bySubject())
                .filteredOn(count -> count.subject() == ApprovalSubject.OVERTIME)
                .singleElement()
                .satisfies(count -> assertThat(count.pending()).isZero());
    }

    // =================================================================================================
    // approve / reject a manual entry
    // =================================================================================================

    @Test
    void approve_orReject_byTheAdminWhoEnteredTheDay_isRefused() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(maker);
        UUID entryId = manualEntryId(recordPlainDay(maker, fixture, aPastWorkingDay()));

        assertThatThrownBy(() -> actingAs(maker, () -> approvalQueueController.approve(entryId, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("a different admin must decide it");
        assertThatThrownBy(() -> actingAs(maker, () -> approvalQueueController.reject(entryId,
                new RejectAttendanceRequest("Entered for the wrong day."))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("a different admin must decide it");

        assertThat(queueOf(approver, fixture, null)).as("still waiting for another admin")
                .extracting(item -> item.approval().id()).containsExactly(entryId);
    }

    @Test
    void approve_byAnotherAdmin_approvesTheEntry_andItLeavesThePendingQueue() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(maker);
        UUID entryId = manualEntryId(recordPlainDay(maker, fixture, aPastWorkingDay()));

        AttendanceApprovalQueueItemResponse approved = actingAs(approver, () ->
                approvalQueueController.approve(entryId, null).data());

        assertThat(approved.approval().id()).isEqualTo(entryId);
        assertThat(approved.approval().status()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(approved.approval().requestedBy().id()).isEqualTo(maker);
        assertThat(approved.approval().decidedBy().id()).isEqualTo(approver);
        assertThat(approved.approval().decidedAt()).isNotNull();
        assertThat(approved.attendanceStatus()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(queueOf(approver, fixture, null)).as("nothing left waiting").isEmpty();
        assertThat(queueOf(approver, fixture, ApprovalStatus.APPROVED))
                .extracting(item -> item.approval().id()).containsExactly(entryId);
        assertThatThrownBy(() -> actingAs(approver, () -> approvalQueueController.approve(entryId, null)))
                .as("a decided request can't be decided again")
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no longer waiting for a decision");
    }

    @Test
    void reject_needsAReason_andARejectedManualEntryMakesTheDayAnUnexcusedAbsence() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(maker);
        LocalDate day = aPastWorkingDay();
        Instant checkIn = at(day, SHIFT_START);
        Instant checkOut = at(day, PLAIN_CHECK_OUT);
        UUID entryId = manualEntryId(recordEntry(maker, fixture, day, checkIn, checkOut));
        String reason = "The site register shows the worker was not there.";

        assertThatThrownBy(() -> actingAs(approver, () -> approvalQueueController.reject(entryId,
                new RejectAttendanceRequest("   "))))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("reason is required");

        AttendanceApprovalQueueItemResponse rejected = actingAs(approver, () ->
                approvalQueueController.reject(entryId, new RejectAttendanceRequest(reason)).data());

        // Plan §18 AN-2: the day becomes an absence (unexcused: no leave covers it); the reason and the entered times
        // stay on the decision.
        assertThat(rejected.approval().status()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(rejected.approval().rejectReason()).isEqualTo(reason);
        assertThat(rejected.approval().decidedBy().id()).isEqualTo(approver);
        assertThat(rejected.approval().enteredCheckInAt()).isEqualTo(checkIn);
        assertThat(rejected.approval().enteredCheckOutAt()).isEqualTo(checkOut);
        assertThat(rejected.attendanceStatus()).isEqualTo(AttendanceStatus.ABSENT_UNEXCUSED);
        assertThat(rejected.checkInAt()).isNull();
        assertThat(rejected.checkOutAt()).isNull();
        var report = actingAs(approver, () -> attendanceController.dailyReport(day, fixture.vacancyApplicationId(), null,
                null, null, PageRequest.of(0, 20)).data());
        assertThat(report.content()).singleElement().satisfies(row -> {
            assertThat(row.status()).isEqualTo(AttendanceStatus.ABSENT_UNEXCUSED);
            assertThat(row.checkInAt()).isNull();
            assertThat(row.approvals())
                    .extracting(AttendanceApprovalResponse::subject, AttendanceApprovalResponse::status)
                    .containsExactly(tuple(ApprovalSubject.MANUAL_ENTRY, ApprovalStatus.REJECTED));
        });
        assertThat(queueOf(approver, fixture, null)).as("nothing left waiting").isEmpty();
        assertThat(queueOf(approver, fixture, ApprovalStatus.REJECTED))
                .extracting(item -> item.approval().id()).containsExactly(entryId);

        // An admin may enter the day again, and the new entry waits for its own decision.
        ManualAttendanceResponse reEntered = recordPlainDay(maker, fixture, day);

        assertThat(reEntered.row().status()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(currentDecision(reEntered, ApprovalSubject.MANUAL_ENTRY).status()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(reEntered.approvalHistory())
                .extracting(AttendanceApprovalResponse::subject, AttendanceApprovalResponse::status)
                .containsExactlyInAnyOrder(
                        tuple(ApprovalSubject.MANUAL_ENTRY, ApprovalStatus.REJECTED),
                        tuple(ApprovalSubject.MANUAL_ENTRY, ApprovalStatus.PENDING));
    }

    // =================================================================================================
    // bulk approve
    // =================================================================================================

    @Test
    void bulkApprove_approvesTheWaitingRequests_andReportsAFailurePerItem() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(maker);
        List<LocalDate> days = pastWorkingDays(3);
        UUID first = manualEntryId(recordPlainDay(maker, fixture, days.get(0)));
        UUID second = manualEntryId(recordPlainDay(maker, fixture, days.get(1)));
        UUID third = manualEntryId(recordPlainDay(maker, fixture, days.get(2)));
        UUID unknown = UUID.randomUUID();
        actingAs(approver, () -> approvalQueueController.approve(first, null));

        assertThatThrownBy(() -> actingAs(approver, () -> approvalQueueController.bulkApprove(
                new BulkApproveAttendanceRequest(List.of()))))
                .isInstanceOf(ValidationException.class);
        BulkActionResult ownRequests = actingAs(maker, () -> approvalQueueController.bulkApprove(
                new BulkApproveAttendanceRequest(List.of(second))).data());
        assertThat(ownRequests.successCount()).isZero();
        assertThat(ownRequests.failures()).singleElement().satisfies(failure -> {
            assertThat(failure.id()).isEqualTo(second);
            assertThat(failure.reason()).contains("a different admin must decide it");
        });

        BulkActionResult result = actingAs(approver, () -> approvalQueueController.bulkApprove(
                new BulkApproveAttendanceRequest(List.of(first, second, third, second, unknown))).data());

        assertThat(result.successCount()).as("second and third; the repeated id counts once").isEqualTo(2);
        assertThat(result.failures()).extracting(BulkActionFailure::id).containsExactlyInAnyOrder(first, unknown);
        assertThat(result.failures()).filteredOn(failure -> failure.id().equals(first)).singleElement()
                .satisfies(failure -> assertThat(failure.reason()).contains("no longer waiting for a decision"));
        assertThat(result.failures()).filteredOn(failure -> failure.id().equals(unknown)).singleElement()
                .satisfies(failure -> assertThat(failure.reason()).contains("not found"));
        assertThat(queueOf(approver, fixture, null)).as("nothing left waiting").isEmpty();
        assertThat(queueOf(approver, fixture, ApprovalStatus.APPROVED))
                .extracting(item -> item.approval().id(), item -> item.approval().decidedBy().id())
                .containsExactlyInAnyOrder(tuple(first, approver), tuple(second, approver), tuple(third, approver));
    }

    // =================================================================================================
    // overtime and forgotten check-out decisions
    // =================================================================================================

    @Test
    void approveOvertime_aboveTheMinutesRecorded_isRefused_whileFewerMinutesMayBeApproved() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anOvertimeAssignmentFixture(maker);
        LocalDate day = aPastWorkingDay();
        int recordedMinutes = (int) Duration.between(at(day, SHIFT_END), at(day, OVERTIME_CHECK_OUT)).toMinutes();
        ManualAttendanceResponse recorded = recordOvertimeDay(maker, fixture, day);
        AttendanceApprovalResponse overtime = currentDecision(recorded, ApprovalSubject.OVERTIME);
        UUID entryId = manualEntryId(recorded);
        assertThat(recorded.row().overtimeMinutes()).isEqualTo(recordedMinutes);
        assertThat(overtime.status()).as("the default overtime mode is Manual").isEqualTo(ApprovalStatus.PENDING);
        assertThat(overtime.requestedMinutes()).isEqualTo(recordedMinutes);

        assertThatThrownBy(() -> actingAs(approver, () -> approvalQueueController.approve(overtime.id(),
                new ApproveAttendanceRequest(recordedMinutes + 1, null, null))))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("approvedMinutes must be between 1 and the " + recordedMinutes + " minutes recorded");
        assertThatThrownBy(() -> actingAs(approver, () -> approvalQueueController.approve(entryId,
                new ApproveAttendanceRequest(60, null, null))))
                .as("a manual entry is approved as it is")
                .isInstanceOf(ValidationException.class);

        AttendanceApprovalQueueItemResponse approved = actingAs(approver, () -> approvalQueueController.approve(overtime.id(),
                new ApproveAttendanceRequest(120, null, null)).data());

        // Plan §18 AJ-11: the approver may allow fewer minutes than recorded.
        assertThat(approved.approval().status()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(approved.approval().requestedMinutes()).isEqualTo(recordedMinutes);
        assertThat(approved.approval().approvedMinutes()).isEqualTo(120);
        assertThat(approved.overtimeMinutes()).as("the day keeps the minutes recorded").isEqualTo(recordedMinutes);
    }

    @Test
    void approveForgottenCheckout_canMoveItEarlier_logged_butNeverPastTheShiftEnd_andItCantBeRejected() {
        UUID recorder = createSuperAdminActor();
        UUID flagger = createSuperAdminActor();
        Shift shift = aShiftThatJustEnded();
        AssignmentFixture fixture = anAssignmentFixture(recorder, shift);
        ManualAttendanceResponse open = recordEntry(recorder, fixture, shift.date(), shift.startAt(), null);
        ManualAttendanceResponse flagged = actingAs(flagger, () -> attendanceController.markForgottenCheckout(open.row().id()).data());
        UUID flagId = currentDecision(flagged, ApprovalSubject.FORGOTTEN_CHECKOUT).id();
        Instant leftAt = shift.endAt().minus(Duration.ofHours(1));

        assertThatThrownBy(() -> actingAs(flagger, () -> approvalQueueController.reject(flagId,
                new RejectAttendanceRequest("The worker left early."))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("can't be rejected");
        assertThatThrownBy(() -> actingAs(flagger, () -> approvalQueueController.approve(flagId,
                new ApproveAttendanceRequest(null, null, shift.endAt().plus(Duration.ofMinutes(1))))))
                .as("plan §18 AJ-13: never later than the shift end")
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("must be between the check-in");

        // Whoever flagged it may approve it: flagging is not entering attendance.
        AttendanceApprovalQueueItemResponse approved = actingAs(flagger, () -> approvalQueueController.approve(flagId,
                new ApproveAttendanceRequest(null, null, leftAt)).data());

        assertThat(approved.approval().status()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(approved.approval().requestedBy().id()).isEqualTo(flagger);
        assertThat(approved.approval().decidedBy().id()).isEqualTo(flagger);
        assertThat(approved.checkOutAt()).isEqualTo(leftAt);
        assertThat(approved.checkOutPrefilled()).as("still marked as a stand-in time").isTrue();
        Map<String, Object> adjustment = jdbc.queryForMap("SELECT old_value, new_value, changed_by_admin_id "
                + "FROM attendance_adjustment WHERE attendance_id = ? AND field_name = 'check_out_at'", open.row().id());
        assertThat(adjustment.get("old_value")).isEqualTo(shift.endAt().toString());
        assertThat(adjustment.get("new_value")).isEqualTo(leftAt.toString());
        assertThat(adjustment.get("changed_by_admin_id")).isEqualTo(flagger);
    }

    // =================================================================================================
    // the uniform module's worked-days count
    // =================================================================================================

    @Test
    void countDistinctWorkedDays_leavesOutADayWhoseManualEntryWaits_andCountsItOnceApproved() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(maker);
        List<LocalDate> days = pastWorkingDays(2);
        List<UUID> assignments = List.of(fixture.vacancyApplicationId());
        UUID firstEntry = manualEntryId(recordPlainDay(maker, fixture, days.get(0)));

        assertThat(attendanceLookup.countDistinctWorkedDays(assignments)).as("the entry still waits").isZero();

        actingAs(approver, () -> approvalQueueController.approve(firstEntry, null));
        assertThat(attendanceLookup.countDistinctWorkedDays(assignments)).as("approved").isEqualTo(1);

        UUID secondEntry = manualEntryId(recordPlainDay(maker, fixture, days.get(1)));
        assertThat(attendanceLookup.countDistinctWorkedDays(assignments)).as("a second day still waiting").isEqualTo(1);

        actingAs(approver, () -> approvalQueueController.reject(secondEntry,
                new RejectAttendanceRequest("Not on site that day.")));
        assertThat(attendanceLookup.countDistinctWorkedDays(assignments)).as("a rejected entry is an absence").isEqualTo(1);
        assertThat(attendanceLookup.countDistinctWorkedDays(List.of())).isZero();
    }

    // =================================================================================================
    // a day already credited to payroll (payroll redesign step 1h-3, plan §18 AP-4, AP-6)
    // =================================================================================================

    @Test
    void approve_orReject_aRequestAboutTheDay_onADayAlreadyCredited_isRefusedWithDayCredited() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(maker);
        LocalDate day = aPastWorkingDay();
        ManualAttendanceResponse recorded = recordPlainDay(maker, fixture, day);
        actingAs(approver, () -> approvalQueueController.approve(manualEntryId(recorded), null));
        awaitTheCredits(fixture);
        assertThat(creditsOn(fixture, day)).extracting(Credit::type).containsExactly("SALARY_DAY");
        // A request about the day itself is never opened on a credited day, and a day is credited only once none waits,
        // so one can only be found waiting there if it was left from before step 1h-3 (V79 cancels those). The refusal
        // still guards it: put one in place with plain SQL.
        UUID lateArrival = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance_approval (id, attendance_id, subject, status, requested_at) "
                + "VALUES (?, ?, 'LATE_ARRIVAL', 'PENDING', now())", lateArrival, recorded.row().id());
        String refusal = DECISION_LOCKED.formatted(DATE.format(day));
        try {
            assertThatThrownBy(() -> actingAs(approver, () -> approvalQueueController.approve(lateArrival, null)))
                    .isInstanceOfSatisfying(DayCreditedException.class, this::refusedAsCredited)
                    .hasMessage(refusal);
            assertThatThrownBy(() -> actingAs(approver, () -> approvalQueueController.reject(lateArrival,
                    new RejectAttendanceRequest("The worker came in late."))))
                    .isInstanceOfSatisfying(DayCreditedException.class, this::refusedAsCredited)
                    .hasMessage(refusal);
            BulkActionResult bulk = actingAs(approver, () -> approvalQueueController.bulkApprove(
                    new BulkApproveAttendanceRequest(List.of(lateArrival))).data());
            assertThat(bulk.successCount()).isZero();
            assertThat(bulk.failures()).extracting(BulkActionFailure::id, BulkActionFailure::reason)
                    .containsExactly(tuple(lateArrival, refusal));
            assertThat(jdbc.queryForObject("SELECT status FROM attendance_approval WHERE id = ?", String.class,
                    lateArrival)).as("nothing was decided").isEqualTo("PENDING");
        } finally {
            jdbc.update("DELETE FROM attendance_approval WHERE id = ?", lateArrival);
        }
    }

    @Test
    void overtime_onADayAlreadyCredited_canStillBeApprovedWithFewerMinutes_orRejected() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anOvertimeAssignmentFixture(maker);
        List<LocalDate> days = pastWorkingDays(2);
        ManualAttendanceResponse first = recordOvertimeDay(maker, fixture, days.get(0));
        ManualAttendanceResponse second = recordOvertimeDay(maker, fixture, days.get(1));
        // Approving the entries makes both days final while their overtime still waits: a pending overtime holds back
        // only its own credit, so each day is credited without it (plan §18 AP-4).
        actingAs(approver, () -> approvalQueueController.approve(manualEntryId(first), null));
        actingAs(approver, () -> approvalQueueController.approve(manualEntryId(second), null));
        awaitTheCredits(fixture);
        assertThat(creditsOn(fixture, days.get(0))).extracting(Credit::type).containsExactly("SALARY_DAY");
        assertThat(creditsOn(fixture, days.get(1))).extracting(Credit::type).containsExactly("SALARY_DAY");

        // AP-6: on a credited day the overtime is still decided - approved (here with fewer minutes) or rejected.
        AttendanceApprovalQueueItemResponse approved = actingAs(approver, () -> approvalQueueController.approve(
                currentDecision(first, ApprovalSubject.OVERTIME).id(),
                new ApproveAttendanceRequest(120, null, null)).data());
        AttendanceApprovalQueueItemResponse rejected = actingAs(approver, () -> approvalQueueController.reject(
                currentDecision(second, ApprovalSubject.OVERTIME).id(),
                new RejectAttendanceRequest("Nobody asked for the overtime.")).data());
        awaitTheCredits(fixture);

        assertThat(approved.approval().status()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(approved.approval().approvedMinutes()).isEqualTo(120);
        assertThat(rejected.approval().status()).isEqualTo(ApprovalStatus.REJECTED);
        // Payroll adds only the overtime credit, for the minutes allowed; the rejected overtime adds nothing.
        assertThat(creditsOn(fixture, days.get(0))).extracting(Credit::type, Credit::overtimeMinutes)
                .containsExactly(tuple("OVERTIME", 120), tuple("SALARY_DAY", null));
        assertThat(creditsOn(fixture, days.get(1))).extracting(Credit::type).containsExactly("SALARY_DAY");
    }

    @Test
    void weekOffWork_onADayAlreadyCredited_canStillBeApproved_orRejected() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(maker);
        // Two past Sundays (the fixture's week-off) worked, both inside the employed days, while the company's week-off
        // work waits for an approver.
        LocalDate laterSunday = aPastSunday();
        LocalDate earlierSunday = laterSunday.minusWeeks(1);
        backdateEmployment(fixture, earlierSunday.minusDays(1));
        weekOffWorkNeedsApprovalFrom(fixture, earlierSunday.minusDays(1));
        ManualAttendanceResponse approvedDay = recordPlainDay(maker, fixture, laterSunday);
        ManualAttendanceResponse rejectedDay = recordPlainDay(maker, fixture, earlierSunday);
        assertThat(currentDecision(approvedDay, ApprovalSubject.WEEK_OFF_WORK).status())
                .isEqualTo(ApprovalStatus.PENDING);
        // Approving the entries makes both Sundays final while their week-off work still waits: each is credited as a
        // Salary day, without its Week-off Work (plan §18 AP-4).
        actingAs(approver, () -> approvalQueueController.approve(manualEntryId(approvedDay), null));
        actingAs(approver, () -> approvalQueueController.approve(manualEntryId(rejectedDay), null));
        awaitTheCredits(fixture);
        assertThat(creditsOn(fixture, laterSunday)).extracting(Credit::type).containsExactly("SALARY_DAY");
        assertThat(creditsOn(fixture, earlierSunday)).extracting(Credit::type).containsExactly("SALARY_DAY");

        // AP-6: on a credited day the week-off work is still decided.
        actingAs(approver, () -> approvalQueueController.approve(
                currentDecision(approvedDay, ApprovalSubject.WEEK_OFF_WORK).id(), null));
        actingAs(approver, () -> approvalQueueController.reject(
                currentDecision(rejectedDay, ApprovalSubject.WEEK_OFF_WORK).id(),
                new RejectAttendanceRequest("The week-off work wasn't agreed.")));
        awaitTheCredits(fixture);

        // Approved: payroll adds its Week-off Work credit. Rejected: the Salary week-off stays paid, nothing is added.
        assertThat(creditsOn(fixture, laterSunday)).extracting(Credit::type)
                .containsExactly("SALARY_DAY", "WEEK_OFF_WORK");
        assertThat(creditsOn(fixture, earlierSunday)).extracting(Credit::type).containsExactly("SALARY_DAY");
    }

    // =================================================================================================
    // a manual entry rejected on a week-off (payroll redesign step 1h-3, plan §18 AP-3)
    // =================================================================================================

    @Test
    void reject_aManualEntryOnASalaryWeekOff_leavesAWeekOffRow_thatOnlyTheWalkPays_asOneSalaryDay() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(maker);
        LocalDate sunday = aPastSunday();
        LocalDate saturday = sunday.minusDays(1);
        // Day 1 is the Saturday, entered and still waiting for its decision: the worker came, so the walk doesn't wait
        // for day 1, and no working day before the Sunday lacks a row.
        backdateEmployment(fixture, saturday);
        UUID saturdayEntryId = manualEntryId(recordPlainDay(maker, fixture, saturday));
        UUID entryId = manualEntryId(recordPlainDay(maker, fixture, sunday));

        AttendanceApprovalQueueItemResponse rejected = actingAs(approver, () -> approvalQueueController.reject(entryId,
                new RejectAttendanceRequest("The worker didn't come on the week-off.")).data());

        // A week-off entry rejected is a week-off nobody worked, never an absence. Nothing is published for it (only a
        // worked day is), so nothing is credited until the walk comes.
        assertThat(rejected.attendanceStatus()).isEqualTo(AttendanceStatus.WEEK_OFF);
        assertThat(rejected.checkInAt()).isNull();
        assertThat(rejected.checkOutAt()).isNull();
        assertThat(CreditPublications.published(jdbc, List.of(fixture.vacancyApplicationId()))).isZero();
        assertThat(creditsOn(fixture, sunday)).isEmpty();

        SweepOutcome walked = sweepService.sweepOne(fixture.vacancyApplicationId());

        // The walk reports the waiting Saturday and doesn't pay the week-off after it yet: rejected, the Saturday's
        // entry would make the day an absence, which may end the assignment before the Sunday (plan §18 AP-8, review
        // MONEY-1).
        assertThat(walked.waiting()).isEqualTo(new Waiting(fixture.vacancyApplicationId(), saturday,
                WaitingReason.APPROVAL_PENDING));
        assertThat(creditsOn(fixture, sunday)).isEmpty();

        // Once the Saturday is approved (its event credits it), the next walk pays the week-off.
        actingAs(approver, () -> approvalQueueController.approve(saturdayEntryId, null));
        awaitTheCredits(fixture);
        sweepService.sweepOne(fixture.vacancyApplicationId());

        // Paid like a Salary week-off with no row: one Salary day, which keeps the row's id.
        assertThat(creditsOn(fixture, sunday))
                .extracting(Credit::type, Credit::status, Credit::payrollMonth, Credit::attendanceId)
                .containsExactly(tuple("SALARY_DAY", "PENDING", sunday.withDayOfMonth(1),
                        rejected.approval().attendanceId()));
        // AP-6: paid as a day off, the week-off is locked. It can't be entered as worked any more.
        assertThatThrownBy(() -> recordPlainDay(maker, fixture, sunday))
                .isInstanceOfSatisfying(DayCreditedException.class, this::refusedAsCredited)
                .hasMessage(PAID_DAY_OFF_LOCKED.formatted(DATE.format(sunday)));
    }

    @Test
    void reject_aManualEntryOnADailyWeekOff_leavesAWeekOffRow_thatNeverEarns() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = aDailyAssignmentFixture(maker);
        LocalDate sunday = aPastSunday();
        LocalDate saturday = sunday.minusDays(1);
        // Day 1 is the Saturday, worked, approved and credited: with no working day before the Sunday missing or still
        // open, nothing holds the Sunday back, so what the walk does with it is the week-off's own answer (review
        // TEST-2).
        backdateEmployment(fixture, saturday);
        UUID saturdayEntryId = manualEntryId(recordPlainDay(maker, fixture, saturday));
        actingAs(approver, () -> approvalQueueController.approve(saturdayEntryId, null));
        awaitTheCredits(fixture);
        assertThat(creditsOn(fixture, saturday)).extracting(Credit::type).containsExactly("DAY");
        UUID entryId = manualEntryId(recordPlainDay(maker, fixture, sunday));

        AttendanceApprovalQueueItemResponse rejected = actingAs(approver, () -> approvalQueueController.reject(entryId,
                new RejectAttendanceRequest("The worker didn't come on the week-off.")).data());
        SweepOutcome walked = sweepService.sweepOne(fixture.vacancyApplicationId());

        // Only a Salary vacancy pays a week-off nobody worked: a Daily one never credits it. The walk passed it: the
        // settled mark is on the Sunday, and the first day it waits for is the Monday, which has no attendance yet.
        assertThat(rejected.attendanceStatus()).isEqualTo(AttendanceStatus.WEEK_OFF);
        assertThat(CreditPublications.published(jdbc, List.of(fixture.vacancyApplicationId())))
                .as("the Saturday's only: nothing is published for the week-off").isEqualTo(1);
        assertThat(creditsOn(fixture, sunday)).isEmpty();
        assertThat(payProgress.findSettledThrough(fixture.vacancyApplicationId())).hasValue(sunday);
        assertThat(walked.waiting()).isEqualTo(new Waiting(fixture.vacancyApplicationId(), sunday.plusDays(1),
                WaitingReason.ATTENDANCE_MISSING));
    }

    @Test
    void autoExit_neverCountsAWeekOffRow_andTheRowDoesntBreakTheRun() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(maker);
        // A past Sunday with a working day after it two or more days back, and the working days just before it: one
        // fewer than the run of unexcused absences that ends an assignment (AUTO_EXIT_ABSENCE_DAYS).
        LocalDate sunday = LocalDate.now(clock).minusDays(3).with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY));
        LocalDate monday = sunday.plusDays(1);
        int run = payrollSettings.getNumber(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS, monday).intValue();
        List<LocalDate> before = new ArrayList<>();
        for (LocalDate day = sunday.minusDays(1); before.size() < run - 1; day = day.minusDays(1)) {
            if (day.getDayOfWeek() != DayOfWeek.SUNDAY) {
                before.add(day);
            }
        }
        backdateEmployment(fixture, before.isEmpty() ? sunday : before.getLast());
        String reason = "The worker wasn't on site.";
        for (LocalDate day : before.reversed()) {
            UUID entryId = manualEntryId(recordPlainDay(maker, fixture, day));
            AttendanceApprovalQueueItemResponse absent = actingAs(approver,
                    () -> approvalQueueController.reject(entryId, new RejectAttendanceRequest(reason)).data());
            assertThat(absent.attendanceStatus()).as("a working day rejected is still an absence")
                    .isEqualTo(AttendanceStatus.ABSENT_UNEXCUSED);
        }
        UUID sundayEntryId = manualEntryId(recordPlainDay(maker, fixture, sunday));

        AttendanceApprovalQueueItemResponse weekOff = actingAs(approver, () -> approvalQueueController.reject(
                sundayEntryId, new RejectAttendanceRequest(reason)).data());

        // Had the rejected week-off been an absence, it would have completed the run and ended the assignment.
        assertThat(weekOff.attendanceStatus()).isEqualTo(AttendanceStatus.WEEK_OFF);
        assertThat(endedReason(fixture)).as("still active").isNull();

        // The next working day's absence completes the run: the WEEK_OFF row inside it doesn't break it.
        UUID mondayEntryId = manualEntryId(recordPlainDay(maker, fixture, monday));
        actingAs(approver, () -> approvalQueueController.reject(mondayEntryId, new RejectAttendanceRequest(reason)));

        assertThat(endedReason(fixture)).isEqualTo("AUTO_EXIT_ABSENCE");
        awaitTheEndedEvent(fixture);
    }

    // =================================================================================================
    // a Salary week-off after a working day still waiting (payroll redesign step 1h-3, plan §18 AP-8)
    // =================================================================================================

    /**
     * Review MONEY-1 (plan §18 AP-8): the walk doesn't pay a Salary week-off while a working day before it is still
     * open as a whole - here a Saturday whose manual entry waits for its decision. Rejected, that entry makes the
     * Saturday an unexcused absence (AN-2), which can complete the run that auto-exits the assignment, and an auto-exit
     * ends on the absence that triggered it (AI-4): the Sunday after it is then outside the employed days. Paid while
     * the Saturday waited, it would have stayed paid, since a paid day off is never taken back.
     */
    @Test
    void aSalaryWeekOffAfterAPendingEntry_isNotPaid_andNeverWhenRejectingTheEntryEndsTheAssignment() {
        UUID maker = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(maker);
        UUID assignmentId = fixture.vacancyApplicationId();
        // A past Sunday (the week-off) with no row, the Saturday before it, and the working days just before that
        // Saturday: one fewer than the run of unexcused absences that ends an assignment (AUTO_EXIT_ABSENCE_DAYS).
        // Day 1 is the first of them, so no working day before the Sunday lacks a row: only the Saturday's entry can
        // hold the Sunday back.
        LocalDate sunday = aPastSunday();
        LocalDate saturday = sunday.minusDays(1);
        int run = payrollSettings.getNumber(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS, saturday).intValue();
        List<LocalDate> before = new ArrayList<>();
        for (LocalDate day = saturday.minusDays(1); before.size() < run - 1; day = day.minusDays(1)) {
            if (day.getDayOfWeek() != DayOfWeek.SUNDAY) {
                before.add(day);
            }
        }
        LocalDate dayOne = before.isEmpty() ? saturday : before.getLast();
        // A run of seven or more takes in the Sunday before: that one is paid, the worker was still employed then.
        List<LocalDate> paidDaysOff = dayOne.datesUntil(saturday)
                .filter(day -> day.getDayOfWeek() == DayOfWeek.SUNDAY).toList();
        backdateEmployment(fixture, dayOne);
        String reason = "The worker wasn't on site.";
        for (LocalDate day : before.reversed()) {
            UUID entryId = manualEntryId(recordPlainDay(maker, fixture, day));
            actingAs(approver, () -> approvalQueueController.reject(entryId, new RejectAttendanceRequest(reason)));
        }
        assertThat(endedReason(fixture)).as("one absence short of the run: still active").isNull();
        // The Saturday is entered as worked, the whole shift, and the entry waits for the approver.
        ManualAttendanceResponse saturdayEntry = recordEntry(maker, fixture, saturday, at(saturday, SHIFT_START),
                at(saturday, SHIFT_END));
        assertThat(currentDecision(saturdayEntry, ApprovalSubject.MANUAL_ENTRY).status())
                .isEqualTo(ApprovalStatus.PENDING);

        SweepOutcome walked = sweepService.sweepOne(assignmentId);

        // The walk reports the Saturday, still waiting for its decision, and doesn't pay the Sunday after it: the
        // Saturday may yet become an absence that ends the assignment before the Sunday. The settled mark stops
        // before the Saturday, on the last absence (no mark at all when the Saturday is day 1).
        assertThat(walked.waiting()).isEqualTo(new Waiting(assignmentId, saturday, WaitingReason.APPROVAL_PENDING));
        assertThat(creditsOn(fixture, sunday)).as("the Sunday, while the Saturday waits").isEmpty();
        assertThat(payProgress.findSettledThrough(assignmentId))
                .isEqualTo(before.isEmpty() ? Optional.empty() : Optional.of(saturday.minusDays(1)));

        AttendanceApprovalQueueItemResponse absent = actingAs(approver, () -> approvalQueueController.reject(
                manualEntryId(saturdayEntry), new RejectAttendanceRequest(reason)).data());

        // Rejected, the entry makes the Saturday an unexcused absence (AN-2) that completes the run: the assignment is
        // auto-exited, and it ends on the Saturday (AI-4).
        assertThat(absent.attendanceStatus()).isEqualTo(AttendanceStatus.ABSENT_UNEXCUSED);
        assertThat(endedReason(fixture)).isEqualTo("AUTO_EXIT_ABSENCE");
        awaitTheEndedEvent(fixture);

        SweepOutcome settled = sweepService.sweepOne(assignmentId);

        // The Sunday is after the leaving day, so it is never paid: the walk now ends on the Saturday, finds every day
        // settled and settles the assignment, which no walk visits again. Absences pay nothing.
        assertThat(creditsOn(fixture, sunday)).as("the Sunday, after the leaving day").isEmpty();
        assertThat(settled.waiting()).isNull();
        assertThat(settled.settled()).isTrue();
        assertThat(creditDates(fixture)).as("the credited days").isEqualTo(paidDaysOff);
    }
}
