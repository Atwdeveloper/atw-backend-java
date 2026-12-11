package in.anytimework.atwbackend.vacancy;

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
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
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
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * Proves EVERY {@link AdminVacancyApplicationController} endpoint genuinely rejects a caller lacking the
 * matching {@code vacancy_application.*} permission - mirrors {@code PayrollAuthorizationIntegrationTest}'s
 * exact approach and purpose (the real, Spring-proxied controller bean, under a simulated
 * {@code SecurityContext}; {@code @PreAuthorize}'s method-security interceptor runs before the target
 * method body, so every denial case never actually touches the database and needs no real fixture), plus
 * the "holding the permission is NOT also denied" direction for each of the 3 new codes introduced by
 * {@code V52__vacancy_application_assignment.sql}.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(FileStorageTestConfig.class)
class AdminVacancyApplicationAuthorizationIntegrationTest {

    private static final String FIXED_DEV_OTP = "123456";

    @Autowired
    private AdminVacancyApplicationController controller;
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

    /** Copied from {@code AdminVacancyAuthorizationIntegrationTest.actingAs} - see that class's own Javadoc. */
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
        AdminUser superAdmin = adminUsers.save(new AdminUser("vacapp-authz-actor-" + unique(),
                "vacapp-authz-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false));
        return superAdmin.getId();
    }

    private UUID createStaffWithPermissions(String... codes) {
        UUID setupActor = createSuperAdminActor();
        AdminRoleResponse role = actingAs(setupActor, () -> roleService.create(
                new CreateAdminRoleRequest("Vacancy Application Authz Test " + unique(), null, List.of(codes)), "127.0.0.1", "JUnit"));
        AdminStaffResponse staff = actingAs(setupActor, () -> staffService.create(
                new CreateAdminStaffRequest(null, "vacapp-authz-staff-" + unique() + "@example.com", "Authz Actor", null,
                        List.of(role.id())), "127.0.0.1", "JUnit"));
        return staff.id();
    }

    // ---- fixture helpers (built as a throwaway super-admin, mirrors AdminVacancyAuthorizationIntegrationTest.aRealVacancyFixture) ----

    private record PublishedVacancyFixture(VacancyResponse vacancy, UUID designationId) {
    }

    private PublishedVacancyFixture aPublishedVacancyFixture(int headcountRequired) {
        UUID setupActor = createSuperAdminActor();
        return actingAs(setupActor, () -> {
            UUID industryId = industryService.create(new CreateIndustryRequest("VacApp Authz Industry " + unique())).id();
            UUID skillCategoryId = skillCategoryService.create(new CreateSkillCategoryRequest("VacApp Authz Category " + unique())).id();
            UUID designationId = designationService.create(new CreateDesignationRequest("VacApp Authz Designation " + unique(),
                    Set.of(industryId), industryId, skillCategoryId)).id();
            var stateCity = geography.listStates().stream()
                    .filter(s -> !geography.listCities(s.id()).isEmpty())
                    .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
            UUID cityId = geography.listCities(stateCity.id()).get(0).id();
            minimumWageRateService.create(new CreateMinimumWageRateRequest(stateCity.id(), skillCategoryId,
                    new BigDecimal("650.00"), LocalDate.of(2020, 1, 1)));

            CompanyAddressRequest address = new CompanyAddressRequest(CompanyAddressType.REGISTERED_OFFICE, true,
                    "1 VacApp Authz Street", null, stateCity.id(), cityId, "302001");
            CompanyResponse company = companyController.create(new CreateCompanyRequest("VacApp Authz Co " + unique(),
                    industryId, null, null, List.of(address), "Owner " + unique(), "owner-" + unique() + "@example.com", null)).data();
            companyController.updateStatus(company.id(), new UpdateCompanyStatusRequest(CompanyStatus.ACTIVE, null));
            UUID addressId = company.addresses().get(0).id();

            LocalDate startDate = LocalDate.now().plusDays(7);
            // payRate comfortably clears the minimum-wage floor even AFTER the bonusPercent exclusion:
            // (800 * 0.91) / 8h = 91.00/hour vs. the 650/8h = 81.25/hour floor (700.00 was only 79.63/hour
            // after exclusion - just under the floor; confirmed empirically once this fixture's own
            // integration tests could finally run for the first time, no longer blocked by an earlier
            // unrelated migration bug).
            CreateVacancyRequest createRequest = new CreateVacancyRequest(company.id(), addressId, designationId,
                    VacancyType.DAILY, headcountRequired, new BigDecimal("800.00"), startDate, startDate.plusMonths(6),
                    LocalTime.of(9, 0), LocalTime.of(18, 0), 30, true, true, Set.of(DayOfWeek.SUNDAY), false, null, null,
                    null, null, new BigDecimal("9.00"), null, false, null, null, false, true, null, null);
            VacancyResponse draft = vacancyController.create(createRequest).data();
            VacancyResponse published = vacancyController.publish(draft.id()).data();
            return new PublishedVacancyFixture(published, designationId);
        });
    }

    /** No security context needed - WorkerIntakeService/WorkerService are plain services, never permission-gated (see this codebase's standing "service layer has zero permission checks" convention). */
    private WorkerResponse anActiveWorker(UUID designationId) {
        AadhaarOtpChallengeDto challenge = intakeService.sendAadhaarOtp(uniqueAadhaar(), true, uniqueClientIp());
        AadhaarVerificationResultDto result = intakeService.verifyAadhaarOtp(challenge.verificationId(), FIXED_DEV_OTP);
        WorkerResponse worker = workerService.create(new CreateWorkerRequest("VacApp Authz", null, "Worker " + unique(), null,
                Gender.MALE, null, uniqueMobile(), null, null, null, Set.of(designationId), designationId, Set.of(),
                result.verificationId()));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(workerService.get(worker.id()).status()).isEqualTo(WorkerStatus.ACTIVE));
        return workerService.get(worker.id());
    }

    // ---- every endpoint: a caller with NO vacancy_application.* permission is rejected -------------

    @Test
    void directAssign_withoutAssignPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(
                () -> controller.directAssign(UUID.randomUUID(), new DirectAssignWorkerRequest(UUID.randomUUID())))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void removeWorker_withoutRemovePermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> controller.removeWorker(UUID.randomUUID(),
                new RemoveWorkerRequest(UUID.randomUUID(), WorkerRemovalReason.OTHER, 3, false)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void listApplications_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> controller.listApplications(UUID.randomUUID(), PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class));
    }

    // ---- holding the matching permission is NOT also denied ----------------------------------------

    @Test
    void directAssign_withAssignPermission_isAllowed() {
        PublishedVacancyFixture fixture = aPublishedVacancyFixture(5);
        WorkerResponse worker = anActiveWorker(fixture.designationId());
        UUID withPerm = createStaffWithPermissions("vacancy_application.assign");

        VacancyApplicationResponse response = actingAs(withPerm, () ->
                controller.directAssign(fixture.vacancy().id(), new DirectAssignWorkerRequest(worker.id())).data());

        assertThat(response.worker().id()).isEqualTo(worker.id());
    }

    @Test
    void removeWorker_withRemovePermission_isAllowed() {
        PublishedVacancyFixture fixture = aPublishedVacancyFixture(5);
        WorkerResponse worker = anActiveWorker(fixture.designationId());
        UUID setupActor = createSuperAdminActor();
        actingAs(setupActor, () -> controller.directAssign(fixture.vacancy().id(), new DirectAssignWorkerRequest(worker.id())));
        UUID withPerm = createStaffWithPermissions("vacancy_application.remove");

        assertThatCode(() -> actingAs(withPerm, () -> controller.removeWorker(fixture.vacancy().id(),
                new RemoveWorkerRequest(worker.id(), WorkerRemovalReason.OTHER, 3, false))))
                .doesNotThrowAnyException();
    }

    @Test
    void listApplications_withViewPermission_isAllowed() {
        PublishedVacancyFixture fixture = aPublishedVacancyFixture(5);
        UUID withPerm = createStaffWithPermissions("vacancy_application.view");

        assertThatCode(() -> actingAs(withPerm, () -> controller.listApplications(fixture.vacancy().id(), PageRequest.of(0, 20))))
                .doesNotThrowAnyException();
    }

    // ---- sanity check the other direction too: super-admin bypasses every permission check ---------

    @Test
    void superAdmin_bypassesEveryVacancyApplicationPermissionCheck() {
        PublishedVacancyFixture fixture = aPublishedVacancyFixture(5);
        WorkerResponse worker = anActiveWorker(fixture.designationId());
        UUID superAdmin = createSuperAdminActor();

        assertThatCode(() -> actingAs(superAdmin, () -> {
            controller.directAssign(fixture.vacancy().id(), new DirectAssignWorkerRequest(worker.id()));
            controller.listApplications(fixture.vacancy().id(), PageRequest.of(0, 20));
            controller.removeWorker(fixture.vacancy().id(), new RemoveWorkerRequest(worker.id(), WorkerRemovalReason.OTHER, 3, false));
        })).doesNotThrowAnyException();
    }
}
