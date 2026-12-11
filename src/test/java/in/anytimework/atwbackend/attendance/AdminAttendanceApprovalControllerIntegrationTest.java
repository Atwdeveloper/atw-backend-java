package in.anytimework.atwbackend.attendance;

import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceApprovalController;
import in.anytimework.atwbackend.attendance.api.admin.AdminLeaveApplicationController;
import in.anytimework.atwbackend.attendance.api.admin.dto.AdjustElBalanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.ApplyLeaveRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.ApproveAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceReportRowResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.BulkRecordManualAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.DecideLeaveRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.LeaveApplicationResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.ManualAttendanceResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.RecordManualAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.WorkerElBalanceResponse;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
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
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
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
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;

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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * Full controller-level coverage (calls the real, Spring-proxied controller bean directly, real Postgres -
 * same convention as {@code AdminVacancyApplicationControllerIntegrationTest}) for {@code
 * AdminAttendanceApprovalController}/{@code AdminLeaveApplicationController}'s core flows (manual entry,
 * forgotten-checkout, leave applications, EL balance, reports). Authorization ITSELF is covered separately
 * by {@code AdminAttendanceAuthorizationIntegrationTest}; every call here nonetheless runs under a
 * throwaway super-admin {@code actingAs} context (never omitted) - {@code @PreAuthorize} intercepts every
 * proxied bean invocation regardless of whether it reached the controller via an HTTP request or a direct
 * test call, so SOME authenticated context is required even when authorization is not what this file is
 * testing.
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

    @Autowired
    private AdminAttendanceApprovalController attendanceController;
    @Autowired
    private AdminLeaveApplicationController leaveController;
    @Autowired
    private in.anytimework.atwbackend.attendance.application.LeaveLookup leaveLookup;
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

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String uniqueMobile() {
        return "9" + String.valueOf(System.nanoTime()).substring(0, 9);
    }

    private static String uniqueAadhaar() {
        return String.valueOf(100000000000L + Math.abs(UUID.randomUUID().getMostSignificantBits() % 899999999999L));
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

    private record AssignmentFixture(UUID vacancyApplicationId, UUID workerId, UUID companyId) {
    }

    private AssignmentFixture anAssignmentFixture(UUID actor) {
        return actingAs(actor, () -> {
            UUID industryId = industryService.create(new CreateIndustryRequest("Attendance IT Industry " + unique())).id();
            UUID skillCategoryId = skillCategoryService.create(new CreateSkillCategoryRequest("Attendance IT Category " + unique())).id();
            UUID designationId = designationService.create(new CreateDesignationRequest("Attendance IT Designation " + unique(),
                    Set.of(industryId), industryId, skillCategoryId)).id();
            var stateCity = geography.listStates().stream()
                    .filter(s -> !geography.listCities(s.id()).isEmpty())
                    .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
            UUID cityId = geography.listCities(stateCity.id()).get(0).id();
            minimumWageRateService.create(new CreateMinimumWageRateRequest(stateCity.id(), skillCategoryId,
                    new BigDecimal("650.00"), LocalDate.of(2020, 1, 1)));

            CompanyAddressRequest address = new CompanyAddressRequest(CompanyAddressType.REGISTERED_OFFICE, true,
                    "1 Attendance IT Street", null, stateCity.id(), cityId, "302001");
            CompanyResponse company = companyController.create(new CreateCompanyRequest("Attendance IT Co " + unique(),
                    industryId, null, null, List.of(address), "Owner " + unique(), "owner-" + unique() + "@example.com", null)).data();
            companyController.updateStatus(company.id(), new UpdateCompanyStatusRequest(CompanyStatus.ACTIVE, null));
            UUID addressId = company.addresses().get(0).id();

            LocalDate startDate = LocalDate.now().plusDays(7);
            CreateVacancyRequest createRequest = new CreateVacancyRequest(company.id(), addressId, designationId,
                    VacancyType.SALARY, 5, new BigDecimal("20000.00"), startDate, startDate.plusMonths(6),
                    LocalTime.of(9, 0), LocalTime.of(18, 0), 30, true, true, Set.of(DayOfWeek.SUNDAY), false, null, null,
                    null, null, new BigDecimal("9.00"), null, false, null, null, false, true, null, null);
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
            return new AssignmentFixture(application.id(), worker.id(), company.id());
        });
    }

    // =================================================================================================
    // manual entry
    // =================================================================================================

    @Test
    void recordManualAttendance_happyPath_createsPresentRow() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);
        var request = new RecordManualAttendanceRequest(fixture.vacancyApplicationId(), LocalDate.now().minusDays(1),
                Instant.now().minus(Duration.ofHours(9)), Instant.now().minus(Duration.ofHours(1)));

        ManualAttendanceResponse response = actingAs(actor, () -> attendanceController.recordManualAttendance(request).data());

        assertThat(response.row().vacancyApplicationId()).isEqualTo(fixture.vacancyApplicationId());
        assertThat(response.row().entryMethod().name()).isEqualTo("MANUAL");
    }

    @Test
    void recordManualAttendanceBulk_oneUnknownAssignment_partialSuccess() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);
        var request = new BulkRecordManualAttendanceRequest(List.of(fixture.vacancyApplicationId(), UUID.randomUUID()),
                LocalDate.now().minusDays(1), Instant.now().minus(Duration.ofHours(9)), Instant.now().minus(Duration.ofHours(1)));

        var result = actingAs(actor, () -> attendanceController.recordManualAttendanceBulk(request).data());

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).hasSize(1);
    }

    // =================================================================================================
    // forgotten checkout + approve (two DIFFERENT admins: the recorder and the approver)
    // =================================================================================================

    @Test
    void forgottenCheckout_thenApproveWithLaterTime_isRejected() {
        UUID recorder = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(recorder);
        var recorded = actingAs(recorder, () -> attendanceController.recordManualAttendance(new RecordManualAttendanceRequest(
                fixture.vacancyApplicationId(), LocalDate.now().minusDays(1), aCheckInAt(LocalDate.now().minusDays(1)), null)).data());
        var flagged = actingAs(approver, () -> attendanceController.markForgottenCheckout(recorded.row().id()).data());
        assertThat(flagged.row().checkOutPrefilled()).isTrue();

        // The scheduled shift-end is 18:00 that day; an edit to a time clearly after it must be rejected.
        Instant wayAfterShiftEnd = Instant.now().plus(Duration.ofDays(10));
        var request = new ApproveAttendanceRequest(wayAfterShiftEnd);

        assertThatThrownBy(() -> actingAs(approver, () -> attendanceController.approveAttendance(flagged.row().id(), request)))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void forgottenCheckout_thenApprove_succeeds() {
        UUID recorder = createSuperAdminActor();
        UUID approver = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(recorder);
        var recorded = actingAs(recorder, () -> attendanceController.recordManualAttendance(new RecordManualAttendanceRequest(
                fixture.vacancyApplicationId(), LocalDate.now().minusDays(1), aCheckInAt(LocalDate.now().minusDays(1)), null)).data());
        var flagged = actingAs(approver, () -> attendanceController.markForgottenCheckout(recorded.row().id()).data());

        var approved = actingAs(approver, () -> attendanceController.approveAttendance(flagged.row().id(), new ApproveAttendanceRequest(null)).data());

        assertThat(approved.row().approvalStatus()).isEqualTo(ApprovalStatus.APPROVED);
    }

    @Test
    void recordManualAttendance_forgottenCheckoutPendingApproval_editedTimeAfterCeiling_isRejected() {
        UUID recorder = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(recorder);
        var recorded = actingAs(recorder, () -> attendanceController.recordManualAttendance(new RecordManualAttendanceRequest(
                fixture.vacancyApplicationId(), LocalDate.now().minusDays(1), aCheckInAt(LocalDate.now().minusDays(1)), null)).data());
        actingAs(recorder, () -> attendanceController.markForgottenCheckout(recorded.row().id()));

        // Re-entering the SAME day through the plain manual-entry endpoint must not be able to sneak a
        // check-out time past the scheduled shift-end either - the forgotten-checkout ceiling must hold
        // regardless of which endpoint is used to edit the row (see ManualAttendanceService.recordOne).
        var wayAfterShiftEnd = Instant.now().plus(Duration.ofDays(10));
        var request = new RecordManualAttendanceRequest(fixture.vacancyApplicationId(), LocalDate.now().minusDays(1),
                Instant.now().minus(Duration.ofHours(9)), wayAfterShiftEnd);

        assertThatThrownBy(() -> actingAs(recorder, () -> attendanceController.recordManualAttendance(request)))
                .isInstanceOf(BusinessRuleException.class);
    }

    // =================================================================================================
    // reports
    // =================================================================================================

    @Test
    void dailyReport_findsTheRecordedRowOnThatDate() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);
        LocalDate date = LocalDate.now().minusDays(2);
        actingAs(actor, () -> attendanceController.recordManualAttendance(new RecordManualAttendanceRequest(
                fixture.vacancyApplicationId(), date, Instant.now().minus(Duration.ofHours(50)), Instant.now().minus(Duration.ofHours(42)))));

        var page = actingAs(actor, () -> attendanceController.dailyReport(
                date, fixture.vacancyApplicationId(), null, null, null, null, PageRequest.of(0, 20)).data());

        assertThat(page.content()).extracting(AttendanceReportRowResponse::vacancyApplicationId).contains(fixture.vacancyApplicationId());
    }

    @Test
    void monthlyRegister_byVacancyApplicationId_returnsRowsInThatMonth() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);
        LocalDate date = LocalDate.now().minusDays(1);
        actingAs(actor, () -> attendanceController.recordManualAttendance(new RecordManualAttendanceRequest(
                fixture.vacancyApplicationId(), date, Instant.now().minus(Duration.ofHours(25)), Instant.now().minus(Duration.ofHours(17)))));

        var rows = actingAs(actor, () -> attendanceController.monthlyRegister(fixture.vacancyApplicationId(), null, YearMonth.from(date)).data());

        assertThat(rows).extracting(AttendanceReportRowResponse::attendanceDate).contains(date);
    }

    @Test
    void monthlyRegister_withBothIdentifiers_isRejected() {
        UUID actor = createSuperAdminActor();

        assertThatThrownBy(() -> actingAs(actor, () -> attendanceController.monthlyRegister(UUID.randomUUID(), UUID.randomUUID(), YearMonth.now())))
                .isInstanceOf(Exception.class);
    }

    // =================================================================================================
    // leave applications + EL balance
    // =================================================================================================

    @Test
    void applyLeave_duplicateForSameDate_isRejected() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);
        LocalDate leaveDate = LocalDate.now().plusDays(15);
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
                new ApplyLeaveRequest(fixture.vacancyApplicationId(), LocalDate.now().plusDays(15))).data());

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
        LocalDate leaveDate = LocalDate.now().plusDays(20);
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
                new ApplyLeaveRequest(fixture.vacancyApplicationId(), LocalDate.now().plusDays(16))).data());
        actingAs(actor, () -> leaveController.decide(applied.id(), new DecideLeaveRequest(true))); // consumes 1, leaving 1 used / 2 available

        assertThatThrownBy(() -> actingAs(actor, () ->
                leaveController.adjustElBalance(new AdjustElBalanceRequest(fixture.workerId(), fixture.companyId(), BigDecimal.ZERO))))
                .isInstanceOf(Exception.class);
    }
}
