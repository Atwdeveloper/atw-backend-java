package in.anytimework.atwbackend.payroll;

import in.anytimework.atwbackend.attendance.api.admin.AdminPayrollSweepController;
import in.anytimework.atwbackend.identity.api.role.dto.AdminRoleResponse;
import in.anytimework.atwbackend.identity.api.role.dto.CreateAdminRoleRequest;
import in.anytimework.atwbackend.identity.api.staff.dto.AdminStaffResponse;
import in.anytimework.atwbackend.identity.api.staff.dto.CreateAdminStaffRequest;
import in.anytimework.atwbackend.identity.application.AdminRoleService;
import in.anytimework.atwbackend.identity.application.AdminStaffService;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.api.admin.AdminPayrollAnomalyController;
import in.anytimework.atwbackend.payroll.api.admin.AdminPayrollCreditController;
import in.anytimework.atwbackend.payroll.api.admin.AdminPayrollMonthCloseController;
import in.anytimework.atwbackend.payroll.api.admin.AdminPayrollReportController;
import in.anytimework.atwbackend.payroll.api.admin.dto.RecordChallanDetailsRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.ResolveAnomalyRequest;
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

import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves EVERY new {@code payroll.*} permission code introduced by {@code V58__payroll_credit.sql} for the
 * payroll processing engine phase genuinely gates its endpoint - mirrors {@code
 * DeductionAuthorizationIntegrationTest}/{@code PayrollAuthorizationIntegrationTest}'s exact approach (the
 * real, Spring-proxied controller bean, under a simulated {@code SecurityContext}; {@code @PreAuthorize}'s
 * method-security interceptor runs before the target method body, so every denial case never actually
 * touches the database and needs no real fixture). Spans TWO modules' admin controllers deliberately - the
 * sweep trigger ({@code payroll.run_sweep}) lives in the attendance module for Spring Modulith cycle-
 * avoidance reasons (see {@code PayrollCreditSweepService}'s own Javadoc) while every other permission here
 * gates a payroll-module controller; the permission CODES are what this test proves, not which module's
 * package happens to expose the endpoint.
 *
 * <p>Not executed by the agent that wrote it - needs a live Postgres database per this phase's own
 * instructions; compiles and is left for the separate Verify phase to run, same as {@code
 * DeductionAuthorizationIntegrationTest} before it.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class PayrollEngineAuthorizationIntegrationTest {

    @Autowired
    private AdminPayrollCreditController creditController;
    @Autowired
    private AdminPayrollReportController reportController;
    @Autowired
    private AdminPayrollMonthCloseController monthCloseController;
    @Autowired
    private AdminPayrollAnomalyController anomalyController;
    @Autowired
    private AdminPayrollSweepController sweepController;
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
        AdminUser superAdmin = adminUsers.save(new AdminUser("payroll-authz-actor-" + unique(),
                "payroll-authz-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false));
        return superAdmin.getId();
    }

    private UUID createStaffWithPermissions(String... codes) {
        UUID setupActor = createSuperAdminActor();
        AdminRoleResponse role = actingAs(setupActor, () -> roleService.create(
                new CreateAdminRoleRequest("Payroll Engine Authz Test " + unique(), null, List.of(codes)), "127.0.0.1", "JUnit"));
        AdminStaffResponse staff = actingAs(setupActor, () -> staffService.create(
                new CreateAdminStaffRequest(null, "payroll-authz-staff-" + unique() + "@example.com", "Authz Actor", null,
                        List.of(role.id())), "127.0.0.1", "JUnit"));
        return staff.id();
    }

    private static YearMonth aMonth() {
        return YearMonth.now();
    }

    // =================================================================================================
    // payroll.view_credits
    // =================================================================================================

    @Test
    void creditList_withoutViewCreditsPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(
                () -> creditController.list(null, null, null, null, null, null, null, PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void creditGet_withViewCreditsPermission_passesAuthorization() {
        UUID withPerm = createStaffWithPermissions("payroll.view_credits");

        actingAs(withPerm, () -> assertThatThrownBy(() -> creditController.get(UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class));
    }

    // =================================================================================================
    // payroll.view_reports
    // =================================================================================================

    @Test
    void payslip_withoutViewReportsPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> reportController.payslip(UUID.randomUUID(), aMonth()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void payslip_withViewReportsPermission_passesAuthorization() {
        UUID withPerm = createStaffWithPermissions("payroll.view_reports");

        // Unknown workerId -> the service's own ResourceNotFoundException, never AccessDeniedException.
        actingAs(withPerm, () -> assertThatThrownBy(() -> reportController.payslip(UUID.randomUUID(), aMonth()))
                .isInstanceOf(ResourceNotFoundException.class));
    }

    @Test
    void salarySheet_withoutViewReportsPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> reportController.salarySheet(UUID.randomUUID(), aMonth()))
                .isInstanceOf(AccessDeniedException.class));
    }

    // =================================================================================================
    // payroll.close_month
    // =================================================================================================

    @Test
    void monthClose_get_withoutCloseMonthPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> monthCloseController.get(UUID.randomUUID(), aMonth()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void monthClose_get_withCloseMonthPermission_passesAuthorization() {
        UUID withPerm = createStaffWithPermissions("payroll.close_month");

        actingAs(withPerm, () -> assertThatThrownBy(() -> monthCloseController.get(UUID.randomUUID(), aMonth()))
                .isInstanceOf(ResourceNotFoundException.class));
    }

    @Test
    void closeEarnings_withoutCloseMonthPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> monthCloseController.closeEarnings(UUID.randomUUID(), aMonth()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void closeEarnings_withCloseMonthPermission_passesAuthorization() {
        UUID withPerm = createStaffWithPermissions("payroll.close_month");

        // Unknown companyId -> ResourceNotFoundException from requireCompanyExists, never AccessDeniedException.
        actingAs(withPerm, () -> assertThatThrownBy(() -> monthCloseController.closeEarnings(UUID.randomUUID(), aMonth()))
                .isInstanceOf(ResourceNotFoundException.class));
    }

    @Test
    void recordChallanDetails_withoutCloseMonthPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        var request = new RecordChallanDetailsRequest("TRRN1", null, null);

        actingAs(noPerms, () -> assertThatThrownBy(() -> monthCloseController.recordChallanDetails(UUID.randomUUID(), aMonth(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    // =================================================================================================
    // payroll.manage_anomalies
    // =================================================================================================

    @Test
    void anomalyList_withoutManageAnomaliesPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(
                () -> anomalyController.list(null, null, null, null, PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void anomalyList_withManageAnomaliesPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("payroll.manage_anomalies");

        assertThatCode(() -> actingAs(withPerm, () -> anomalyController.list(null, null, null, null, PageRequest.of(0, 20))))
                .doesNotThrowAnyException();
    }

    @Test
    void anomalyResolve_withoutManageAnomaliesPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();
        var request = new ResolveAnomalyRequest("fixed");

        actingAs(noPerms, () -> assertThatThrownBy(() -> anomalyController.resolve(UUID.randomUUID(), request))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void anomalyResolve_withManageAnomaliesPermission_passesAuthorization() {
        UUID withPerm = createStaffWithPermissions("payroll.manage_anomalies");
        var request = new ResolveAnomalyRequest("fixed");

        actingAs(withPerm, () -> assertThatThrownBy(() -> anomalyController.resolve(UUID.randomUUID(), request))
                .isInstanceOf(ResourceNotFoundException.class));
    }

    // =================================================================================================
    // payroll.run_sweep (attendance module's own controller, same permission namespace)
    // =================================================================================================

    @Test
    void sweep_withoutRunSweepPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(sweepController::sweep).isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void sweep_withRunSweepPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("payroll.run_sweep");

        // No natural "business rejection" exists for a parameterless sweep - a clean run (possibly
        // processing zero assignments) is itself the proof authorization passed.
        assertThatCode(() -> actingAs(withPerm, sweepController::sweep)).doesNotThrowAnyException();
    }

    // ---- sanity check the other direction too: super-admin bypasses every payroll-engine permission check ---

    @Test
    void superAdmin_bypassesEveryPayrollEnginePermissionCheck() {
        UUID superAdmin = createSuperAdminActor();

        assertThatCode(() -> actingAs(superAdmin, () -> {
            try {
                creditController.get(UUID.randomUUID());
            } catch (ResourceNotFoundException expected) {
                // Expected business rejection for a random id - proves authorization passed, not denied.
            }
            try {
                reportController.payslip(UUID.randomUUID(), aMonth());
            } catch (ResourceNotFoundException expected) {
                // Expected business rejection for an unknown worker - proves authorization passed, not denied.
            }
            try {
                monthCloseController.get(UUID.randomUUID(), aMonth());
            } catch (ResourceNotFoundException expected) {
                // Expected business rejection for no month-close row yet - proves authorization passed, not denied.
            }
            try {
                anomalyController.resolve(UUID.randomUUID(), new ResolveAnomalyRequest(null));
            } catch (ResourceNotFoundException expected) {
                // Expected business rejection for an unknown id - proves authorization passed, not denied.
            }
            sweepController.sweep();
        })).doesNotThrowAnyException();
    }
}
