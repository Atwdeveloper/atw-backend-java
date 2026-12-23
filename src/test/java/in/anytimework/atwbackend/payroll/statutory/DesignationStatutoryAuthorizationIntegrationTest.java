package in.anytimework.atwbackend.payroll.statutory;

import in.anytimework.atwbackend.identity.api.role.dto.AdminRoleResponse;
import in.anytimework.atwbackend.identity.api.role.dto.CreateAdminRoleRequest;
import in.anytimework.atwbackend.identity.api.staff.dto.AdminStaffResponse;
import in.anytimework.atwbackend.identity.api.staff.dto.CreateAdminStaffRequest;
import in.anytimework.atwbackend.identity.application.AdminRoleService;
import in.anytimework.atwbackend.identity.application.AdminStaffService;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.statutory.api.admin.AdminDesignationStatutoryController;
import in.anytimework.atwbackend.payroll.statutory.api.admin.dto.ScheduleDesignationSwitchRequest;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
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

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Reading a designation's switches needs {@code payroll.setup_view}; changing or cancelling them is Super Admin only,
 * even for staff holding the view permission (they change cost and pay for every vacancy under the designation). Same
 * approach as {@code PayrollSettingAuthorizationIntegrationTest}: the real, Spring-proxied controller under a simulated
 * {@code SecurityContext}. The "allowed" direction uses an unknown designation id, so passing authorization is proven by
 * a 404 and nothing is ever saved.
 */
@SpringBootTest
@ActiveProfiles("test")
class DesignationStatutoryAuthorizationIntegrationTest {

    @Autowired
    private AdminDesignationStatutoryController controller;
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

    /** Copied from {@code StatutoryAuthorizationIntegrationTest.actingAs}. */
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

    private UUID createSuperAdmin() {
        return adminUsers.save(new AdminUser("switch-authz-actor-" + unique(),
                "switch-authz-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false)).getId();
    }

    private UUID createStaffWithPermissions(String... codes) {
        UUID setupActor = createSuperAdmin();
        AdminRoleResponse role = actingAs(setupActor, () -> roleService.create(
                new CreateAdminRoleRequest("Switch Authz Test " + unique(), null, List.of(codes)), "127.0.0.1", "JUnit"));
        AdminStaffResponse staff = actingAs(setupActor, () -> staffService.create(
                new CreateAdminStaffRequest(null, "switch-authz-staff-" + unique() + "@example.com", "Authz Actor", null,
                        List.of(role.id())), "127.0.0.1", "JUnit"));
        return staff.id();
    }

    private static ScheduleDesignationSwitchRequest aChange() {
        return new ScheduleDesignationSwitchRequest(LocalDate.now().plusDays(30), "Authorization test",
                List.of(new ScheduleDesignationSwitchRequest.Switch(UUID.randomUUID(), false)));
    }

    @Test
    void view_withoutSetupView_isRejected() {
        UUID other = createStaffWithPermissions("designation.view", "designation.edit");

        actingAs(other, () -> assertThatThrownBy(() -> controller.view(UUID.randomUUID(), null))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void view_withSetupView_passesAuthorization() {
        UUID viewer = createStaffWithPermissions("payroll.setup_view");

        actingAs(viewer, () -> assertThatThrownBy(() -> controller.view(UUID.randomUUID(), null))
                .isInstanceOf(ResourceNotFoundException.class));
    }

    @Test
    void changes_areSuperAdminOnly_evenWithSetupViewAndEveryDesignationPermission() {
        UUID staff = createStaffWithPermissions("payroll.setup_view", "designation.view", "designation.create",
                "designation.edit", "designation.toggle_status", "designation.delete");

        actingAs(staff, () -> {
            assertThatThrownBy(() -> controller.schedule(UUID.randomUUID(), aChange())).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.cancel(UUID.randomUUID(), UUID.randomUUID()))
                    .isInstanceOf(AccessDeniedException.class);
        });
    }

    @Test
    void changes_passAuthorization_forASuperAdmin() {
        UUID superAdmin = createSuperAdmin();

        actingAs(superAdmin, () -> {
            assertThatThrownBy(() -> controller.schedule(UUID.randomUUID(), aChange()))
                    .isInstanceOf(ResourceNotFoundException.class).hasMessage("Designation not found");
            assertThatThrownBy(() -> controller.cancel(UUID.randomUUID(), UUID.randomUUID()))
                    .isInstanceOf(ResourceNotFoundException.class).hasMessage("Designation not found");
        });
    }
}
