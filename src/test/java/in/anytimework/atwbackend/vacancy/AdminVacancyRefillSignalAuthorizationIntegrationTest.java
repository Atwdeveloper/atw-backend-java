package in.anytimework.atwbackend.vacancy;

import in.anytimework.atwbackend.document.FileStorageTestConfig;
import in.anytimework.atwbackend.identity.api.role.dto.AdminRoleResponse;
import in.anytimework.atwbackend.identity.api.role.dto.CreateAdminRoleRequest;
import in.anytimework.atwbackend.identity.api.staff.dto.AdminStaffResponse;
import in.anytimework.atwbackend.identity.api.staff.dto.CreateAdminStaffRequest;
import in.anytimework.atwbackend.identity.application.AdminRoleService;
import in.anytimework.atwbackend.identity.application.AdminStaffService;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.vacancy.api.admin.AdminVacancyRefillSignalController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves {@link AdminVacancyRefillSignalController#listOpen} genuinely rejects a caller lacking
 * {@code vacancy_refill.view} and genuinely allows one who holds it - same shape and approach as
 * {@code AdminVacancyApplicationAuthorizationIntegrationTest}/{@code AdminAttendanceAuthorizationIntegrationTest}
 * (the real, Spring-proxied controller bean, under a simulated {@code SecurityContext};
 * {@code @PreAuthorize}'s method-security interceptor runs before the target method body, so a denial case
 * never actually touches the database). No vacancy/signal fixture is needed - the endpoint's own
 * authorization gate is what this test proves, not its query result (an empty page is a perfectly valid,
 * fully-exercised success response).
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(FileStorageTestConfig.class)
class AdminVacancyRefillSignalAuthorizationIntegrationTest {

    @Autowired
    private AdminVacancyRefillSignalController controller;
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

    /** Copied from {@code AdminVacancyApplicationAuthorizationIntegrationTest.actingAs} - see that class's own Javadoc. */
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

    private UUID createSuperAdminActor() {
        AdminUser superAdmin = adminUsers.save(new AdminUser("refill-authz-actor-" + unique(),
                "refill-authz-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false));
        return superAdmin.getId();
    }

    private UUID createStaffWithPermissions(String... codes) {
        UUID setupActor = createSuperAdminActor();
        AdminRoleResponse role = actingAs(setupActor, () -> roleService.create(
                new CreateAdminRoleRequest("Vacancy Refill Authz Test " + unique(), null, List.of(codes)), "127.0.0.1", "JUnit"));
        AdminStaffResponse staff = actingAs(setupActor, () -> staffService.create(
                new CreateAdminStaffRequest(null, "refill-authz-staff-" + unique() + "@example.com", "Authz Actor", null,
                        List.of(role.id())), "127.0.0.1", "JUnit"));
        return staff.id();
    }

    @Test
    void listOpen_withoutViewPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        assertThatThrownBy(() -> actingAs(noPerms, () -> controller.listOpen(null, PageRequest.of(0, 20))))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void listOpen_withViewPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("vacancy_refill.view");

        assertThatCode(() -> actingAs(withPerm, () -> controller.listOpen(null, PageRequest.of(0, 20))))
                .doesNotThrowAnyException();
    }

    @Test
    void listOpen_companyFilterWithViewPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("vacancy_refill.view");
        UUID someCompanyId = UUID.randomUUID();

        assertThatCode(() -> actingAs(withPerm, () -> controller.listOpen(someCompanyId, PageRequest.of(0, 20))))
                .doesNotThrowAnyException();
    }

    @Test
    void superAdmin_bypassesPermissionCheck() {
        UUID superAdmin = createSuperAdminActor();

        assertThatCode(() -> actingAs(superAdmin, () -> controller.listOpen(null, PageRequest.of(0, 20))))
                .doesNotThrowAnyException();
    }
}
