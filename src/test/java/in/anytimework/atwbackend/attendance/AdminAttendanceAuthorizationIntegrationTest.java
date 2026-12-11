package in.anytimework.atwbackend.attendance;

import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceApprovalController;
import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceController;
import in.anytimework.atwbackend.attendance.api.admin.AdminLeaveApplicationController;
import in.anytimework.atwbackend.attendance.api.admin.dto.AdjustElBalanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.ApplyLeaveRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.ApproveAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.BulkRecordManualAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.DecideLeaveRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.ManualAttendanceResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.RecordManualAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.UpdateAttendanceSettingRequest;
import in.anytimework.atwbackend.attendance.application.AttendanceDetailView;
import in.anytimework.atwbackend.attendance.application.LeaveApplicationService;
import in.anytimework.atwbackend.attendance.application.ManualAttendanceService;
import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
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
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateMinimumWageRateRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateSkillCategoryRequest;
import in.anytimework.atwbackend.masterdata.application.DesignationService;
import in.anytimework.atwbackend.masterdata.application.IndustryService;
import in.anytimework.atwbackend.masterdata.application.MinimumWageRateService;
import in.anytimework.atwbackend.masterdata.application.SkillCategoryService;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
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
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * Proves EVERY new {@code attendance.*}/{@code leave_application.*} permission code (introduced by {@code
 * V54__attendance_manual_and_leave.sql}) genuinely gates its endpoint - mirrors {@code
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
 * security context.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(FileStorageTestConfig.class)
class AdminAttendanceAuthorizationIntegrationTest {

    private static final String FIXED_DEV_OTP = "123456";

    @Autowired
    private AdminAttendanceApprovalController attendanceController;
    @Autowired
    private AdminAttendanceController onlinePunchController;
    @Autowired
    private AdminLeaveApplicationController leaveController;
    @Autowired
    private ManualAttendanceService manualAttendanceService;
    @Autowired
    private LeaveApplicationService leaveApplicationService;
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
    private AdminRoleService roleService;
    @Autowired
    private AdminStaffService staffService;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;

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

    /**
     * A 9 AM check-in instant anchored to {@code attendanceDate} itself - deliberately NOT {@code
     * Instant.now().minus(Duration.ofHours(N))}, which lands on a DIFFERENT calendar day than {@code
     * attendanceDate} whenever the suite happens to run before roughly N:00 local time, silently tripping
     * {@code chk_attendance_check_out_not_before_check_in} against the forgotten-checkout flow's own
     * scheduled-shift-end stand-in (confirmed empirically - this exact flake fired during this round's own
     * verification run).
     */
    private static Instant aCheckInAt(LocalDate attendanceDate) {
        return attendanceDate.atTime(9, 0).atZone(java.time.ZoneId.systemDefault()).toInstant();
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

    private record AssignmentFixture(UUID vacancyApplicationId, UUID workerId, UUID companyId) {
    }

    private AssignmentFixture anAssignmentFixture() {
        UUID setupActor = createSuperAdminActor();
        return actingAs(setupActor, () -> {
            UUID industryId = industryService.create(new CreateIndustryRequest("Attendance Authz Industry " + unique())).id();
            UUID skillCategoryId = skillCategoryService.create(new CreateSkillCategoryRequest("Attendance Authz Category " + unique())).id();
            UUID designationId = designationService.create(new CreateDesignationRequest("Attendance Authz Designation " + unique(),
                    Set.of(industryId), industryId, skillCategoryId)).id();
            var stateCity = geography.listStates().stream()
                    .filter(s -> !geography.listCities(s.id()).isEmpty())
                    .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
            UUID cityId = geography.listCities(stateCity.id()).get(0).id();
            minimumWageRateService.create(new CreateMinimumWageRateRequest(stateCity.id(), skillCategoryId,
                    new BigDecimal("650.00"), LocalDate.of(2020, 1, 1)));

            CompanyAddressRequest address = new CompanyAddressRequest(CompanyAddressType.REGISTERED_OFFICE, true,
                    "1 Attendance Authz Street", null, stateCity.id(), cityId, "302001");
            CompanyResponse company = companyController.create(new CreateCompanyRequest("Attendance Authz Co " + unique(),
                    industryId, null, null, List.of(address), "Owner " + unique(), "owner-" + unique() + "@example.com", null)).data();
            companyController.updateStatus(company.id(), new UpdateCompanyStatusRequest(CompanyStatus.ACTIVE, null));
            UUID addressId = company.addresses().get(0).id();

            // SALARY, well above the daily minimum-wage floor converted to a monthly equivalent (650 * 26 = 16,900).
            LocalDate startDate = LocalDate.now().plusDays(7);
            CreateVacancyRequest createRequest = new CreateVacancyRequest(company.id(), addressId, designationId,
                    VacancyType.SALARY, 5, new BigDecimal("20000.00"), startDate, startDate.plusMonths(6),
                    LocalTime.of(9, 0), LocalTime.of(18, 0), 30, true, true, Set.of(DayOfWeek.SUNDAY), false, null, null,
                    null, null, new BigDecimal("9.00"), null, false, null, null, false, true, null, null);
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
            return new AssignmentFixture(application.id(), worker.id(), company.id());
        });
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

        // Proves authorization passed (never AccessDeniedException) - this fixture's worker has no face
        // enrolled at all, so FaceAuthService's own "no eligible enrollment on file" guard fires, a
        // BUSINESS rejection, not a permission one.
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
        var request = new UpdateAttendanceSettingRequest(30, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO);

        actingAs(withEveryAttendancePerm, () -> assertThatThrownBy(
                () -> onlinePunchController.updateSetting(UUID.randomUUID(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void updateSetting_superAdmin_passesAuthorization() {
        UUID superAdmin = createSuperAdminActor();
        var request = new UpdateAttendanceSettingRequest(30, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO);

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
        var request = new RecordManualAttendanceRequest(fixture.vacancyApplicationId(), LocalDate.now().minusDays(1),
                Instant.now().minus(Duration.ofHours(8)), Instant.now());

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
        UUID recorder = createStaffWithPermissions("attendance.manual_entry");
        AttendanceDetailView created = manualAttendanceService.recordManualAttendance(fixture.vacancyApplicationId(),
                LocalDate.now().minusDays(1), aCheckInAt(LocalDate.now().minusDays(1)), null, recorder);
        UUID withPerm = createStaffWithPermissions("attendance.mark_forgotten_checkout");

        assertThatCode(() -> actingAs(withPerm, () -> attendanceController.markForgottenCheckout(created.row().id())))
                .doesNotThrowAnyException();
    }

    // =================================================================================================
    // attendance.approve
    // =================================================================================================

    @Test
    void approveAttendance_withoutPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        var request = new ApproveAttendanceRequest(null);

        actingAs(noPerms, () -> assertThatThrownBy(() -> attendanceController.approveAttendance(UUID.randomUUID(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void approveAttendance_withPermission_isAllowed() {
        AssignmentFixture fixture = anAssignmentFixture();
        // A DIFFERENT admin recorded it than the one approving - attendance.approve's own validation requires this.
        UUID recorder = createStaffWithPermissions("attendance.manual_entry");
        AttendanceDetailView created = manualAttendanceService.recordManualAttendance(fixture.vacancyApplicationId(),
                LocalDate.now().minusDays(1), Instant.now().minus(Duration.ofHours(10)), Instant.now().minus(Duration.ofHours(1)), recorder);
        UUID withPerm = createStaffWithPermissions("attendance.approve");
        var request = new ApproveAttendanceRequest(null);

        assertThatCode(() -> actingAs(withPerm, () -> attendanceController.approveAttendance(created.row().id(), request)))
                .doesNotThrowAnyException();
    }

    // =================================================================================================
    // attendance.view (reports)
    // =================================================================================================

    @Test
    void dailyReport_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(
                () -> attendanceController.dailyReport(LocalDate.now(), null, null, null, null, null, PageRequest.of(0, 20)))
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
    void dailyReport_withViewPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("attendance.view");

        assertThatCode(() -> actingAs(withPerm, () ->
                attendanceController.dailyReport(LocalDate.now(), null, null, null, null, null, PageRequest.of(0, 20))))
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
        // Recorded by a DIFFERENT (non-super-admin) actor, via the service directly, so the super-admin's
        // own approveAttendance call below exercises the PERMISSION bypass, not "can a different admin
        // approve it" - that business rule (never the same admin twice) is orthogonal to this test's point
        // and would otherwise reject the super-admin's own prior recording of the very same row.
        UUID otherRecorder = createStaffWithPermissions("attendance.manual_entry");
        AttendanceDetailView toApprove = manualAttendanceService.recordManualAttendance(fixture.vacancyApplicationId(),
                LocalDate.now().minusDays(2), Instant.now().minus(Duration.ofHours(30)), Instant.now().minus(Duration.ofHours(22)), otherRecorder);

        assertThatCode(() -> actingAs(superAdmin, () -> {
            attendanceController.dailyReport(LocalDate.now(), null, null, null, null, null, PageRequest.of(0, 20));
            attendanceController.monthlyRegister(fixture.vacancyApplicationId(), null, YearMonth.now());
            attendanceController.recordManualAttendance(new RecordManualAttendanceRequest(
                    fixture.vacancyApplicationId(), LocalDate.now().minusDays(1), Instant.now().minus(Duration.ofHours(8)), Instant.now()));
            attendanceController.approveAttendance(toApprove.row().id(), new ApproveAttendanceRequest(null));
            leaveController.apply(new ApplyLeaveRequest(fixture.vacancyApplicationId(), LocalDate.now().plusDays(20)));
            leaveController.list(fixture.vacancyApplicationId(), PageRequest.of(0, 20));
            leaveController.getElBalance(fixture.workerId(), fixture.companyId());
            // The online-punch controller's own permission-gated endpoints - checkIn/checkOut are
            // deliberately NOT called here (the stub face-auth adapter's random embedding would fail the
            // 1:1 match, a BUSINESS rejection that would wrongly fail this AUTHORIZATION-only assertion).
            onlinePunchController.get(toApprove.row().id());
            onlinePunchController.getSetting(fixture.companyId());
            onlinePunchController.updateSetting(fixture.companyId(),
                    new UpdateAttendanceSettingRequest(30, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO));
        })).doesNotThrowAnyException();
    }
}
