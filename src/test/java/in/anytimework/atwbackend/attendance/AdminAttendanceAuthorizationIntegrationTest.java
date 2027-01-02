package in.anytimework.atwbackend.attendance;

import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceApprovalController;
import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceApprovalQueueController;
import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceController;
import in.anytimework.atwbackend.attendance.leave.api.admin.AdminLeaveApplicationController;
import in.anytimework.atwbackend.attendance.leave.api.admin.dto.AdjustElBalanceRequest;
import in.anytimework.atwbackend.attendance.leave.api.admin.dto.ApplyLeaveRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.ApproveAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.BulkApproveAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.BulkRecordManualAttendanceRequest;
import in.anytimework.atwbackend.attendance.leave.api.admin.dto.DecideLeaveRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.ManualAttendanceResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.RecordManualAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.RejectAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.UpdateAttendanceSettingRequest;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalView;
import in.anytimework.atwbackend.attendance.application.AttendanceDetailView;
import in.anytimework.atwbackend.attendance.leave.application.LeaveApplicationService;
import in.anytimework.atwbackend.attendance.application.ManualAttendanceService;
import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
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
import in.anytimework.atwbackend.vacancy.api.admin.AdminVacancyApplicationController;
import in.anytimework.atwbackend.vacancy.api.admin.AdminVacancyController;
import in.anytimework.atwbackend.vacancy.api.admin.dto.CreateVacancyRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.DirectAssignWorkerRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyApplicationResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyResponse;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * Proves EVERY {@code attendance.*}/{@code leave_application.*} permission code (introduced by {@code
 * V54__attendance_manual_and_leave.sql}) genuinely gates its endpoint, the attendance approvals queue included
 * (payroll redesign step 1h-2, {@code AdminAttendanceApprovalQueueController}: listing and counting need {@code
 * attendance.view}, approving and rejecting need {@code attendance.approve}) - mirrors {@code
 * PayrollAuthorizationIntegrationTest}/{@code AdminVacancyApplicationAuthorizationIntegrationTest}'s exact
 * approach (the real, Spring-proxied controller bean, under a simulated {@code SecurityContext}; {@code
 * @PreAuthorize}'s method-security interceptor runs before the target method body, so every denial case
 * never actually touches the database and needs no real fixture), plus the "holding the permission is NOT
 * also denied" direction for each code, plus one super-admin-bypass sanity check.
 *
 * <p>Fixture setup calls {@code ManualAttendanceService}/{@code LeaveApplicationService} DIRECTLY (not
 * through a controller) wherever possible - neither is permission-gated (this codebase's standing
 * "service layer has zero permission checks" convention), so no simulated {@code SecurityContext} is
 * needed just to build a row the actual test then exercises under a DIFFERENT, deliberately-constructed
 * security context. The one exception is a past day that is still open (checked in, never checked out), which a
 * forgotten check-out needs: it is saved with {@code AttendanceRepository} directly ({@link #anOpenPastDay}), because
 * a fresh assignment's working days start today, so neither a punch nor a manual entry can create a past day.</p>
 *
 * <p>Since step 1h-2 every check-in, punched or entered by hand, must lie inside its shift's check-in window, and these
 * tests run on the REAL clock, so the fixture's shift is worked out from the current IST time (see
 * {@link #anAssignmentFixture}): the tests pass at any time of day, midnight included.</p>
 *
 * <p>Since the AO follow-up to step 1h-2 a manual check-in may not be earlier than the worker's acceptance (plan §18
 * AO-Q4), and the real {@code directAssign} stamps the acceptance "now", so the fixture moves it an hour back: its
 * manual entries check in half an hour ago. Day 1 stays the fixture's shift date.</p>
 *
 * <p>Since step 1h-3 a day is credited to payroll as soon as it is final: an approval that leaves a worked day final
 * publishes it, and the day-credit listener credits it after the commit, asynchronously (plan §18 AP-4). After each
 * test whatever was credited for its own assignments is deleted once the listener is done with them
 * ({@link #deleteTheCreditsOfThisTestsAssignments}); the rest of the fixture stays.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(FileStorageTestConfig.class)
class AdminAttendanceAuthorizationIntegrationTest {

    private static final String FIXED_DEV_OTP = "123456";

    @Autowired
    private AdminAttendanceApprovalController attendanceController;
    @Autowired
    private AdminAttendanceApprovalQueueController approvalQueueController;
    @Autowired
    private AdminAttendanceController onlinePunchController;
    @Autowired
    private AdminLeaveApplicationController leaveController;
    @Autowired
    private ManualAttendanceService manualAttendanceService;
    @Autowired
    private LeaveApplicationService leaveApplicationService;
    @Autowired
    private AttendanceRepository attendanceRepository;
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
    private Clock clock;
    @Autowired
    private JdbcTemplate jdbc;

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

    private static String uniqueClientIp() {
        return UUID.randomUUID().toString();
    }

    /** Copied from {@code AdminVacancyApplicationAuthorizationIntegrationTest.actingAs} - see that class's own Javadoc. */
    private <T> T actingAs(UUID adminId, Supplier<T> action) {
        AdminUser admin = adminUsers.findById(adminId).orElseThrow();
        List<String> authorityCodes = admin.isSuperAdmin()
                ? List.of("SUPER_ADMIN")
                : adminUsers.findPermissionCodes(adminId);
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

    private void actingAs(UUID adminId, Runnable action) {
        actingAs(adminId, () -> {
            action.run();
            return null;
        });
    }

    private UUID createSuperAdminActor() {
        AdminUser superAdmin = adminUsers.save(new AdminUser("attendance-authz-actor-" + unique(),
                "attendance-authz-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false));
        return superAdmin.getId();
    }

    private UUID createStaffWithPermissions(String... codes) {
        UUID setupActor = createSuperAdminActor();
        AdminRoleResponse role = actingAs(setupActor, () -> roleService.create(
                new CreateAdminRoleRequest("Attendance Authz Test " + unique(), null, List.of(codes)), "127.0.0.1", "JUnit"));
        AdminStaffResponse staff = actingAs(setupActor, () -> staffService.create(
                new CreateAdminStaffRequest(null, "attendance-authz-staff-" + unique() + "@example.com", "Authz Actor", null,
                        List.of(role.id())), "127.0.0.1", "JUnit"));
        return staff.id();
    }

    // ---- fixture: a real ACCEPTED vacancy_application (SALARY vacancy, so EL-balance tests are meaningful) ----

    /**
     * @param shiftDate  the date of the fixture's shift that takes a check-in right now
     * @param shiftStart the vacancy's shift start (the shift runs 9 hours from it)
     */
    private record AssignmentFixture(UUID vacancyApplicationId, UUID workerId, UUID companyId, LocalDate shiftDate,
                                     LocalTime shiftStart) {
    }

    /**
     * The assignment's shift takes a check-in right now, at any time of day: a 9-hour shift that starts about an hour
     * from now (IST, to the minute), so its check-in window (from {@code EARLIEST_CHECK_IN_HOURS}, seeded at 2, before
     * the start up to the end) opened about an hour ago. That shift never started yesterday, so its date is today, or
     * tomorrow when the test runs after 23:00; the vacancy starts today, so the worker is employed on it either way.
     */
    private AssignmentFixture anAssignmentFixture() {
        UUID setupActor = createSuperAdminActor();
        LocalDateTime shiftStartsAt = LocalDateTime.now(clock).plusHours(1).truncatedTo(ChronoUnit.MINUTES);
        LocalTime shiftStart = shiftStartsAt.toLocalTime();
        LocalDate startDate = LocalDate.now(clock);
        AssignmentFixture fixture = actingAs(setupActor, () -> {
            UUID industryId = industryService.create(new CreateIndustryRequest("Attendance Authz Industry " + unique())).id();
            UUID skillCategoryId = skillCategoryService.create(new CreateSkillCategoryRequest("Attendance Authz Category " + unique())).id();
            UUID designationId = designationService.create(new CreateDesignationRequest("Attendance Authz Designation " + unique(),
                    Set.of(industryId), industryId, skillCategoryId)).id();
            var stateCity = geography.listStates().stream()
                    .filter(s -> !geography.listCities(s.id()).isEmpty())
                    .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
            UUID cityId = geography.listCities(stateCity.id()).get(0).id();
            minimumWageRateRepository.saveAndFlush(new MinimumWageRate(stateCity.id(), skillCategoryId,
                    new BigDecimal("650.00"), LocalDate.of(2020, 1, 1)));

            CompanyAddressRequest address = new CompanyAddressRequest(CompanyAddressType.REGISTERED_OFFICE, true,
                    "1 Attendance Authz Street", null, stateCity.id(), cityId, "302001");
            CompanyResponse company = companyController.create(new CreateCompanyRequest("Attendance Authz Co " + unique(),
                    industryId, null, null, List.of(address), "Owner " + unique(), "owner-" + unique() + "@example.com", null)).data();
            companyController.updateStatus(company.id(), new UpdateCompanyStatusRequest(CompanyStatus.ACTIVE, null));
            UUID addressId = company.addresses().get(0).id();

            // SALARY, well above the daily minimum-wage floor converted to a monthly equivalent (650 * 26 = 16,900).
            // transportSafetyConfirmed = true: depending on the time of day the shift may touch the night shift window,
            // and publish refuses a night shift without it.
            CreateVacancyRequest createRequest = new CreateVacancyRequest(company.id(), addressId, designationId,
                    VacancyType.SALARY, 5, new BigDecimal("20000.00"), startDate, startDate.plusMonths(6),
                    shiftStart, shiftStart.plusHours(9), 30, true, true, Set.of(DayOfWeek.SUNDAY), false, List.of(), true, null, null, false, true, null);
            VacancyResponse draft = vacancyController.create(createRequest).data();
            VacancyResponse published = vacancyController.publish(draft.id()).data();

            AadhaarOtpChallengeDto challenge = intakeService.sendAadhaarOtp(uniqueAadhaar(), true, uniqueClientIp());
            AadhaarVerificationResultDto result = intakeService.verifyAadhaarOtp(challenge.verificationId(), FIXED_DEV_OTP);
            WorkerResponse worker = workerService.create(new CreateWorkerRequest("Attendance Authz", null, "Worker " + unique(), null,
                    Gender.MALE, null, uniqueMobile(), null, null, null, Set.of(designationId), designationId, Set.of(),
                    result.verificationId()));
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertThat(workerService.get(worker.id()).status()).isEqualTo(WorkerStatus.ACTIVE));

            VacancyApplicationResponse application = vacancyApplicationController
                    .directAssign(published.id(), new DirectAssignWorkerRequest(worker.id())).data();
            // Accepted an hour ago (see the class Javadoc): still before this shift ends, so day 1 is unchanged.
            jdbc.update("UPDATE vacancy_application SET responded_at = responded_at - interval '1 hour' WHERE id = ?",
                    application.id());
            return new AssignmentFixture(application.id(), worker.id(), company.id(), shiftStartsAt.toLocalDate(), shiftStart);
        });
        fixtures.add(fixture);
        return fixture;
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

    // ---- fixture: attendance days and the decisions they open -------------------------------------------

    /**
     * A manual entry for the fixture's shift that takes a check-in now: in half an hour ago, out a minute ago - both
     * inside that shift's check-in window and never in the future.
     */
    private RecordManualAttendanceRequest aManualEntryRequest(AssignmentFixture fixture) {
        Instant now = clock.instant();
        return new RecordManualAttendanceRequest(fixture.vacancyApplicationId(), fixture.shiftDate(),
                now.minus(Duration.ofMinutes(30)), now.minus(Duration.ofMinutes(1)));
    }

    /**
     * {@link #aManualEntryRequest} recorded by {@code recordedBy} through the service. Its {@code MANUAL_ENTRY}
     * decision waits for a DIFFERENT admin: the test database always holds other active super-admins, so it is never
     * self-approved.
     */
    private AttendanceDetailView aManualEntry(AssignmentFixture fixture, UUID recordedBy) {
        RecordManualAttendanceRequest entry = aManualEntryRequest(fixture);
        return manualAttendanceService.recordManualAttendance(entry.vacancyApplicationId(), entry.attendanceDate(),
                entry.checkInAt(), entry.checkOutAt(), recordedBy);
    }

    /**
     * A day three days ago, checked in at the shift start and never checked out: its shift ended long ago, at any time
     * of day. Saved with the repository - see this class's Javadoc for why.
     */
    private Attendance anOpenPastDay(AssignmentFixture fixture) {
        LocalDate date = LocalDate.now(clock).minusDays(3);
        Instant checkInAt = date.atTime(fixture.shiftStart()).atZone(clock.getZone()).toInstant();
        return attendanceRepository.save(new Attendance(fixture.vacancyApplicationId(), date, checkInAt, null, null,
                false, null, true, 0.9));
    }

    /** The id of the day's current decision about {@code subject} (the {@code approvalId} of the queue's endpoints). */
    private static UUID decisionId(AttendanceDetailView day, ApprovalSubject subject) {
        return day.row().approvals().stream()
                .filter(approval -> approval.subject() == subject)
                .map(AttendanceApprovalView::id)
                .findFirst().orElseThrow(() -> new IllegalStateException("The day has no current " + subject + " decision"));
    }

    // =================================================================================================
    // attendance.record (online check-in/check-out, AdminAttendanceController)
    // =================================================================================================

    /** Real JPEG magic bytes (FF D8 FF) so this clears ImageMagicBytes' content-type check and reaches FaceAuthService's own logic - this fixture's worker has no enrollment at all, so that is what actually rejects it. */
    private static MultipartFile aPhoto() {
        return new MockMultipartFile("file", "face.jpg", "image/jpeg", new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00});
    }

    @Test
    void checkIn_withoutRecordPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> onlinePunchController.checkIn(
                UUID.randomUUID(), aPhoto(), null, null, false, null))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void checkOut_withoutRecordPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> onlinePunchController.checkOut(
                UUID.randomUUID(), aPhoto(), null, null, false, null))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void checkIn_withRecordPermission_passesAuthorization() {
        AssignmentFixture fixture = anAssignmentFixture();
        UUID withPerm = createStaffWithPermissions("attendance.record");

        // Proves authorization passed (never AccessDeniedException) - the fixture's shift takes a check-in now and the
        // worker is employed on its date, so the check-in reaches the face check (always the last check). This
        // fixture's worker has no face enrolled at all, so FaceAuthService's own "no eligible enrollment on file"
        // guard fires, a BUSINESS rejection, not a permission one.
        actingAs(withPerm, () -> assertThatThrownBy(() -> onlinePunchController.checkIn(
                fixture.vacancyApplicationId(), aPhoto(), null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no eligible face enrollment"));
    }

    // =================================================================================================
    // attendance.view (AdminAttendanceController's get/getSetting)
    // =================================================================================================

    @Test
    void get_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> onlinePunchController.get(UUID.randomUUID()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void getSetting_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> onlinePunchController.getSetting(UUID.randomUUID()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void getSetting_withViewPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("attendance.view");

        assertThatCode(() -> actingAs(withPerm, () -> onlinePunchController.getSetting(UUID.randomUUID())))
                .doesNotThrowAnyException();
    }

    // =================================================================================================
    // updateSetting - Super-Admin only, no attendance.* permission grants it
    // =================================================================================================

    @Test
    void updateSetting_holdingEveryAttendancePermission_stillRejectedWithoutSuperAdmin() {
        UUID withEveryAttendancePerm = createStaffWithPermissions("attendance.record", "attendance.view",
                "attendance.manual_entry", "attendance.approve", "attendance.mark_forgotten_checkout");
        var request = new UpdateAttendanceSettingRequest(30, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO,
                ApprovalMode.AUTO);

        actingAs(withEveryAttendancePerm, () -> assertThatThrownBy(
                () -> onlinePunchController.updateSetting(UUID.randomUUID(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void updateSetting_superAdmin_passesAuthorization() {
        UUID superAdmin = createSuperAdminActor();
        var request = new UpdateAttendanceSettingRequest(30, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO,
                ApprovalMode.AUTO);

        // Proves authorization passed (never AccessDeniedException) - reaches the service's own "unknown
        // company" business validation instead of constructing a whole real company just for this proof.
        actingAs(superAdmin, () -> assertThatThrownBy(() -> onlinePunchController.updateSetting(UUID.randomUUID(), request))
                .isNotInstanceOf(AccessDeniedException.class));
    }

    // =================================================================================================
    // attendance.manual_entry (recordManualAttendance / recordManualAttendanceBulk)
    // =================================================================================================

    @Test
    void recordManualAttendance_withoutManualEntryPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        var request = new RecordManualAttendanceRequest(UUID.randomUUID(), LocalDate.now().minusDays(1), Instant.now(), null);

        actingAs(noPerms, () -> assertThatThrownBy(() -> attendanceController.recordManualAttendance(request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void recordManualAttendanceBulk_withoutManualEntryPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        var request = new BulkRecordManualAttendanceRequest(List.of(UUID.randomUUID()), LocalDate.now().minusDays(1), Instant.now(), null);

        actingAs(noPerms, () -> assertThatThrownBy(() -> attendanceController.recordManualAttendanceBulk(request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void recordManualAttendance_withManualEntryPermission_isAllowed() {
        AssignmentFixture fixture = anAssignmentFixture();
        UUID withPerm = createStaffWithPermissions("attendance.manual_entry");
        var request = aManualEntryRequest(fixture);

        ManualAttendanceResponse response = actingAs(withPerm, () -> attendanceController.recordManualAttendance(request).data());

        assertThat(response.row().vacancyApplicationId()).isEqualTo(fixture.vacancyApplicationId());
    }

    // =================================================================================================
    // attendance.mark_forgotten_checkout
    // =================================================================================================

    @Test
    void markForgottenCheckout_withoutPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> attendanceController.markForgottenCheckout(UUID.randomUUID()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void markForgottenCheckout_withPermission_isAllowed() {
        AssignmentFixture fixture = anAssignmentFixture();
        Attendance open = anOpenPastDay(fixture);
        UUID withPerm = createStaffWithPermissions("attendance.mark_forgotten_checkout");

        assertThatCode(() -> actingAs(withPerm, () -> attendanceController.markForgottenCheckout(open.getId())))
                .doesNotThrowAnyException();
    }

    // =================================================================================================
    // attendance.view (the approvals queue: list and summary, AdminAttendanceApprovalQueueController)
    // =================================================================================================

    @Test
    void listApprovals_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> approvalQueueController.list(null, null, null, null, null,
                null, null, null, PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void listApprovals_withViewPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("attendance.view");

        assertThatCode(() -> actingAs(withPerm, () -> approvalQueueController.list(null, null, null, null, null,
                null, null, null, PageRequest.of(0, 20))))
                .doesNotThrowAnyException();
    }

    @Test
    void approvalSummary_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> approvalQueueController.summary(null, null, null))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void approvalSummary_withViewPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("attendance.view");

        assertThatCode(() -> actingAs(withPerm, () -> approvalQueueController.summary(null, null, null)))
                .doesNotThrowAnyException();
    }

    // =================================================================================================
    // attendance.approve (the approvals queue: approve, reject and bulk approve)
    // =================================================================================================

    @Test
    void approveRequest_withoutApprovePermission_isRejected() {
        // Holding attendance.view (enough to SEE the queue) does not let a caller decide a request.
        UUID viewOnly = createStaffWithPermissions("attendance.view");
        var request = new ApproveAttendanceRequest(null, null, null);

        actingAs(viewOnly, () -> assertThatThrownBy(() -> approvalQueueController.approve(UUID.randomUUID(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void approveRequest_withApprovePermission_isAllowed() {
        AssignmentFixture fixture = anAssignmentFixture();
        // A DIFFERENT admin recorded it than the one approving - a manual entry is always decided by someone else.
        UUID recorder = createStaffWithPermissions("attendance.manual_entry");
        UUID approvalId = decisionId(aManualEntry(fixture, recorder), ApprovalSubject.MANUAL_ENTRY);
        UUID withPerm = createStaffWithPermissions("attendance.approve");
        var request = new ApproveAttendanceRequest(null, null, null);

        assertThatCode(() -> actingAs(withPerm, () -> approvalQueueController.approve(approvalId, request)))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectRequest_withoutApprovePermission_isRejected() {
        // Holding attendance.view (enough to SEE the queue) does not let a caller decide a request.
        UUID viewOnly = createStaffWithPermissions("attendance.view");
        var request = new RejectAttendanceRequest("The worker was on leave that day.");

        actingAs(viewOnly, () -> assertThatThrownBy(() -> approvalQueueController.reject(UUID.randomUUID(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void rejectRequest_withApprovePermission_isAllowed() {
        AssignmentFixture fixture = anAssignmentFixture();
        // A DIFFERENT admin recorded it than the one rejecting - same maker-checker rule as approving.
        UUID recorder = createStaffWithPermissions("attendance.manual_entry");
        UUID approvalId = decisionId(aManualEntry(fixture, recorder), ApprovalSubject.MANUAL_ENTRY);
        UUID withPerm = createStaffWithPermissions("attendance.approve");
        var request = new RejectAttendanceRequest("The worker was on leave that day.");

        assertThatCode(() -> actingAs(withPerm, () -> approvalQueueController.reject(approvalId, request)))
                .doesNotThrowAnyException();
    }

    @Test
    void bulkApprove_withoutApprovePermission_isRejected() {
        // Holding attendance.view (enough to SEE the queue) does not let a caller decide a request.
        UUID viewOnly = createStaffWithPermissions("attendance.view");
        var request = new BulkApproveAttendanceRequest(List.of(UUID.randomUUID()));

        actingAs(viewOnly, () -> assertThatThrownBy(() -> approvalQueueController.bulkApprove(request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void bulkApprove_withApprovePermission_isAllowed() {
        AssignmentFixture fixture = anAssignmentFixture();
        UUID flagger = createStaffWithPermissions("attendance.mark_forgotten_checkout");
        AttendanceDetailView flagged = manualAttendanceService.markForgottenCheckout(anOpenPastDay(fixture).getId(), flagger);
        UUID withPerm = createStaffWithPermissions("attendance.approve");
        var request = new BulkApproveAttendanceRequest(List.of(decisionId(flagged, ApprovalSubject.FORGOTTEN_CHECKOUT)));

        // A bulk failure is reported in the result, never thrown - so the result itself shows the approval went through.
        BulkActionResult result = actingAs(withPerm, () -> approvalQueueController.bulkApprove(request).data());

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).isEmpty();
    }

    // =================================================================================================
    // attendance.view (reports)
    // =================================================================================================

    @Test
    void dailyReport_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(
                () -> attendanceController.dailyReport(LocalDate.now(), null, null, null, null, PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void monthlyRegister_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(
                () -> attendanceController.monthlyRegister(UUID.randomUUID(), null, YearMonth.now()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void history_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> attendanceController.history(UUID.randomUUID()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void history_withViewPermission_passesTheCheck_anUnknownDayIsNotFound() {
        UUID withPerm = createStaffWithPermissions("attendance.view");

        actingAs(withPerm, () -> assertThatThrownBy(() -> attendanceController.history(UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class));
    }

    @Test
    void dailyReport_withViewPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("attendance.view");

        assertThatCode(() -> actingAs(withPerm, () ->
                attendanceController.dailyReport(LocalDate.now(), null, null, null, null, PageRequest.of(0, 20))))
                .doesNotThrowAnyException();
    }

    // =================================================================================================
    // leave_application.apply
    // =================================================================================================

    @Test
    void applyLeave_withoutApplyPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        var request = new ApplyLeaveRequest(UUID.randomUUID(), LocalDate.now().plusDays(10));

        actingAs(noPerms, () -> assertThatThrownBy(() -> leaveController.apply(request)).isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void applyLeave_withApplyPermission_isAllowed() {
        AssignmentFixture fixture = anAssignmentFixture();
        UUID withPerm = createStaffWithPermissions("leave_application.apply");
        var request = new ApplyLeaveRequest(fixture.vacancyApplicationId(), LocalDate.now().plusDays(10));

        assertThatCode(() -> actingAs(withPerm, () -> leaveController.apply(request))).doesNotThrowAnyException();
    }

    // =================================================================================================
    // leave_application.approve
    // =================================================================================================

    @Test
    void decideLeave_withoutApprovePermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        var request = new DecideLeaveRequest(true);

        actingAs(noPerms, () -> assertThatThrownBy(() -> leaveController.decide(UUID.randomUUID(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void decideLeave_withApprovePermission_isAllowed() {
        AssignmentFixture fixture = anAssignmentFixture();
        var applied = leaveApplicationService.apply(fixture.vacancyApplicationId(), LocalDate.now().plusDays(10));
        UUID withPerm = createStaffWithPermissions("leave_application.approve");
        var request = new DecideLeaveRequest(true);

        assertThatCode(() -> actingAs(withPerm, () -> leaveController.decide(applied.id(), request))).doesNotThrowAnyException();
    }

    // =================================================================================================
    // leave_application.view
    // =================================================================================================

    @Test
    void listLeaveApplications_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> leaveController.list(UUID.randomUUID(), PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void listLeaveApplications_withViewPermission_isAllowed() {
        AssignmentFixture fixture = anAssignmentFixture();
        UUID withPerm = createStaffWithPermissions("leave_application.view");

        assertThatCode(() -> actingAs(withPerm, () -> leaveController.list(fixture.vacancyApplicationId(), PageRequest.of(0, 20))))
                .doesNotThrowAnyException();
    }

    // =================================================================================================
    // leave_application.el_balance_manage
    // =================================================================================================

    @Test
    void getElBalance_withoutPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> leaveController.getElBalance(UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void adjustElBalance_withoutPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        var request = new AdjustElBalanceRequest(UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("5"));

        actingAs(noPerms, () -> assertThatThrownBy(() -> leaveController.adjustElBalance(request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void adjustElBalance_withPermission_isAllowed() {
        AssignmentFixture fixture = anAssignmentFixture();
        UUID withPerm = createStaffWithPermissions("leave_application.el_balance_manage");
        var request = new AdjustElBalanceRequest(fixture.workerId(), fixture.companyId(), new BigDecimal("12"));

        assertThatCode(() -> actingAs(withPerm, () -> leaveController.adjustElBalance(request))).doesNotThrowAnyException();
    }

    // ---- sanity check the other direction too: super-admin bypasses every permission check -----------

    @Test
    void superAdmin_bypassesEveryAttendanceAndLeaveApplicationPermissionCheck() {
        AssignmentFixture fixture = anAssignmentFixture();
        UUID superAdmin = createSuperAdminActor();
        // Requested by a DIFFERENT (non-super-admin) admin, via the services directly, so the super-admin's own
        // reject/approve calls below exercise the PERMISSION bypass, not "may a maker decide their own request" -
        // that business rule (a manual entry is decided by a different admin) is orthogonal to this test's point.
        UUID otherAdmin = createStaffWithPermissions("attendance.manual_entry", "attendance.mark_forgotten_checkout");
        UUID toReject = decisionId(aManualEntry(fixture, otherAdmin), ApprovalSubject.MANUAL_ENTRY);
        AttendanceDetailView flagged = manualAttendanceService.markForgottenCheckout(anOpenPastDay(fixture).getId(), otherAdmin);
        UUID toApprove = decisionId(flagged, ApprovalSubject.FORGOTTEN_CHECKOUT);

        assertThatCode(() -> actingAs(superAdmin, () -> {
            attendanceController.dailyReport(LocalDate.now(), null, null, null, null, PageRequest.of(0, 20));
            attendanceController.monthlyRegister(fixture.vacancyApplicationId(), null, YearMonth.now());
            approvalQueueController.list(null, null, null, null, fixture.vacancyApplicationId(), null, null, null,
                    PageRequest.of(0, 20));
            approvalQueueController.summary(null, null, fixture.vacancyApplicationId());
            approvalQueueController.approve(toApprove, new ApproveAttendanceRequest(null, null, null));
            approvalQueueController.reject(toReject, new RejectAttendanceRequest("Entered for the wrong day."));
            // The rejected entry made the day an absence; a corrected entry may be recorded for it (plan §18 AN-2).
            attendanceController.recordManualAttendance(aManualEntryRequest(fixture));
            // Already decided, so it comes back as a failure in the result - a bulk approval never throws for an item.
            approvalQueueController.bulkApprove(new BulkApproveAttendanceRequest(List.of(toReject)));
            leaveController.apply(new ApplyLeaveRequest(fixture.vacancyApplicationId(), LocalDate.now().plusDays(20)));
            leaveController.list(fixture.vacancyApplicationId(), PageRequest.of(0, 20));
            leaveController.getElBalance(fixture.workerId(), fixture.companyId());
            // The online-punch controller's own permission-gated endpoints - checkIn/checkOut are
            // deliberately NOT called here (the stub face-auth adapter's random embedding would fail the
            // 1:1 match, a BUSINESS rejection that would wrongly fail this AUTHORIZATION-only assertion).
            onlinePunchController.get(flagged.row().id());
            onlinePunchController.getSetting(fixture.companyId());
            onlinePunchController.updateSetting(fixture.companyId(),
                    new UpdateAttendanceSettingRequest(30, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO, null));
        })).doesNotThrowAnyException();
    }
}
