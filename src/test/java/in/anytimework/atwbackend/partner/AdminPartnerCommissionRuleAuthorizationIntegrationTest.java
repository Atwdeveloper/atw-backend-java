package in.anytimework.atwbackend.partner;

import in.anytimework.atwbackend.identity.api.role.dto.AdminRoleResponse;
import in.anytimework.atwbackend.identity.api.role.dto.CreateAdminRoleRequest;
import in.anytimework.atwbackend.identity.api.staff.dto.AdminStaffResponse;
import in.anytimework.atwbackend.identity.api.staff.dto.CreateAdminStaffRequest;
import in.anytimework.atwbackend.identity.application.AdminRoleService;
import in.anytimework.atwbackend.identity.application.AdminStaffService;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.partner.api.admin.AdminPartnerCommissionRuleController;
import in.anytimework.atwbackend.partner.api.admin.dto.CreatePartnerCommissionRuleRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerCommissionRuleResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.UpdateActiveStatusRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.UpdatePartnerCommissionRuleRequest;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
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
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves the commission-rule endpoints' access rules: reading needs {@code partner.view}; every write is
 * Super-Admin-only, so even a staff admin holding {@code partner.view} cannot create, rename, make-default
 * or change the status of a rule.
 *
 * <p>Same approach as {@code DesignationStatutorySettingsAuthorizationIntegrationTest}: calls the real,
 * Spring-proxied controller bean under a {@code SecurityContext} built by the real
 * {@code JwtAuthenticationConverter}. {@code @PreAuthorize} runs before the method body, so a denied call
 * never touches the database and its id argument can be a placeholder. Creating the staff role also proves
 * V91 seeded the {@code partner.view} permission row (role creation only accepts known codes).</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class AdminPartnerCommissionRuleAuthorizationIntegrationTest {

    @Autowired
    private AdminPartnerCommissionRuleController controller;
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

    /** Copied from {@code DesignationStatutorySettingsAuthorizationIntegrationTest.actingAs}. */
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
        AdminUser superAdmin = adminUsers.save(new AdminUser("partner-rule-authz-actor-" + unique(),
                "partner-rule-authz-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false));
        return superAdmin.getId();
    }

    /** A staff admin holding exactly the given permission codes (none at all when called with none). */
    private UUID createStaffWithPermissions(String... codes) {
        UUID setupActor = createSuperAdminActor();
        AdminRoleResponse role = actingAs(setupActor, () -> roleService.create(
                new CreateAdminRoleRequest("Partner Rule Authz Test " + unique(), null, List.of(codes)), "127.0.0.1", "JUnit"));
        AdminStaffResponse staff = actingAs(setupActor, () -> staffService.create(
                new CreateAdminStaffRequest(null, "partner-rule-authz-staff-" + unique() + "@example.com", "Authz Actor", null,
                        List.of(role.id())), "127.0.0.1", "JUnit"));
        return staff.id();
    }

    private static CreatePartnerCommissionRuleRequest aCreateRequest() {
        return new CreatePartnerCommissionRuleRequest("Authz rule " + unique(), null, new BigDecimal("10.00"),
                new BigDecimal("10.00"), null);
    }

    // ---- reads: partner.view ----------------------------------------------------------------------

    @Test
    void list_withNoPermissions_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> controller.list(null, null, PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void listAndGet_withPartnerView_areAllowed() {
        UUID superAdmin = createSuperAdminActor();
        PartnerCommissionRuleResponse created = actingAs(superAdmin, () -> controller.create(aCreateRequest()).data());
        UUID viewer = createStaffWithPermissions("partner.view");

        PartnerCommissionRuleResponse fetched = actingAs(viewer, () -> controller.get(created.id()).data());
        long listed = actingAs(viewer, () -> controller.list(null, created.name(), PageRequest.of(0, 20)).data().totalElements());

        assertThat(fetched.name()).isEqualTo(created.name());
        assertThat(listed).isEqualTo(1);
    }

    // ---- writes: Super Admin only - partner.view is NOT enough -------------------------------------

    @Test
    void everyWrite_withPartnerView_isStillRejected() {
        UUID viewer = createStaffWithPermissions("partner.view");
        UUID placeholderId = UUID.randomUUID();

        actingAs(viewer, () -> {
            assertThatThrownBy(() -> controller.create(aCreateRequest())).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.update(placeholderId, new UpdatePartnerCommissionRuleRequest("X", null)))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.makeDefault(placeholderId)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.updateStatus(placeholderId, new UpdateActiveStatusRequest(ActiveStatus.INACTIVE)))
                    .isInstanceOf(AccessDeniedException.class);
        });
    }

    @Test
    void everyWrite_asSuperAdmin_isAllowedAndTakesEffect() {
        UUID superAdmin = createSuperAdminActor();

        PartnerCommissionRuleResponse created = actingAs(superAdmin, () -> controller.create(aCreateRequest()).data());
        String newName = "Authz renamed " + unique();
        PartnerCommissionRuleResponse renamed = actingAs(superAdmin,
                () -> controller.update(created.id(), new UpdatePartnerCommissionRuleRequest(newName, "note")).data());
        PartnerCommissionRuleResponse madeDefault = actingAs(superAdmin, () -> controller.makeDefault(created.id()).data());

        assertThat(created.status()).isEqualTo(ActiveStatus.ACTIVE);
        assertThat(created.defaultRule()).isFalse();
        assertThat(renamed.name()).isEqualTo(newName);
        assertThat(madeDefault.defaultRule()).isTrue();
    }
}
