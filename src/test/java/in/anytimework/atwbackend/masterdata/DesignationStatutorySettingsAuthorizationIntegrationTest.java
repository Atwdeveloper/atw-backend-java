package in.anytimework.atwbackend.masterdata;

import in.anytimework.atwbackend.identity.api.role.dto.AdminRoleResponse;
import in.anytimework.atwbackend.identity.api.role.dto.CreateAdminRoleRequest;
import in.anytimework.atwbackend.identity.api.staff.dto.AdminStaffResponse;
import in.anytimework.atwbackend.identity.api.staff.dto.CreateAdminStaffRequest;
import in.anytimework.atwbackend.identity.application.AdminRoleService;
import in.anytimework.atwbackend.identity.application.AdminStaffService;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.masterdata.api.admin.AdminDesignationController;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateDesignationRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateIndustryRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.DesignationResponse;
import in.anytimework.atwbackend.masterdata.api.admin.dto.IndustryResponse;
import in.anytimework.atwbackend.masterdata.api.admin.dto.UpdateDesignationStatutorySettingsRequest;
import in.anytimework.atwbackend.masterdata.application.DesignationService;
import in.anytimework.atwbackend.masterdata.application.IndustryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves {@code AdminDesignationController.updateStatutorySettings} (`PUT /{id}/statutory-settings`)
 * is genuinely Super-Admin-only. Unlike every other Designation endpoint - gated by a plain
 * {@code designation.*} permission, which a super-admin also always holds implicitly via
 * {@code PermissionChecker.has}'s documented bypass - holding `designation.edit`, or even every single
 * `designation.*` permission there is, must NOT be enough to call this one: it uses
 * {@code PermissionChecker.isSuperAdmin} instead, which grants no such bypass-for-permission-holders.
 *
 * <p>Follows this codebase's standard authorization-only-suite approach/helpers - every
 * denial case below is asserted by calling the real, Spring-proxied controller bean under a simulated
 * {@code SecurityContext} - {@code @PreAuthorize}'s method-security interceptor runs before the target
 * method body, so a denial never actually touches the database and the designation id argument is a
 * placeholder.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class DesignationStatutorySettingsAuthorizationIntegrationTest {

    @Autowired
    private AdminDesignationController controller;
    @Autowired
    private DesignationService designationService;
    @Autowired
    private IndustryService industryService;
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

    /**
     * Copied from {@code AdminCompanyAuthorizationIntegrationTest.actingAs} - builds a token carrying the same
     * claims the real token-issuing path would, then runs it through the real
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

    /** A throwaway super-admin, purely so role/staff/designation fixture setup can run without tripping the privilege-escalation guard. */
    private UUID createSuperAdminActor() {
        AdminUser superAdmin = adminUsers.save(new AdminUser("designation-statutory-authz-actor-" + unique(),
                "designation-statutory-authz-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false));
        return superAdmin.getId();
    }

    /** A staff admin holding exactly the given permission codes (no codes at all when called with none). */
    private UUID createStaffWithPermissions(String... codes) {
        UUID setupActor = createSuperAdminActor();
        AdminRoleResponse role = actingAs(setupActor, () -> roleService.create(
                new CreateAdminRoleRequest("Designation Statutory Authz Test " + unique(), null, List.of(codes)), "127.0.0.1", "JUnit"));
        AdminStaffResponse staff = actingAs(setupActor, () -> staffService.create(
                new CreateAdminStaffRequest(null, "designation-statutory-authz-staff-" + unique() + "@example.com", "Authz Actor", null,
                        List.of(role.id())), "127.0.0.1", "JUnit"));
        return staff.id();
    }

    private UUID createDesignation(UUID actorId) {
        IndustryResponse industry = actingAs(actorId,
                () -> industryService.create(new CreateIndustryRequest("Statutory Authz Industry " + unique())));
        DesignationResponse created = actingAs(actorId, () -> designationService.create(
                new CreateDesignationRequest("Statutory Authz Role " + unique(), Set.of(industry.id()), industry.id(), null)));
        return created.id();
    }

    private UpdateDesignationStatutorySettingsRequest aPlaceholderRequest() {
        return new UpdateDesignationStatutorySettingsRequest(false, false, false, new BigDecimal("15000.00"));
    }

    // ---- every designation.* permission, even designation.edit, is NOT enough ---------------------

    @Test
    void updateStatutorySettings_withNoPermissionsAtAll_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        UpdateDesignationStatutorySettingsRequest request = aPlaceholderRequest();

        actingAs(noPerms, () -> assertThatThrownBy(() -> controller.updateStatutorySettings(UUID.randomUUID(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void updateStatutorySettings_withDesignationEditPermission_isStillRejected() {
        // The key distinction from every other Designation endpoint: designation.edit is the exact
        // permission the general Update/skill-category/image endpoints accept, but it must NOT be
        // enough here - this endpoint is Super-Admin-only, not permission-code-based.
        UUID withDesignationEdit = createStaffWithPermissions("designation.edit");
        UpdateDesignationStatutorySettingsRequest request = aPlaceholderRequest();

        actingAs(withDesignationEdit, () -> assertThatThrownBy(() -> controller.updateStatutorySettings(UUID.randomUUID(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void updateStatutorySettings_withEveryDesignationPermission_isStillRejected() {
        UUID withEveryPermission = createStaffWithPermissions(
                "designation.view", "designation.create", "designation.edit", "designation.toggle_status", "designation.delete");
        UpdateDesignationStatutorySettingsRequest request = aPlaceholderRequest();

        actingAs(withEveryPermission, () -> assertThatThrownBy(() -> controller.updateStatutorySettings(UUID.randomUUID(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    // ---- a real super-admin is allowed, and the update actually takes effect -----------------------

    @Test
    void updateStatutorySettings_asSuperAdmin_isAllowedAndActuallyUpdates() {
        UUID superAdmin = createSuperAdminActor();
        UUID designationId = createDesignation(superAdmin);

        DesignationResponse updated = actingAs(superAdmin,
                () -> controller.updateStatutorySettings(designationId, aPlaceholderRequest()).data());

        assertThat(updated.pfEnabled()).isFalse();
        assertThat(updated.esicEnabled()).isFalse();
        assertThat(updated.gratuityEnabled()).isFalse();
        assertThat(updated.maxDailyGrossPayCap()).isEqualByComparingTo("15000.00");
    }
}
