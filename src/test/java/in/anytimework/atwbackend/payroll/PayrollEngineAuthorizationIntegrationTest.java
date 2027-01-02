package in.anytimework.atwbackend.payroll;

import in.anytimework.atwbackend.attendance.jobs.api.admin.AdminPayrollSweepController;
import in.anytimework.atwbackend.identity.api.role.dto.AdminRoleResponse;
import in.anytimework.atwbackend.identity.api.role.dto.CreateAdminRoleRequest;
import in.anytimework.atwbackend.identity.api.staff.dto.AdminStaffResponse;
import in.anytimework.atwbackend.identity.api.staff.dto.CreateAdminStaffRequest;
import in.anytimework.atwbackend.identity.application.AdminRoleService;
import in.anytimework.atwbackend.identity.application.AdminStaffService;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.api.admin.AdminPayrollAnomalyController;
import in.anytimework.atwbackend.payroll.api.admin.AdminPayrollMonthCloseController;
import in.anytimework.atwbackend.payroll.api.admin.AdminPayrollReportController;
import in.anytimework.atwbackend.payroll.api.admin.dto.RecordChallanDetailsRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.ResolveAnomalyRequest;
import in.anytimework.atwbackend.payroll.application.lookup.CancellationAction;
import in.anytimework.atwbackend.payroll.cancellation.api.admin.AdminCancellationCompensationController;
import in.anytimework.atwbackend.payroll.cancellation.api.admin.dto.VoidCancellationChargeRequest;
import in.anytimework.atwbackend.payroll.credit.api.admin.AdminPayrollCreditController;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.vacancy.api.admin.AdminVacancyCancellationController;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyCancellationConfirmRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyCancellationPreviewRequest;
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
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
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
    private AdminCancellationCompensationController cancellationController;
    @Autowired
    private AdminVacancyCancellationController vacancyCancellationController;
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

    /**
     * Last month by the application's IST clock: a month that has ended, so a month close called with it can only fail
     * on what each test checks (the permission, or the unknown company), never on the "only an ended month can be
     * released or closed" rule (plan §18 AP-7).
     */
    private static YearMonth aMonth() {
        return YearMonth.now(ZoneId.of("Asia/Kolkata")).minusMonths(1);
    }

    // =================================================================================================
    // payroll.view_credits
    // =================================================================================================

    @Test
    void creditList_withoutViewCreditsPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(
                () -> creditController.list(null, null, null, null, null, null, null, null, null, null, null,
                        PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void creditList_withViewCreditsPermission_isAllowed_withEveryFilter() {
        UUID withPerm = createStaffWithPermissions("payroll.view_credits");

        // Random ids match nothing on the shared database: only the call's success is asserted, never a count.
        var response = actingAs(withPerm, () -> creditController.list(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), Set.of(CreditType.SALARY_DAY, CreditType.WEEK_OFF_WORK),
                Set.of(PayrollCreditStatus.HELD, PayrollCreditStatus.PENDING), true, LocalDate.of(2026, 10, 1),
                LocalDate.of(2026, 10, 31), YearMonth.of(2026, 10), true, false, PageRequest.of(0, 20)));

        assertThat(response.success()).isTrue();
        assertThat(response.data().content()).isEmpty();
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
    void earningCalendar_withoutViewReportsPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> reportController.earningCalendar(UUID.randomUUID(), aMonth()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void earningCalendar_withViewReportsPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("payroll.view_reports");

        // A worker with no credits has an empty calendar (no 404 here: the calendar never looks the worker up).
        var response = actingAs(withPerm, () -> reportController.earningCalendar(UUID.randomUUID(), aMonth()));

        assertThat(response.success()).isTrue();
        assertThat(response.data()).isEmpty();
    }

    @Test
    void salarySheet_withoutViewReportsPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> reportController.salarySheet(UUID.randomUUID(), aMonth()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void salarySheet_withViewReportsPermission_passesAuthorization() {
        UUID withPerm = createStaffWithPermissions("payroll.view_reports");

        // Unknown companyId -> the service's own ResourceNotFoundException, never AccessDeniedException.
        actingAs(withPerm, () -> assertThatThrownBy(() -> reportController.salarySheet(UUID.randomUUID(), aMonth()))
                .isInstanceOf(ResourceNotFoundException.class));
    }

    @Test
    void ecrEsicFile_withoutViewReportsPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> reportController.ecrEsicFile(UUID.randomUUID(), aMonth()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void ecrEsicFile_withViewReportsPermission_passesAuthorization() {
        UUID withPerm = createStaffWithPermissions("payroll.view_reports");

        actingAs(withPerm, () -> assertThatThrownBy(() -> reportController.ecrEsicFile(UUID.randomUUID(), aMonth()))
                .isInstanceOf(ResourceNotFoundException.class));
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

    /** Step 1i's month overview: the same permission as every month-close endpoint. */
    @Test
    void monthOverview_withoutCloseMonthPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(
                () -> monthCloseController.list(aMonth(), null, PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void monthOverview_withCloseMonthPermission_isAllowed() {
        UUID withPerm = createStaffWithPermissions("payroll.close_month");

        // A month no test uses has no credits, so the page is empty whatever else the shared database holds.
        var response = actingAs(withPerm, () -> monthCloseController.list(YearMonth.of(2099, 1),
                PayrollMonthCloseState.OPEN, PageRequest.of(0, 20)));

        assertThat(response.success()).isTrue();
        assertThat(response.data().content()).isEmpty();
    }

    @Test
    void releaseForAllCompanies_withoutCloseMonthPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        // A month that hasn't ended: were the check ever missing, nothing on the shared database would be released.
        actingAs(noPerms, () -> assertThatThrownBy(
                () -> monthCloseController.closeEarningsForAllCompanies(YearMonth.of(2099, 12)))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void releaseForAllCompanies_withCloseMonthPermission_passesAuthorization() {
        UUID withPerm = createStaffWithPermissions("payroll.close_month");

        // A month that hasn't ended -> the 422 business rule, never AccessDeniedException; and nothing is released on
        // the shared database.
        actingAs(withPerm, () -> assertThatThrownBy(
                () -> monthCloseController.closeEarningsForAllCompanies(YearMonth.of(2099, 12)))
                .isInstanceOf(BusinessRuleException.class));
    }

    @Test
    void closeFully_withoutCloseMonthPermission_isRejected() {
        UUID noPerms = createStaffWithPermissions();

        actingAs(noPerms, () -> assertThatThrownBy(() -> monthCloseController.closeFully(UUID.randomUUID(), aMonth()))
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void closeFully_withCloseMonthPermission_passesAuthorization() {
        UUID withPerm = createStaffWithPermissions("payroll.close_month");

        actingAs(withPerm, () -> assertThatThrownBy(() -> monthCloseController.closeFully(UUID.randomUUID(), aMonth()))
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
    void sweep_withRunSweepPermission_isAllowed_andReportsWhatTheRunDid() {
        UUID withPerm = createStaffWithPermissions("payroll.run_sweep");

        // No natural "business rejection" exists for a parameterless sweep - a clean run (possibly
        // processing zero assignments) is itself the proof authorization passed. The database is shared with
        // other tests, so only the response's shape is checked, never its counts.
        var response = actingAs(withPerm, sweepController::sweep);

        assertThat(response.success()).isTrue();
        assertThat(response.data()).isNotNull()
                .hasFieldOrProperty("absencesRecorded")
                .hasFieldOrProperty("assignmentsVisited")
                .hasFieldOrProperty("daysProcessed")
                .hasFieldOrProperty("creditsCreated")
                .hasFieldOrProperty("assignmentsSettled")
                .hasFieldOrProperty("problemCount")
                .hasFieldOrProperty("problems")
                .hasFieldOrProperty("waitingCount")
                .hasFieldOrProperty("waiting");
    }

    // =================================================================================================
    // Cancellation Compensation (step 2h): payroll.view_reports to read, a Super Admin to void, vacancy.cancel to act
    // =================================================================================================

    @Test
    void cancellationCompensations_needViewReports_toRead() {
        UUID noPerms = createStaffWithPermissions();
        UUID withPerm = createStaffWithPermissions("payroll.view_reports");

        actingAs(noPerms, () -> assertThatThrownBy(() -> cancellationController.list(null, null, null,
                PageRequest.of(0, 20))).isInstanceOf(AccessDeniedException.class));
        actingAs(noPerms, () -> assertThatThrownBy(() -> cancellationController.awaitingByCompany())
                .isInstanceOf(AccessDeniedException.class));
        assertThat(actingAs(withPerm, () -> cancellationController.list(UUID.randomUUID(), null, null,
                PageRequest.of(0, 20))).data().content()).isEmpty();
        actingAs(withPerm, () -> assertThatThrownBy(() -> cancellationController.get(UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class));
    }

    @Test
    void voidingACancellationCompensation_isSuperAdminOnly() {
        UUID withPerm = createStaffWithPermissions("payroll.view_reports", "vacancy.cancel");
        UUID superAdmin = createSuperAdminActor();
        VoidCancellationChargeRequest request = new VoidCancellationChargeRequest("Wrong vacancy");

        actingAs(withPerm, () -> assertThatThrownBy(() -> cancellationController.voidCharge(UUID.randomUUID(),
                request)).isInstanceOf(AccessDeniedException.class));
        actingAs(superAdmin, () -> assertThatThrownBy(() -> cancellationController.voidCharge(UUID.randomUUID(),
                request)).isInstanceOf(ResourceNotFoundException.class));
    }

    @Test
    void cancellingOrShorteningAVacancy_needsVacancyCancel() {
        UUID noPerms = createStaffWithPermissions("payroll.view_reports");
        UUID withPerm = createStaffWithPermissions("vacancy.cancel");
        VacancyCancellationPreviewRequest preview = new VacancyCancellationPreviewRequest(CancellationAction.CANCEL,
                null);
        VacancyCancellationConfirmRequest confirm = new VacancyCancellationConfirmRequest(CancellationAction.CANCEL,
                null, "f", "Ravi, HR, phoned", UUID.randomUUID());

        actingAs(noPerms, () -> assertThatThrownBy(() -> vacancyCancellationController.preview(UUID.randomUUID(),
                preview)).isInstanceOf(AccessDeniedException.class));
        actingAs(noPerms, () -> assertThatThrownBy(() -> vacancyCancellationController.confirm(UUID.randomUUID(),
                confirm)).isInstanceOf(AccessDeniedException.class));
        actingAs(withPerm, () -> assertThatThrownBy(() -> vacancyCancellationController.preview(UUID.randomUUID(),
                preview)).isInstanceOf(ResourceNotFoundException.class));
        actingAs(withPerm, () -> assertThatThrownBy(() -> vacancyCancellationController.confirm(UUID.randomUUID(),
                confirm)).isInstanceOf(ResourceNotFoundException.class));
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
                // Expected business rejection for an unknown company - proves authorization passed, not denied.
            }
            monthCloseController.list(YearMonth.of(2099, 1), null, PageRequest.of(0, 20));
            try {
                anomalyController.resolve(UUID.randomUUID(), new ResolveAnomalyRequest(null));
            } catch (ResourceNotFoundException expected) {
                // Expected business rejection for an unknown id - proves authorization passed, not denied.
            }
            sweepController.sweep();
        })).doesNotThrowAnyException();
    }
}
