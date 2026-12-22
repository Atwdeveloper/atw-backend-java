package in.anytimework.atwbackend.attendance;

import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceController;
import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceSettingResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.UpdateAttendanceSettingRequest;
import in.anytimework.atwbackend.attendance.application.AttendanceTimeLimitException;
import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceApprovalRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceSetting;
import in.anytimework.atwbackend.attendance.domain.AttendanceSettingRepository;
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
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.vacancy.api.admin.AdminVacancyApplicationController;
import in.anytimework.atwbackend.vacancy.api.admin.AdminVacancyController;
import in.anytimework.atwbackend.vacancy.api.admin.dto.CreateVacancyRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.DirectAssignWorkerRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.RemoveWorkerRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyApplicationResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyResponse;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.WorkerRemovalReason;
import in.anytimework.atwbackend.worker.api.admin.dto.CreateWorkerRequest;
import in.anytimework.atwbackend.worker.api.admin.dto.WorkerResponse;
import in.anytimework.atwbackend.worker.application.WorkerService;
import in.anytimework.atwbackend.worker.domain.Gender;
import in.anytimework.atwbackend.worker.domain.WorkerStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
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
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * Full controller-level coverage (calls the real, Spring-proxied controller bean directly, real Postgres -
 * same convention as the rest of this module's integration tests) for {@code AdminAttendanceController} -
 * the ONLINE check-in/check-out + company attendance-setting controller. Authorization itself is covered
 * separately by {@code AdminAttendanceAuthorizationIntegrationTest}; every call here still runs under a
 * throwaway super-admin {@code actingAs} context, since {@code @PreAuthorize} intercepts a direct proxied-
 * bean call exactly as it would a real HTTP request.
 *
 * <p>No "check-in succeeds" test exists here deliberately: it would need a real face enrollment plus the
 * wired face-auth adapter in the {@code test} profile producing a fresh random embedding per call (see
 * {@code StubFaceAuthAdapter}'s own Javadoc) to happen to clear the match threshold - neither a genuine
 * 1:1 MATCH nor a genuine enrolled-but-MISMATCHED comparison is reliably reproducible at this level; both
 * are covered by {@code AttendanceServiceTest}'s own mocked-face-auth unit tests instead. What IS reliably
 * reproducible here, without enrolling anything, is FaceAuthService's fast-fail "no eligible enrollment on
 * file at all" guard, so that is what this class's face-auth-adjacent tests exercise - plus the shift's time
 * limits (payroll redesign step 1h-2), which are checked before the face: a check-in outside every check-in window
 * ({@code CHECK_IN_CLOSED}) and a check-out after the forgotten check-out cut-off ({@code CHECK_OUT_CLOSED}, whose
 * forgotten check-out flag must be saved even though the request fails). The same face guard shows the opposite for a
 * check-in: the flag it puts on an earlier open day past its cut-off is rolled back when the face refuses the check-in
 * (plan §18 AO-8).</p>
 *
 * <p>These tests run on the REAL clock, at any time of day, so every shift that must (or must not) take a check-in
 * "now" is worked out from the current IST time (the application clock's zone) - see
 * {@link #anAssignmentFixtureWhoseShiftIsOpenNow}.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(FileStorageTestConfig.class)
class AdminAttendanceControllerIntegrationTest {

    private static final String FIXED_DEV_OTP = "123456";

    @Autowired
    private AdminAttendanceController attendanceController;
    @Autowired
    private AttendanceRepository attendanceRepository;
    @Autowired
    private AttendanceApprovalRepository approvalRepository;
    @Autowired
    private AttendanceSettingRepository settingRepository;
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
    private Clock clock;

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String uniqueMobile() {
        return "9" + String.valueOf(System.nanoTime()).substring(0, 9);
    }

    private static String uniqueAadhaar() {
        return String.valueOf(100000000000L + Math.abs(UUID.randomUUID().getMostSignificantBits() % 899999999999L));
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
        AdminUser superAdmin = adminUsers.save(new AdminUser("attendance-punch-it-actor-" + unique(),
                "attendance-punch-it-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false));
        return superAdmin.getId();
    }

    /** Real JPEG magic bytes (FF D8 FF) so this clears ImageMagicBytes' content-type check and reaches FaceAuthService's own logic - this worker has no enrollment at all, so that is what actually rejects it. */
    private static MultipartFile aPhoto() {
        return new MockMultipartFile("file", "face.jpg", "image/jpeg", new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00});
    }

    // ---- fixtures -----------------------------------------------------------------------------------

    private record AssignmentFixture(UUID vacancyId, UUID vacancyApplicationId, UUID workerId, UUID companyId) {
    }

    private UUID aCompanyId(UUID actor) {
        return actingAs(actor, () -> {
            UUID industryId = industryService.create(new CreateIndustryRequest("Attendance Punch IT Industry " + unique())).id();
            var stateCity = geography.listStates().stream()
                    .filter(s -> !geography.listCities(s.id()).isEmpty())
                    .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
            UUID cityId = geography.listCities(stateCity.id()).get(0).id();
            CompanyAddressRequest address = new CompanyAddressRequest(CompanyAddressType.REGISTERED_OFFICE, true,
                    "1 Attendance Punch IT Street", null, stateCity.id(), cityId, "302001");
            CompanyResponse company = companyController.create(new CreateCompanyRequest("Attendance Punch IT Co " + unique(),
                    industryId, null, null, List.of(address), "Owner " + unique(), "owner-" + unique() + "@example.com", null)).data();
            companyController.updateStatus(company.id(), new UpdateCompanyStatusRequest(CompanyStatus.ACTIVE, null));
            return company.id();
        });
    }

    /** A SALARY vacancy starting in a week, shift 09:00-18:00 - for the tests that don't depend on the time of day. */
    private AssignmentFixture anAssignmentFixture(UUID actor) {
        return anAssignmentFixture(actor, LocalDate.now(clock).plusDays(7), LocalTime.of(9, 0), LocalTime.of(18, 0));
    }

    /**
     * The assignment's shift takes a check-in right now, at any time of day: a 9-hour shift that starts about an hour
     * from now (IST, to the minute), so its check-in window (from {@code EARLIEST_CHECK_IN_HOURS}, seeded at 2, before
     * the start up to the end) opened about an hour ago. That shift never started yesterday, so its date is today, or
     * tomorrow when the test runs after 23:00; the vacancy starts today, so the worker is employed on it either way.
     */
    private AssignmentFixture anAssignmentFixtureWhoseShiftIsOpenNow(UUID actor) {
        LocalTime start = LocalDateTime.now(clock).plusHours(1).truncatedTo(ChronoUnit.MINUTES).toLocalTime();
        return anAssignmentFixture(actor, LocalDate.now(clock), start, start.plusHours(9));
    }

    private AssignmentFixture anAssignmentFixture(UUID actor, LocalDate startDate, LocalTime shiftStart, LocalTime shiftEnd) {
        return actingAs(actor, () -> {
            UUID industryId = industryService.create(new CreateIndustryRequest("Attendance Punch IT Industry " + unique())).id();
            UUID skillCategoryId = skillCategoryService.create(new CreateSkillCategoryRequest("Attendance Punch IT Category " + unique())).id();
            UUID designationId = designationService.create(new CreateDesignationRequest("Attendance Punch IT Designation " + unique(),
                    Set.of(industryId), industryId, skillCategoryId)).id();
            var stateCity = geography.listStates().stream()
                    .filter(s -> !geography.listCities(s.id()).isEmpty())
                    .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
            UUID cityId = geography.listCities(stateCity.id()).get(0).id();
            minimumWageRateService.create(new CreateMinimumWageRateRequest(stateCity.id(), skillCategoryId,
                    new BigDecimal("650.00"), LocalDate.of(2020, 1, 1)));

            CompanyAddressRequest address = new CompanyAddressRequest(CompanyAddressType.REGISTERED_OFFICE, true,
                    "1 Attendance Punch IT Street", null, stateCity.id(), cityId, "302001");
            CompanyResponse company = companyController.create(new CreateCompanyRequest("Attendance Punch IT Co " + unique(),
                    industryId, null, null, List.of(address), "Owner " + unique(), "owner-" + unique() + "@example.com", null)).data();
            companyController.updateStatus(company.id(), new UpdateCompanyStatusRequest(CompanyStatus.ACTIVE, null));
            UUID addressId = company.addresses().get(0).id();

            // transportSafetyConfirmed = true: a shift worked out from the time of day may touch the night shift
            // window, and publish refuses a night shift without it.
            CreateVacancyRequest createRequest = new CreateVacancyRequest(company.id(), addressId, designationId,
                    VacancyType.SALARY, 5, new BigDecimal("20000.00"), startDate, startDate.plusMonths(6),
                    shiftStart, shiftEnd, 30, true, true, Set.of(DayOfWeek.SUNDAY), false, List.of(), true, null, null, false, true, null);
            VacancyResponse draft = vacancyController.create(createRequest).data();
            VacancyResponse published = vacancyController.publish(draft.id()).data();

            AadhaarOtpChallengeDto challenge = intakeService.sendAadhaarOtp(uniqueAadhaar(), true, UUID.randomUUID().toString());
            AadhaarVerificationResultDto result = intakeService.verifyAadhaarOtp(challenge.verificationId(), FIXED_DEV_OTP);
            WorkerResponse worker = workerService.create(new CreateWorkerRequest("Attendance Punch IT", null, "Worker " + unique(), null,
                    Gender.MALE, null, uniqueMobile(), null, null, null, Set.of(designationId), designationId, Set.of(),
                    result.verificationId()));
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertThat(workerService.get(worker.id()).status()).isEqualTo(WorkerStatus.ACTIVE));

            VacancyApplicationResponse application = vacancyApplicationController
                    .directAssign(published.id(), new DirectAssignWorkerRequest(worker.id())).data();
            return new AssignmentFixture(published.id(), application.id(), worker.id(), company.id());
        });
    }

    // =================================================================================================
    // checkIn
    // =================================================================================================

    @Test
    void checkIn_unknownAssignment_isRejected() {
        UUID actor = createSuperAdminActor();

        assertThatThrownBy(() -> actingAs(actor, () -> attendanceController.checkIn(
                UUID.randomUUID(), aPhoto(), null, null, false, null)))
                .isInstanceOf(ApplicationException.class);
    }

    @Test
    void checkIn_assignmentNotActive_isRejected() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);
        actingAs(actor, () -> vacancyApplicationController.removeWorker(fixture.vacancyId(),
                new RemoveWorkerRequest(fixture.workerId(), WorkerRemovalReason.OTHER, null, true)));

        assertThatThrownBy(() -> actingAs(actor, () -> attendanceController.checkIn(
                fixture.vacancyApplicationId(), aPhoto(), null, null, false, null)))
                .isInstanceOf(ApplicationException.class);
    }

    @Test
    void checkIn_noFaceEnrollment_isRejected() {
        UUID actor = createSuperAdminActor();
        // The face is checked LAST (after the check-in window and the working days), so the shift must take a
        // check-in now for the request to get that far.
        AssignmentFixture fixture = anAssignmentFixtureWhoseShiftIsOpenNow(actor);

        // This fixture's worker has no face enrolled at all - FaceAuthService fails fast on that, before
        // ever reaching a vendor call/1:1 comparison (see FaceAuthServiceImpl's own Javadoc). A genuine
        // enrolled-but-mismatched comparison is not reliably reproducible against the test profile's stub
        // adapter (random-per-call embeddings) and is covered at the unit level instead, by
        // AttendanceServiceTest's mocked FaceAuthService.
        assertThatThrownBy(() -> actingAs(actor, () -> attendanceController.checkIn(
                fixture.vacancyApplicationId(), aPhoto(), 12.9, 77.6, false, "device-1")))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("no eligible face enrollment");
    }

    @Test
    void checkIn_refusedByTheFace_rollsBackTheForgottenCheckoutFlagOfAnEarlierOpenDay() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixtureWhoseShiftIsOpenNow(actor);
        // A day three days ago, checked in and never checked out - saved with the repository, like in the check-out
        // cut-off test below (its check-in time doesn't matter here). Whatever the shift's time of day, that day's
        // 9-hour shift ended before 09:00 the next day and its check-out closed at most 12 hours later
        // (FORGOTTEN_CHECKOUT_CUTOFF_HOURS, seeded at 4, at most 12), long before now. So the check-in flags it as a
        // forgotten check-out and goes on (plan §18 AO-8) - then the face, checked last, refuses the check-in.
        ZoneId zone = clock.getZone();
        LocalDate date = LocalDate.now(clock).minusDays(3);
        Attendance open = attendanceRepository.save(new Attendance(fixture.vacancyApplicationId(), date,
                date.atTime(9, 0).atZone(zone).toInstant(), null, null, false, null, true, 0.9));

        assertThatThrownBy(() -> actingAs(actor, () -> attendanceController.checkIn(
                fixture.vacancyApplicationId(), aPhoto(), 12.9, 77.6, false, "device-1")))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("no eligible face enrollment");

        // The flag was made inside the check-in's one transaction, which the refusal rolled back: the day is still
        // open and unflagged, with no decision at all (the next punch flags it again). Read back fresh from the
        // database (this test has no transaction, so every repository call reads what is committed).
        Attendance stillOpen = attendanceRepository.findById(open.getId()).orElseThrow();
        assertThat(stillOpen.getCheckOutAt()).isNull();
        assertThat(stillOpen.isCheckOutPrefilled()).isFalse();
        assertThat(approvalRepository.findByAttendanceIdAndSubjectAndSupersededAtIsNull(open.getId(),
                ApprovalSubject.FORGOTTEN_CHECKOUT)).isEmpty();
        assertThat(approvalRepository.findByAttendanceIdOrderByCreatedAtAsc(open.getId())).isEmpty();
        // Nor was a day saved for the refused check-in itself.
        assertThat(attendanceRepository.findLatestAttendanceDate(fixture.vacancyApplicationId())).contains(date);
    }

    @Test
    void checkIn_outsideEveryCheckInWindow_isRefusedWithCheckInClosed() {
        UUID actor = createSuperAdminActor();
        // A 9-hour shift starting 13 hours from now: its own check-in window opens at least an hour from now (even with
        // EARLIEST_CHECK_IN_HOURS at its 12-hour maximum), and the previous day's shift ended 2 hours ago - so no
        // shift's window holds "now", at any time of day.
        LocalTime start = LocalDateTime.now(clock).plusHours(13).truncatedTo(ChronoUnit.MINUTES).toLocalTime();
        AssignmentFixture fixture = anAssignmentFixture(actor, LocalDate.now(clock), start, start.plusHours(9));

        assertThatThrownBy(() -> actingAs(actor, () -> attendanceController.checkIn(
                fixture.vacancyApplicationId(), aPhoto(), null, null, false, null)))
                .isInstanceOfSatisfying(AttendanceTimeLimitException.class,
                        e -> assertThat(e.getCode()).isEqualTo(AttendanceTimeLimitException.CHECK_IN_CLOSED))
                .hasMessageContaining("Check-in is closed now");
        // Refused before anything was saved.
        assertThat(attendanceRepository.findLatestAttendanceDate(fixture.vacancyApplicationId())).isEmpty();
    }

    // =================================================================================================
    // checkOut
    // =================================================================================================

    @Test
    void checkOut_noOpenPunch_isRejected() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor);

        assertThatThrownBy(() -> actingAs(actor, () -> attendanceController.checkOut(
                fixture.vacancyApplicationId(), aPhoto(), null, null, false, null)))
                .isInstanceOf(ApplicationException.class)
                .hasMessage("No open check-in to check out of on this assignment.");
    }

    @Test
    void checkOut_afterTheCutOff_isRefusedWithCheckOutClosed_andTheForgottenCheckoutFlagIsSaved() {
        UUID actor = createSuperAdminActor();
        AssignmentFixture fixture = anAssignmentFixture(actor); // shift 09:00-18:00
        // A day three days ago, checked in at 09:00 IST and never checked out. Its check-out closed at 22:00 that day
        // (18:00 plus FORGOTTEN_CHECKOUT_CUTOFF_HOURS, seeded at 4, at most 12), long before now at any time of day.
        // Saved with the repository: no punch can create a past day (check-out itself never checks the working days -
        // it completes whatever day is open).
        ZoneId zone = clock.getZone();
        LocalDate date = LocalDate.now(clock).minusDays(3);
        Attendance open = attendanceRepository.save(new Attendance(fixture.vacancyApplicationId(), date,
                date.atTime(9, 0).atZone(zone).toInstant(), null, null, false, null, true, 0.9));
        Instant shiftEnd = date.atTime(18, 0).atZone(zone).toInstant();

        assertThatThrownBy(() -> actingAs(actor, () -> attendanceController.checkOut(
                fixture.vacancyApplicationId(), aPhoto(), null, null, false, null)))
                .isInstanceOfSatisfying(AttendanceTimeLimitException.class,
                        e -> assertThat(e.getCode()).isEqualTo(AttendanceTimeLimitException.CHECK_OUT_CLOSED))
                .hasMessageContaining("flagged as a forgotten check-out");

        // The flag was COMMITTED although the request failed: the check-out's work runs in its own (REQUIRES_NEW)
        // transaction, which commits before the refusal is thrown. Read back fresh from the database (this test has
        // no transaction, so every repository call reads what is committed).
        Attendance flagged = attendanceRepository.findById(open.getId()).orElseThrow();
        assertThat(flagged.isCheckOutPrefilled()).isTrue();
        assertThat(flagged.getCheckOutAt()).isEqualTo(shiftEnd);
        assertThat(flagged.getOvertimeMinutes()).isNull();
        AttendanceApproval decision = approvalRepository
                .findByAttendanceIdAndSubjectAndSupersededAtIsNull(open.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT)
                .orElseThrow();
        assertThat(decision.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(decision.getRequestedByAdminId()).isNull(); // the system flagged it, not an admin
    }

    // =================================================================================================
    // get
    // =================================================================================================

    @Test
    void get_unknownId_isRejected() {
        UUID actor = createSuperAdminActor();

        assertThatThrownBy(() -> actingAs(actor, () -> attendanceController.get(UUID.randomUUID())))
                .isInstanceOf(ApplicationException.class);
    }

    // =================================================================================================
    // company attendance setting
    // =================================================================================================

    @Test
    void getSetting_neverCustomized_returnsPlatformDefault() {
        UUID actor = createSuperAdminActor();

        AttendanceSettingResponse setting = actingAs(actor, () -> attendanceController.getSetting(UUID.randomUUID()).data());

        assertThat(setting.companyOverride()).isFalse();
        assertThat(setting.effectiveFrom()).isNull();
        assertThat(setting.graceMinutes()).isEqualTo(30);
        assertThat(setting.lateArrivalApprovalMode()).isEqualTo(ApprovalMode.AUTO);
        assertThat(setting.overtimeApprovalMode()).isEqualTo(ApprovalMode.MANUAL); // overtime waits for approval by default (plan §18 AJ-11)
        assertThat(setting.weekOffWorkApprovalMode()).isEqualTo(ApprovalMode.AUTO);
        assertThat(setting.normalDayApprovalMode()).isEqualTo(ApprovalMode.AUTO);
    }

    @Test
    void updateSetting_schedulesForTomorrow_doesNotChangeTodaysEffectiveValueYet() {
        UUID actor = createSuperAdminActor();
        UUID companyId = aCompanyId(actor);
        var request = new UpdateAttendanceSettingRequest(45, ApprovalMode.MANUAL, ApprovalMode.MANUAL, ApprovalMode.MANUAL,
                ApprovalMode.MANUAL);

        actingAs(actor, () -> attendanceController.updateSetting(companyId, request));
        AttendanceSettingResponse today = actingAs(actor, () -> attendanceController.getSetting(companyId).data());

        assertThat(today.graceMinutes()).isEqualTo(30); // still the platform default - the update is effective tomorrow only
        assertThat(today.normalDayApprovalMode()).isEqualTo(ApprovalMode.AUTO);
        assertThat(today.companyOverride()).isFalse();
    }

    @Test
    void updateSetting_withNormalDayApprovalMode_storesIt() {
        UUID actor = createSuperAdminActor();
        UUID companyId = aCompanyId(actor);
        var request = new UpdateAttendanceSettingRequest(30, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO,
                ApprovalMode.MANUAL);

        AttendanceSettingResponse saved = actingAs(actor, () -> attendanceController.updateSetting(companyId, request).data());

        assertThat(saved.normalDayApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        assertThat(saved.companyOverride()).isTrue();
        AttendanceSetting row = settingRepository.findByCompanyIdAndEffectiveFrom(companyId, saved.effectiveFrom()).orElseThrow();
        assertThat(row.getNormalDayApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
    }

    @Test
    void updateSetting_withoutNormalDayApprovalMode_keepsTheModeInForce() {
        UUID actor = createSuperAdminActor();
        UUID companyId = aCompanyId(actor);
        actingAs(actor, () -> attendanceController.updateSetting(companyId, new UpdateAttendanceSettingRequest(30,
                ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.MANUAL)));

        // A caller that leaves the field out (one written before step 1h-2) changes only the other fields.
        AttendanceSettingResponse updated = actingAs(actor, () -> attendanceController.updateSetting(companyId,
                new UpdateAttendanceSettingRequest(45, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO, null)).data());

        assertThat(updated.graceMinutes()).isEqualTo(45);
        assertThat(updated.lateArrivalApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        assertThat(updated.normalDayApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        AttendanceSetting row = settingRepository.findByCompanyIdAndEffectiveFrom(companyId, updated.effectiveFrom()).orElseThrow();
        assertThat(row.getNormalDayApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
    }

    @Test
    void updateSetting_withoutNormalDayApprovalMode_onACompanyThatNeverChoseOne_keepsAuto() {
        UUID actor = createSuperAdminActor();
        UUID companyId = aCompanyId(actor);
        var request = new UpdateAttendanceSettingRequest(30, ApprovalMode.AUTO, ApprovalMode.MANUAL, ApprovalMode.AUTO, null);

        AttendanceSettingResponse saved = actingAs(actor, () -> attendanceController.updateSetting(companyId, request).data());

        assertThat(saved.normalDayApprovalMode()).isEqualTo(ApprovalMode.AUTO);
    }

    @Test
    void updateSetting_graceMinutesOutsideAllowedRange_isRejected() {
        UUID actor = createSuperAdminActor();
        UUID companyId = aCompanyId(actor);
        var request = new UpdateAttendanceSettingRequest(90, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO, null);

        assertThatThrownBy(() -> actingAs(actor, () -> attendanceController.updateSetting(companyId, request)))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("graceMinutes");
    }

    @Test
    void updateSetting_unknownCompany_isRejected() {
        UUID actor = createSuperAdminActor();
        var request = new UpdateAttendanceSettingRequest(30, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO, null);

        assertThatThrownBy(() -> actingAs(actor, () -> attendanceController.updateSetting(UUID.randomUUID(), request)))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("company");
    }

}
