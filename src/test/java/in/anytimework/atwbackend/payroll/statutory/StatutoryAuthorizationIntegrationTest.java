package in.anytimework.atwbackend.payroll.statutory;

import in.anytimework.atwbackend.identity.api.role.dto.AdminRoleResponse;
import in.anytimework.atwbackend.identity.api.role.dto.CreateAdminRoleRequest;
import in.anytimework.atwbackend.identity.api.staff.dto.AdminStaffResponse;
import in.anytimework.atwbackend.identity.api.staff.dto.CreateAdminStaffRequest;
import in.anytimework.atwbackend.identity.application.AdminRoleService;
import in.anytimework.atwbackend.identity.application.AdminStaffService;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.statutory.api.admin.AdminStatutoryController;
import in.anytimework.atwbackend.payroll.statutory.api.admin.dto.CreateStatutoryCategoryRequest;
import in.anytimework.atwbackend.payroll.statutory.api.admin.dto.StatutoryRowRequest;
import in.anytimework.atwbackend.payroll.statutory.api.admin.dto.StatutoryVersionRequest;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import in.anytimework.atwbackend.shared.api.ApiError;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Reads need {@code payroll.setup_view} (new in V68); every statutory change is Super Admin only, even for staff
 * holding the view permission. Same approach as {@code DeductionAuthorizationIntegrationTest}: the real,
 * Spring-proxied controller under a simulated {@code SecurityContext}. The "allowed" direction uses unknown ids or
 * an already-used code, so authorization passing is proven by a BUSINESS rejection and nothing is ever saved.
 */
@SpringBootTest
@ActiveProfiles("test")
class StatutoryAuthorizationIntegrationTest {

    @Autowired
    private AdminStatutoryController controller;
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
        AdminUser superAdmin = adminUsers.save(new AdminUser("statutory-authz-actor-" + unique(),
                "statutory-authz-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false));
        return superAdmin.getId();
    }

    private UUID createStaffWithPermissions(String... codes) {
        UUID setupActor = createSuperAdminActor();
        AdminRoleResponse role = actingAs(setupActor, () -> roleService.create(
                new CreateAdminRoleRequest("Statutory Authz Test " + unique(), null, List.of(codes)), "127.0.0.1", "JUnit"));
        AdminStaffResponse staff = actingAs(setupActor, () -> staffService.create(
                new CreateAdminStaffRequest(null, "statutory-authz-staff-" + unique() + "@example.com", "Authz Actor", null,
                        List.of(role.id())), "127.0.0.1", "JUnit"));
        return staff.id();
    }

    private static StatutoryVersionRequest versionRequest() {
        return new StatutoryVersionRequest(LocalDate.of(2099, 1, 1), false, "Authorization test", true,
                EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH, true, List.of(new StatutoryRowRequest(null,
                "Authz Row " + unique(), PaidBy.COMPANY, "Not in any file", true, new BigDecimal("1"), null, null, null,
                StatutoryRounding.UP)));
    }

    // ================================================================================================ reads

    @Test
    void list_withoutSetupView_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> controller.list(null)).isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void list_withSetupView_isAllowed() {
        UUID viewer = createStaffWithPermissions("payroll.setup_view");

        assertThatCode(() -> actingAs(viewer, () -> controller.list(null))).doesNotThrowAnyException();
    }

    @Test
    void history_withoutSetupView_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> controller.history(UUID.randomUUID()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void history_withSetupView_passesAuthorization() {
        UUID viewer = createStaffWithPermissions("payroll.setup_view");

        actingAs(viewer, () -> assertThatThrownBy(() -> controller.history(UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class));
    }

    // ================================================================================================ writes

    @Test
    void everyChange_isRejectedForStaff_evenWithSetupView() {
        UUID viewer = createStaffWithPermissions("payroll.setup_view");
        UUID categoryId = UUID.randomUUID();

        actingAs(viewer, () -> {
            assertThatThrownBy(() -> controller.create(new CreateStatutoryCategoryRequest("AUTHZ_" + unique().toUpperCase(),
                    "Authz " + unique(), versionRequest()))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.preview(categoryId, null, versionRequest()))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.changeFromDate(categoryId, versionRequest()))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.cancel(categoryId, UUID.randomUUID()))
                    .isInstanceOf(AccessDeniedException.class);
        });
    }

    @Test
    void superAdmin_passesEveryCheck_andReachesTheBusinessRules() {
        UUID superAdmin = createSuperAdminActor();
        UUID unknown = UUID.randomUUID();

        actingAs(superAdmin, () -> {
            // "EPF" is already used: a business rejection, so authorization passed and nothing was saved.
            assertThatThrownBy(() -> controller.create(new CreateStatutoryCategoryRequest("EPF", "Authz " + unique(),
                    versionRequest())))
                    .isInstanceOf(BusinessRuleException.class)
                    .satisfies(ex -> assertThat(((BusinessRuleException) ex).getFieldErrors())
                            .extracting(ApiError.FieldError::field).containsExactly("code"));
            assertThatThrownBy(() -> controller.preview(unknown, null, versionRequest()))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> controller.changeFromDate(unknown, versionRequest()))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> controller.cancel(unknown, UUID.randomUUID()))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatCode(() -> controller.list(null)).doesNotThrowAnyException();
        });
    }
}
