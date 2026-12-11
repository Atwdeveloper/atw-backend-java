package in.anytimework.atwbackend.payroll;

import in.anytimework.atwbackend.identity.api.role.dto.AdminRoleResponse;
import in.anytimework.atwbackend.identity.api.role.dto.CreateAdminRoleRequest;
import in.anytimework.atwbackend.identity.api.staff.dto.AdminStaffResponse;
import in.anytimework.atwbackend.identity.api.staff.dto.CreateAdminStaffRequest;
import in.anytimework.atwbackend.identity.application.AdminRoleService;
import in.anytimework.atwbackend.identity.application.AdminStaffService;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.api.admin.AdminPayComponentController;
import in.anytimework.atwbackend.payroll.api.admin.AdminPayrollRateController;
import in.anytimework.atwbackend.payroll.api.admin.AdminPayrollSettingController;
import in.anytimework.atwbackend.payroll.api.admin.dto.CreatePayComponentRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.CreatePayComponentStatutoryMappingRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.CreatePayrollRateRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.CreatePayrollSettingRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.PayComponentResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.UpdateActiveStatusRequest;
import in.anytimework.atwbackend.payroll.domain.PayrollRateType;
import in.anytimework.atwbackend.payroll.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.domain.StatutoryHead;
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
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves EVERY new payroll-module admin controller genuinely rejects a caller lacking the matching
 * permission, across all four permission modules this round introduces ({@code payroll_rate.*},
 * {@code payroll_setting.*}, {@code pay_component.*}, {@code pay_component_statutory_mapping.*}) - mirrors
 * the standard approach this codebase uses for every such authorization-only suite (the real, Spring-proxied
 * controller bean, under a simulated {@code SecurityContext}; {@code @PreAuthorize}'s method-security
 * interceptor runs before the target method body, so every denial case never actually touches the
 * database and needs no real fixture).
 */
@SpringBootTest
@ActiveProfiles("test")
class PayrollAuthorizationIntegrationTest {

    @Autowired
    private AdminPayrollRateController rateController;
    @Autowired
    private AdminPayrollSettingController settingController;
    @Autowired
    private AdminPayComponentController componentController;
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

    /** Far enough in the future (and randomized) that it can never collide with any 2026-01-01 seed row or another test/run's row - same reasoning as the identical far-future-date helper used elsewhere in this codebase's rate-admin tests. */
    private static LocalDate uniqueFutureEffectiveDate() {
        return LocalDate.of(2200, 1, 1).plusDays(ThreadLocalRandom.current().nextInt(0, 100_000));
    }

    /** The standard {@code actingAs} helper this codebase's authorization-only suites use - see this class's own Javadoc for why. */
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
        AdminUser superAdmin = adminUsers.save(new AdminUser("payroll-authz-actor-" + unique(),
                "payroll-authz-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false));
        return superAdmin.getId();
    }

    /** A staff admin holding exactly the given permission codes (no codes at all when called with none). */
    private UUID createStaffWithPermissions(String... codes) {
        UUID setupActor = createSuperAdminActor();
        AdminRoleResponse role = actingAs(setupActor, () -> roleService.create(
                new CreateAdminRoleRequest("Payroll Authz Test " + unique(), null, List.of(codes)), "127.0.0.1", "JUnit"));
        AdminStaffResponse staff = actingAs(setupActor, () -> staffService.create(
                new CreateAdminStaffRequest(null, "payroll-authz-staff-" + unique() + "@example.com", "Authz Actor", null,
                        List.of(role.id())), "127.0.0.1", "JUnit"));
        return staff.id();
    }

    // ================================================================================================
    // payroll_rate
    // ================================================================================================

    @Test
    void payrollRate_list_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> rateController.list(null, null, PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void payrollRate_create_withoutCreatePermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        CreatePayrollRateRequest request = new CreatePayrollRateRequest(PayrollRateType.GST_PERCENT, new BigDecimal("18.0000"), uniqueFutureEffectiveDate());

        actingAs(noPerms, () -> assertThatThrownBy(() -> rateController.create(request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void payrollRate_updateStatus_withoutToggleStatusPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        UpdateActiveStatusRequest request = new UpdateActiveStatusRequest(ActiveStatus.INACTIVE);

        actingAs(noPerms, () -> assertThatThrownBy(() -> rateController.updateStatus(UUID.randomUUID(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void payrollRate_list_withViewPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("payroll_rate.view");

        assertThatCode(() -> actingAs(withPerm, () -> rateController.list(null, null, PageRequest.of(0, 20))))
                .doesNotThrowAnyException();
    }

    // ================================================================================================
    // payroll_setting
    // ================================================================================================

    @Test
    void payrollSetting_list_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> settingController.list(null, null, PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void payrollSetting_create_withoutCreatePermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        CreatePayrollSettingRequest request = new CreatePayrollSettingRequest(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, "WARN", uniqueFutureEffectiveDate());

        actingAs(noPerms, () -> assertThatThrownBy(() -> settingController.create(request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void payrollSetting_updateStatus_withoutToggleStatusPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        UpdateActiveStatusRequest request = new UpdateActiveStatusRequest(ActiveStatus.INACTIVE);

        actingAs(noPerms, () -> assertThatThrownBy(() -> settingController.updateStatus(UUID.randomUUID(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void payrollSetting_list_withViewPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("payroll_setting.view");

        assertThatCode(() -> actingAs(withPerm, () -> settingController.list(null, null, PageRequest.of(0, 20))))
                .doesNotThrowAnyException();
    }

    // ================================================================================================
    // pay_component
    // ================================================================================================

    @Test
    void payComponent_list_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> componentController.listComponents(null, null, PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void payComponent_create_withoutCreatePermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        CreatePayComponentRequest request = new CreatePayComponentRequest("TEST_" + unique(), "Test Component", 99);

        actingAs(noPerms, () -> assertThatThrownBy(() -> componentController.createComponent(request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void payComponent_updateStatus_withoutToggleStatusPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        UpdateActiveStatusRequest request = new UpdateActiveStatusRequest(ActiveStatus.INACTIVE);

        actingAs(noPerms, () -> assertThatThrownBy(() -> componentController.updateComponentStatus(UUID.randomUUID(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void payComponent_list_withViewPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("pay_component.view");

        assertThatCode(() -> actingAs(withPerm, () -> componentController.listComponents(null, null, PageRequest.of(0, 20))))
                .doesNotThrowAnyException();
    }

    // ================================================================================================
    // pay_component_statutory_mapping
    // ================================================================================================

    @Test
    void statutoryMapping_list_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> componentController.listMappings(null, null, null, PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void statutoryMapping_create_withoutCreatePermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        CreatePayComponentStatutoryMappingRequest request = new CreatePayComponentStatutoryMappingRequest(
                UUID.randomUUID(), StatutoryHead.WAGE_BASE_TEST, true, uniqueFutureEffectiveDate());

        actingAs(noPerms, () -> assertThatThrownBy(() -> componentController.createMapping(request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void statutoryMapping_updateStatus_withoutToggleStatusPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        UpdateActiveStatusRequest request = new UpdateActiveStatusRequest(ActiveStatus.INACTIVE);

        actingAs(noPerms, () -> assertThatThrownBy(() -> componentController.updateMappingStatus(UUID.randomUUID(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void statutoryMapping_create_withCreatePermission_isAllowed() {
        UUID setupActor = createSuperAdminActor();
        PayComponentResponse component = actingAs(setupActor, () -> componentController.createComponent(
                new CreatePayComponentRequest("TEST_" + unique(), "Test Component", 99)).data());
        UUID withPerm = createStaffWithPermissions("pay_component_statutory_mapping.create");
        CreatePayComponentStatutoryMappingRequest request = new CreatePayComponentStatutoryMappingRequest(
                component.id(), StatutoryHead.WAGE_BASE_TEST, true, uniqueFutureEffectiveDate());

        assertThatCode(() -> actingAs(withPerm, () -> componentController.createMapping(request)))
                .doesNotThrowAnyException();
    }

    // ---- sanity check the other direction too: super-admin bypasses every payroll permission check ---

    @Test
    void superAdmin_bypassesEveryPayrollPermissionCheck() {
        UUID superAdmin = createSuperAdminActor();

        assertThatCode(() -> actingAs(superAdmin, () -> {
            rateController.list(null, null, PageRequest.of(0, 20));
            settingController.list(null, null, PageRequest.of(0, 20));
            componentController.listComponents(null, null, PageRequest.of(0, 20));
            componentController.listMappings(null, null, null, PageRequest.of(0, 20));
        })).doesNotThrowAnyException();
    }
}
