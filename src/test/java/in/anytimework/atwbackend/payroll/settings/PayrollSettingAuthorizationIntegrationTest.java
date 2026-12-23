package in.anytimework.atwbackend.payroll.settings;

import in.anytimework.atwbackend.identity.api.role.dto.AdminRoleResponse;
import in.anytimework.atwbackend.identity.api.role.dto.CreateAdminRoleRequest;
import in.anytimework.atwbackend.identity.api.staff.dto.AdminStaffResponse;
import in.anytimework.atwbackend.identity.api.staff.dto.CreateAdminStaffRequest;
import in.anytimework.atwbackend.identity.application.AdminRoleService;
import in.anytimework.atwbackend.identity.application.AdminStaffService;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.settings.api.admin.AdminPayrollSettingController;
import in.anytimework.atwbackend.payroll.settings.api.admin.dto.ScheduleSettingChangeRequest;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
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
import tools.jackson.databind.node.JsonNodeFactory;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Reads need {@code payroll.setup_view}; every change (schedule, cancel) and the preview are Super Admin only, even for
 * staff holding the view permission (plan §18 J). Same approach as {@code StatutoryAuthorizationIntegrationTest}: the
 * real, Spring-proxied controller under a simulated {@code SecurityContext}. The "allowed" direction for writes sends
 * a date in the past or an unknown id, so passing authorization is proven by a BUSINESS rejection and nothing is
 * ever saved.
 */
@SpringBootTest
@ActiveProfiles("test")
class PayrollSettingAuthorizationIntegrationTest {

    @Autowired
    private AdminPayrollSettingController controller;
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
        return adminUsers.save(new AdminUser("settings-authz-actor-" + unique(),
                "settings-authz-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false)).getId();
    }

    private UUID createStaffWithPermissions(String... codes) {
        UUID setupActor = createSuperAdmin();
        AdminRoleResponse role = actingAs(setupActor, () -> roleService.create(
                new CreateAdminRoleRequest("Settings Authz Test " + unique(), null, List.of(codes)), "127.0.0.1", "JUnit"));
        AdminStaffResponse staff = actingAs(setupActor, () -> staffService.create(
                new CreateAdminStaffRequest(null, "settings-authz-staff-" + unique() + "@example.com", "Authz Actor", null,
                        List.of(role.id())), "127.0.0.1", "JUnit"));
        return staff.id();
    }

    /** A change dated yesterday: refused by the business rules ("Pick a future date."), so nothing is saved. */
    private static ScheduleSettingChangeRequest pastChange() {
        return new ScheduleSettingChangeRequest(PayrollSettingKey.GST_PERCENT, JsonNodeFactory.instance.numberNode(20),
                LocalDate.now().minusDays(2), "Authorization test");
    }

    // ================================================================================================ reads

    @Test
    void reads_withoutSetupView_areRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> {
            assertThatThrownBy(() -> controller.list(null)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.history(PayrollSettingKey.GST_PERCENT))
                    .isInstanceOf(AccessDeniedException.class);
        });
    }

    @Test
    void reads_withSetupView_areAllowed() {
        UUID viewer = createStaffWithPermissions("payroll.setup_view");

        assertThatCode(() -> actingAs(viewer, () -> {
            controller.list(null);
            controller.history(PayrollSettingKey.GST_PERCENT);
        })).doesNotThrowAnyException();
    }

    // ================================================================================================ writes

    @Test
    void writesAndPreview_areSuperAdminOnly_evenWithSetupView() {
        UUID viewer = createStaffWithPermissions("payroll.setup_view");

        actingAs(viewer, () -> {
            assertThatThrownBy(() -> controller.schedule(pastChange())).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.preview(pastChange())).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.cancel(UUID.randomUUID())).isInstanceOf(AccessDeniedException.class);
        });
    }

    @Test
    void writesAndPreview_passAuthorization_forASuperAdmin() {
        UUID superAdmin = createSuperAdmin();

        actingAs(superAdmin, () -> {
            assertThatThrownBy(() -> controller.schedule(pastChange())).isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("Pick a future date.");
            assertThatThrownBy(() -> controller.preview(pastChange())).isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("Pick a future date.");
            assertThatThrownBy(() -> controller.cancel(UUID.randomUUID())).isInstanceOf(ResourceNotFoundException.class);
        });
    }
}
