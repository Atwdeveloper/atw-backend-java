package in.anytimework.atwbackend.payroll.deduction;

import in.anytimework.atwbackend.identity.api.role.dto.AdminRoleResponse;
import in.anytimework.atwbackend.identity.api.role.dto.CreateAdminRoleRequest;
import in.anytimework.atwbackend.identity.api.staff.dto.AdminStaffResponse;
import in.anytimework.atwbackend.identity.api.staff.dto.CreateAdminStaffRequest;
import in.anytimework.atwbackend.identity.application.AdminRoleService;
import in.anytimework.atwbackend.identity.application.AdminStaffService;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.api.admin.dto.UpdateActiveStatusRequest;
import in.anytimework.atwbackend.payroll.deduction.api.admin.AdminDeductionTypeController;
import in.anytimework.atwbackend.payroll.deduction.api.admin.dto.DeductionTypeRequest;
import in.anytimework.atwbackend.payroll.deduction.api.admin.dto.DeductionTypeResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Who may use Deduction Types: reading needs {@code payroll.deduction_type_manage}, {@code deduction.view} or
 * {@code deduction.create}; every change needs {@code payroll.deduction_type_manage}; a type without approval (new,
 * or switched off) needs a Super Admin (decision U1). Same approach as {@code PayrollSettingAuthorizationIntegrationTest}
 * (the real, Spring-proxied controller under a simulated {@code SecurityContext}). The "allowed" cases really add and
 * edit types, inside {@link #rolledBack}: a transaction that always rolls back, so the shared test database keeps its
 * four seeds. (The test class can't be {@code @Transactional}: the staff setup writes its audit log in a separate
 * transaction, which can't see an uncommitted admin.)
 */
@SpringBootTest
@ActiveProfiles("test")
class DeductionTypeAuthorizationIntegrationTest {

    @Autowired
    private AdminDeductionTypeController controller;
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
    @Autowired
    private PlatformTransactionManager transactionManager;

    /** Runs {@code action} as {@code adminId} in a transaction that is always rolled back. */
    private void rolledBack(UUID adminId, Runnable action) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            status.setRollbackOnly();
            actingAs(adminId, action);
        });
    }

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
        return adminUsers.save(new AdminUser("deduction-type-authz-actor-" + unique(),
                "deduction-type-authz-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false)).getId();
    }

    private UUID createStaffWithPermissions(String... codes) {
        UUID setupActor = createSuperAdmin();
        AdminRoleResponse role = actingAs(setupActor, () -> roleService.create(
                new CreateAdminRoleRequest("Deduction Type Authz Test " + unique(), null, List.of(codes)), "127.0.0.1", "JUnit"));
        AdminStaffResponse staff = actingAs(setupActor, () -> staffService.create(
                new CreateAdminStaffRequest(null, "deduction-type-authz-staff-" + unique() + "@example.com", "Authz Actor", null,
                        List.of(role.id())), "127.0.0.1", "JUnit"));
        return staff.id();
    }

    private UUID customId() {
        return controller.list(null).data().stream().filter(t -> t.name().equals("Custom"))
                .map(DeductionTypeResponse::id).findFirst().orElseThrow();
    }

    private static DeductionTypeRequest request(String name, Boolean needsApproval) {
        return new DeductionTypeRequest(name, null, needsApproval);
    }

    // ================================================================================================ reads

    @Test
    void list_withoutAnyOfTheThreePermissions_isRejected() {
        UUID other = createStaffWithPermissions("payroll.setup_view", "deduction.approve");

        actingAs(other, () -> assertThatThrownBy(() -> controller.list(null)).isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void list_isAllowedForManagers_andForTheDeductionScreens() {
        for (String code : List.of("payroll.deduction_type_manage", "deduction.view", "deduction.create")) {
            UUID actor = createStaffWithPermissions(code);
            assertThatCode(() -> actingAs(actor, () -> controller.list(ActiveStatus.ACTIVE)))
                    .as(code).doesNotThrowAnyException();
        }
    }

    // ================================================================================================ writes

    @Test
    void writes_withoutManage_areRejected_evenForDeductionStaff() {
        UUID deductionStaff = createStaffWithPermissions("deduction.view", "deduction.create", "deduction.approve");

        actingAs(deductionStaff, () -> {
            assertThatThrownBy(() -> controller.create(request("Uniform " + unique(), true)))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.update(UUID.randomUUID(), request("X", true)))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.changeStatus(UUID.randomUUID(), new UpdateActiveStatusRequest(ActiveStatus.INACTIVE)))
                    .isInstanceOf(AccessDeniedException.class);
        });
    }

    @Test
    void manager_mayAddWithApproval_butNotWithout_norSwitchApprovalOff() {
        UUID manager = createStaffWithPermissions("payroll.deduction_type_manage");

        rolledBack(manager, () -> {
            assertThat(controller.create(request("Uniform " + unique(), true)).data().deductionType().needsApproval()).isTrue();
            assertThatThrownBy(() -> controller.create(request("Canteen " + unique(), false)))
                    .isInstanceOf(AccessDeniedException.class);
            UUID custom = customId();
            assertThatThrownBy(() -> controller.update(custom, new DeductionTypeRequest("Custom", "Other deduction", false)))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.changeStatus(UUID.randomUUID(), new UpdateActiveStatusRequest(ActiveStatus.INACTIVE)))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> controller.create(request(" ", true))).isInstanceOf(BusinessRuleException.class);
        });
    }

    @Test
    void superAdmin_mayAddWithoutApproval_andSwitchApprovalOff() {
        UUID superAdmin = createSuperAdmin();

        rolledBack(superAdmin, () -> {
            assertThat(controller.create(request("Canteen " + unique(), false)).data().deductionType().needsApproval()).isFalse();
            assertThat(controller.update(customId(), new DeductionTypeRequest("Custom", "Other deduction", false))
                    .data().deductionType().needsApproval()).isFalse();
        });
    }
}
