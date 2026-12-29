package in.anytimework.atwbackend.payroll;

import in.anytimework.atwbackend.identity.api.role.dto.AdminRoleResponse;
import in.anytimework.atwbackend.identity.api.role.dto.CreateAdminRoleRequest;
import in.anytimework.atwbackend.identity.api.staff.dto.AdminStaffResponse;
import in.anytimework.atwbackend.identity.api.staff.dto.CreateAdminStaffRequest;
import in.anytimework.atwbackend.identity.application.AdminRoleService;
import in.anytimework.atwbackend.identity.application.AdminStaffService;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.api.admin.AdminDeductionController;
import in.anytimework.atwbackend.payroll.api.admin.dto.CreateDeductionRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.DecideDeductionRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.StopDeductionRequest;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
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

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves EVERY new {@code deduction.*} permission code (introduced by {@code V55__worker_deduction.sql})
 * genuinely gates its endpoint (the real, Spring-proxied controller bean, under a simulated {@code SecurityContext}; {@code @PreAuthorize}'s
 * method-security interceptor runs before the target method body, so every denial case never actually
 * touches the database and needs no real fixture). The "holding the permission is NOT also denied" direction
 * uses random/unknown ids on purpose: reaching the service's own business
 * validation (never {@link AccessDeniedException}) is exactly what proves authorization passed, without
 * needing a real company/worker fixture.
 */
@SpringBootTest
@ActiveProfiles("test")
class DeductionAuthorizationIntegrationTest {

    @Autowired
    private AdminDeductionController deductionController;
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

    /** Copied from {@code PayrollAuthorizationIntegrationTest.actingAs} - see that class's own Javadoc. */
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
        AdminUser superAdmin = adminUsers.save(new AdminUser("deduction-authz-actor-" + unique(),
                "deduction-authz-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false));
        return superAdmin.getId();
    }

    private UUID createStaffWithPermissions(String... codes) {
        UUID setupActor = createSuperAdminActor();
        AdminRoleResponse role = actingAs(setupActor, () -> roleService.create(
                new CreateAdminRoleRequest("Deduction Authz Test " + unique(), null, List.of(codes)), "127.0.0.1", "JUnit"));
        AdminStaffResponse staff = actingAs(setupActor, () -> staffService.create(
                new CreateAdminStaffRequest(null, "deduction-authz-staff-" + unique() + "@example.com", "Authz Actor", null,
                        List.of(role.id())), "127.0.0.1", "JUnit"));
        return staff.id();
    }

    // =================================================================================================
    // deduction.create
    // =================================================================================================

    @Test
    void create_withoutCreatePermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        var request = aRequest();

        actingAs(noPerms, () -> assertThatThrownBy(() -> deductionController.create(request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void create_withCreatePermission_passesAuthorization() {
        UUID withPerm = createStaffWithPermissions("deduction.create");
        var request = aRequest();

        // Proves authorization passed (never AccessDeniedException) - unknown deduction type, so the service's
        // own existence check rejects it (404), a BUSINESS rejection, not a permission one.
        actingAs(withPerm, () -> assertThatThrownBy(() -> deductionController.create(request))
                .isInstanceOf(ResourceNotFoundException.class));
    }

    /** A request for an unknown type on an unknown assignment: past authorization, the service answers 404. */
    private static CreateDeductionRequest aRequest() {
        return new CreateDeductionRequest(UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("10.00"), false, null,
                null, null);
    }

    @Test
    void preview_withoutCreatePermission_isRejected() {
        UUID noPerms = createStaffWithPermissions("deduction.view");

        actingAs(noPerms, () -> assertThatThrownBy(() -> deductionController.preview(aRequest()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void preview_withCreatePermission_passesAuthorization() {
        UUID withPerm = createStaffWithPermissions("deduction.create");

        actingAs(withPerm, () -> assertThatThrownBy(() -> deductionController.preview(aRequest()))
                .isInstanceOf(ResourceNotFoundException.class));
    }

    @Test
    void stop_withoutCreatePermission_isRejected() {
        // Approving is a different duty: an approver alone can't stop a deduction.
        UUID approverOnly = createStaffWithPermissions("deduction.view", "deduction.approve");

        actingAs(approverOnly, () -> assertThatThrownBy(() -> deductionController.stop(UUID.randomUUID(),
                new StopDeductionRequest("Worker moved to another canteen")))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void stop_withCreatePermission_passesAuthorization() {
        UUID withPerm = createStaffWithPermissions("deduction.create");

        actingAs(withPerm, () -> assertThatThrownBy(() -> deductionController.stop(UUID.randomUUID(),
                new StopDeductionRequest("Worker moved to another canteen")))
                .isInstanceOf(ResourceNotFoundException.class));
    }

    // =================================================================================================
    // deduction.approve
    // =================================================================================================

    @Test
    void decide_withoutApprovePermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        var request = new DecideDeductionRequest(true);

        actingAs(noPerms, () -> assertThatThrownBy(() -> deductionController.decide(UUID.randomUUID(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void decide_withApprovePermission_passesAuthorization() {
        UUID withPerm = createStaffWithPermissions("deduction.approve");
        var request = new DecideDeductionRequest(true);

        actingAs(withPerm, () -> assertThatThrownBy(() -> deductionController.decide(UUID.randomUUID(), request))
                .isInstanceOf(ResourceNotFoundException.class));
    }

    // =================================================================================================
    // deduction.view
    // =================================================================================================

    @Test
    void list_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(
                () -> deductionController.list(null, null, null, null, null, null, null, null, PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void get_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> deductionController.get(UUID.randomUUID()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void list_withViewPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("deduction.view");

        assertThatCode(() -> actingAs(withPerm, () ->
                deductionController.list(null, null, null, null, null, null, null, null, PageRequest.of(0, 20))))
                .doesNotThrowAnyException();
    }

    // ---- sanity check the other direction too: super-admin bypasses every deduction permission check ---

    @Test
    void superAdmin_bypassesEveryDeductionPermissionCheck() {
        UUID superAdmin = createSuperAdminActor();

        assertThatCode(() -> actingAs(superAdmin, () -> {
            deductionController.list(null, null, null, null, null, null, null, null, PageRequest.of(0, 20));
            try {
                deductionController.get(UUID.randomUUID());
            } catch (ResourceNotFoundException expected) {
                // Expected business rejection for a random id - proves authorization passed, not denied.
            }
            try {
                deductionController.create(aRequest());
            } catch (ResourceNotFoundException expected) {
                // Expected business rejection for an unknown type - proves authorization passed, not denied.
            }
            try {
                deductionController.decide(UUID.randomUUID(), new DecideDeductionRequest(true));
            } catch (ResourceNotFoundException expected) {
                // Expected business rejection for an unknown id - proves authorization passed, not denied.
            }
        })).doesNotThrowAnyException();
    }
}
