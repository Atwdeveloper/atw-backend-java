package in.anytimework.atwbackend.vacancy;

import in.anytimework.atwbackend.company.api.admin.AdminCompanyController;
import in.anytimework.atwbackend.company.api.admin.dto.CompanyAddressRequest;
import in.anytimework.atwbackend.company.api.admin.dto.CompanyResponse;
import in.anytimework.atwbackend.company.api.admin.dto.CreateCompanyRequest;
import in.anytimework.atwbackend.company.api.admin.dto.UpdateCompanyStatusRequest;
import in.anytimework.atwbackend.company.domain.CompanyAddressType;
import in.anytimework.atwbackend.company.domain.CompanyStatus;
import in.anytimework.atwbackend.identity.api.role.dto.AdminRoleResponse;
import in.anytimework.atwbackend.identity.api.role.dto.CreateAdminRoleRequest;
import in.anytimework.atwbackend.identity.api.staff.dto.AdminStaffResponse;
import in.anytimework.atwbackend.identity.api.staff.dto.CreateAdminStaffRequest;
import in.anytimework.atwbackend.identity.application.AdminRoleService;
import in.anytimework.atwbackend.identity.application.AdminStaffService;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateDesignationRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateIndustryRequest;
import in.anytimework.atwbackend.masterdata.application.DesignationService;
import in.anytimework.atwbackend.masterdata.application.IndustryService;
import in.anytimework.atwbackend.vacancy.api.admin.AdminVacancyController;
import in.anytimework.atwbackend.vacancy.api.admin.dto.CreateVacancyRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.UpdateVacancyRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.UpdateVacancyTypeFieldConfigRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyTypeFieldConfigResponse;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.VacancyTypeFieldKey;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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

/**
 * Proves EVERY {@code AdminVacancyController} endpoint (read or write) genuinely rejects a caller
 * lacking the matching {@code vacancy.*} permission - mirrors
 * {@code AdminCompanyAuthorizationIntegrationTest}'s exact approach and purpose, so
 * {@code AdminVacancyControllerIntegrationTest} does not need to re-prove the permission gate on every
 * single call it makes.
 *
 * <p>Each denial is asserted by calling the real, Spring-proxied controller bean under a simulated
 * {@code SecurityContext}. {@code @PreAuthorize}'s method-security interceptor runs before the target
 * method body, so every denial case below never actually touches the database and needs no real
 * fixture - arguments are placeholders.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class AdminVacancyAuthorizationIntegrationTest {

    @Autowired
    private AdminVacancyController controller;
    @Autowired
    private AdminCompanyController companyController;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private AdminRoleService roleService;
    @Autowired
    private AdminStaffService staffService;
    @Autowired
    private IndustryService industryService;
    @Autowired
    private DesignationService designationService;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * Copied from {@code AdminCompanyAuthorizationIntegrationTest.actingAs} - builds a token carrying
     * the same claims the real token-issuing path would, then runs it through the real
     * {@code JwtAuthenticationConverter} bean, so {@code PermissionChecker}/{@code @PreAuthorize}
     * behave identically to production rather than against a hand-rolled authorities list.
     */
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

    /** A throwaway super-admin, purely so role/staff/fixture setup can run without tripping the privilege-escalation guard. */
    private UUID createSuperAdminActor() {
        AdminUser superAdmin = adminUsers.save(new AdminUser("authz-actor-" + unique(),
                "authz-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false));
        return superAdmin.getId();
    }

    /** A staff admin holding exactly the given permission codes (no codes at all when called with none). */
    private UUID createStaffWithPermissions(String... codes) {
        UUID setupActor = createSuperAdminActor();
        AdminRoleResponse role = actingAs(setupActor, () -> roleService.create(
                new CreateAdminRoleRequest("Vacancy Authz Test " + unique(), null, List.of(codes)), "127.0.0.1", "JUnit"));
        AdminStaffResponse staff = actingAs(setupActor, () -> staffService.create(
                new CreateAdminStaffRequest(null, "authz-staff-" + unique() + "@example.com", "Authz Actor", null,
                        List.of(role.id())), "127.0.0.1", "JUnit"));
        return staff.id();
    }

    private record VacancyFixtureIds(UUID companyId, UUID addressId, UUID designationId) {
    }

    /** A real, publish-irrelevant ACTIVE company + address + designation, built as a throwaway super-admin so the "allowed" tests below exercise the real service, not just the gate. */
    private VacancyFixtureIds aRealVacancyFixture() {
        UUID setupActor = createSuperAdminActor();
        return actingAs(setupActor, () -> {
            UUID industryId = industryService.create(new CreateIndustryRequest("Vacancy Authz Industry " + unique())).id();
            UUID designationId = designationService.create(new CreateDesignationRequest("Vacancy Authz Designation " + unique(),
                    Set.of(industryId), industryId, null)).id();
            CompanyResponse company = companyController.create(new CreateCompanyRequest("Vacancy Authz Co " + unique(),
                    industryId, null, null, List.of(), "Owner", "owner-" + unique() + "@example.com", null)).data();
            companyController.updateStatus(company.id(), new UpdateCompanyStatusRequest(CompanyStatus.ACTIVE, null));
            UUID addressId = companyController.addAddress(company.id(), new CompanyAddressRequest(
                    CompanyAddressType.REGISTERED_OFFICE, true, "Office", null, null, null, null)).data().id();
            return new VacancyFixtureIds(company.id(), addressId, designationId);
        });
    }

    private CreateVacancyRequest aCreateRequest(UUID companyId, UUID addressId, UUID designationId) {
        LocalDate start = LocalDate.now().plusDays(7);
        return new CreateVacancyRequest(companyId, addressId, designationId, VacancyType.DAILY, 5, new BigDecimal("650.00"),
                start, start.plusMonths(6), LocalTime.of(9, 0), LocalTime.of(18, 0), 30, true, true,
                Set.of(DayOfWeek.SUNDAY), false, null, null, null, null, null, null, false, null, null, false, true, null, null);
    }

    /** Placeholder shape only - every denial test below never reaches a real lookup, so these ids/values are never validated. */
    private CreateVacancyRequest aPlaceholderCreateRequest() {
        return aCreateRequest(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    }

    private UpdateVacancyRequest aPlaceholderUpdateRequest() {
        LocalDate start = LocalDate.now().plusDays(7);
        return new UpdateVacancyRequest(UUID.randomUUID(), UUID.randomUUID(), VacancyType.DAILY, LocalTime.of(9, 0),
                LocalTime.of(18, 0), 30, true, true, Set.of(), false, null, null, null, null, null, null, false, start,
                null, null, false, true, null, null, new BigDecimal("650.00"), 5, start.plusMonths(6));
    }

    // ---- every endpoint: a caller with NO vacancy.* permission is rejected ----------------------

    @Test
    void list_withoutVacancyViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(
                () -> controller.list(null, null, null, null, null, PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void get_withoutVacancyViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> controller.get(UUID.randomUUID()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void costPreview_withoutVacancyViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> controller.costPreview(UUID.randomUUID()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void statusHistory_withoutVacancyViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(
                () -> controller.statusHistory(UUID.randomUUID(), PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void create_withoutVacancyCreatePermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        CreateVacancyRequest request = aPlaceholderCreateRequest();

        actingAs(noPerms, () -> assertThatThrownBy(() -> controller.create(request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void update_withoutVacancyEditPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        UpdateVacancyRequest request = aPlaceholderUpdateRequest();

        actingAs(noPerms, () -> assertThatThrownBy(() -> controller.update(UUID.randomUUID(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void publish_withoutVacancyPublishPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> controller.publish(UUID.randomUUID()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void delete_withoutVacancyDeletePermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> controller.delete(UUID.randomUUID()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void listFieldConfig_withoutVacancyManageFieldConfigPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(controller::listFieldConfig)
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void updateFieldConfig_withoutVacancyManageFieldConfigPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        UpdateVacancyTypeFieldConfigRequest request = new UpdateVacancyTypeFieldConfigRequest(true, null);

        actingAs(noPerms, () -> assertThatThrownBy(
                () -> controller.updateFieldConfig(VacancyType.DAILY, VacancyTypeFieldKey.BONUS_PERCENT, request))
                .isInstanceOf(AccessDeniedException.class));
    }

    // ---- sanity check the other direction too: holding the right permission is NOT also denied ---

    @Test
    void create_withVacancyCreatePermission_isAllowed() {
        VacancyFixtureIds fixture = aRealVacancyFixture();
        UUID withPerm = createStaffWithPermissions("vacancy.create");
        CreateVacancyRequest request = aCreateRequest(fixture.companyId(), fixture.addressId(), fixture.designationId());

        VacancyResponse response = actingAs(withPerm, () -> controller.create(request).data());

        assertThat(response.status()).isEqualTo(VacancyStatus.DRAFT);
    }

    @Test
    void list_withVacancyViewPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("vacancy.view");

        assertThatCode(() -> actingAs(withPerm,
                () -> controller.list(null, null, null, null, null, PageRequest.of(0, 20))))
                .doesNotThrowAnyException();
    }

    @Test
    void listFieldConfig_withVacancyManageFieldConfigPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("vacancy.manage_field_config");

        List<VacancyTypeFieldConfigResponse> rows = actingAs(withPerm, () -> controller.listFieldConfig().data());

        assertThat(rows).hasSize(32); // 4 vacancy types x 8 configurable field keys
    }

    @Test
    void superAdmin_bypassesEveryVacancyPermissionCheck() {
        // The documented bypass (PermissionChecker's own Javadoc) - confirms it also covers the
        // vacancy module specifically, not just the company/admin_staff/role endpoints already proven elsewhere.
        UUID superAdmin = createSuperAdminActor();

        assertThatCode(() -> actingAs(superAdmin,
                () -> controller.list(null, null, null, null, null, PageRequest.of(0, 20))))
                .doesNotThrowAnyException();
    }
}
