package in.anytimework.atwbackend.vacancy;

import in.anytimework.atwbackend.company.api.admin.AdminCompanyController;
import in.anytimework.atwbackend.company.api.admin.dto.CompanyAddressRequest;
import in.anytimework.atwbackend.company.api.admin.dto.CompanyResponse;
import in.anytimework.atwbackend.company.api.admin.dto.CreateCompanyRequest;
import in.anytimework.atwbackend.company.api.admin.dto.UpdateCompanyStatusRequest;
import in.anytimework.atwbackend.company.domain.CompanyAddressType;
import in.anytimework.atwbackend.company.domain.CompanyStatus;
import in.anytimework.atwbackend.document.FileStorageTestConfig;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.kyc.application.WorkerIntakeService;
import in.anytimework.atwbackend.kyc.application.dto.AadhaarOtpChallengeDto;
import in.anytimework.atwbackend.kyc.application.dto.AadhaarVerificationResultDto;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateDesignationRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateIndustryRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateMinimumWageRateRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateSkillCategoryRequest;
import in.anytimework.atwbackend.masterdata.application.DesignationService;
import in.anytimework.atwbackend.masterdata.application.IndustryService;
import in.anytimework.atwbackend.masterdata.application.MinimumWageRateService;
import in.anytimework.atwbackend.masterdata.application.SkillCategoryService;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.vacancy.api.admin.AdminVacancyApplicationController;
import in.anytimework.atwbackend.vacancy.api.admin.AdminVacancyController;
import in.anytimework.atwbackend.vacancy.api.admin.dto.CreateVacancyRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.DirectAssignWorkerRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.RemoveWorkerRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyApplicationResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyResponse;
import in.anytimework.atwbackend.vacancy.application.UpdateVacancyCommand;
import in.anytimework.atwbackend.vacancy.application.VacancyService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndingService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.domain.ApplicationSource;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.WorkerRemovalReason;
import in.anytimework.atwbackend.worker.api.admin.dto.CreateWorkerRequest;
import in.anytimework.atwbackend.worker.api.admin.dto.WorkerResponse;
import in.anytimework.atwbackend.worker.application.WorkerService;
import in.anytimework.atwbackend.worker.domain.Gender;
import in.anytimework.atwbackend.worker.domain.WorkerStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * End-to-end coverage for {@link AdminVacancyApplicationController} (direct-assign / remove-worker /
 * list-applications) against the real local Postgres - mirrors {@code AdminVacancyControllerIntegrationTest}'s
 * style, calling the real, Spring-proxied controller beans (not raw HTTP) under a super-admin
 * {@code SecurityContext} set up once per test in {@code @BeforeEach} (the super-admin bypass and every
 * {@code vacancy_application.*} permission gate are proven separately, once, by
 * {@code AdminVacancyApplicationAuthorizationIntegrationTest} - this class exercises the actual business
 * behavior).
 *
 * <p>An ACTIVE worker fixture goes through the REAL Aadhaar e-KYC stub + async auto-activation path
 * ({@code WorkerKycVerificationFlowIntegrationTest}'s own established recipe), not a shortcut - this is
 * what makes {@link #directAssign_workerNotActive_isRejected} a meaningful negative case and the happy
 * paths a genuine, representative round trip rather than a hand-wired fixture.</p>
 *
 * <p>Payroll redesign step 1f: the same fixtures also drive one round trip of the payroll "settled" marker on a
 * real row (the sweep's work list query, {@code markPayrollSettled} under the vacancy lock, and the reopen when
 * the end date moves later), since those queries only show they are right against Postgres.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(FileStorageTestConfig.class)
class AdminVacancyApplicationControllerIntegrationTest {

    private static final String FIXED_DEV_OTP = "123456";

    @Autowired
    private AdminVacancyApplicationController applicationController;
    @Autowired
    private AdminVacancyController vacancyController;
    @Autowired
    private AdminCompanyController companyController;
    @Autowired
    private IndustryService industryService;
    @Autowired
    private DesignationService designationService;
    @Autowired
    private SkillCategoryService skillCategoryService;
    @Autowired
    private MinimumWageRateService minimumWageRateService;
    @Autowired
    private GeographyLookupService geography;
    @Autowired
    private WorkerService workerService;
    @Autowired
    private WorkerIntakeService intakeService;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private VacancyService vacancyService;
    @Autowired
    private VacancyAssignmentLookupService assignmentLookup;
    @Autowired
    private VacancyAssignmentEndingService assignmentEnding;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String uniqueMobile() {
        return "9" + String.valueOf(System.nanoTime()).substring(0, 9);
    }

    private static String uniqueAadhaar() {
        return String.valueOf(100000000000L + Math.abs(UUID.randomUUID().getMostSignificantBits() % 899999999999L));
    }

    /** A fresh value per call - {@code WorkerIntakeService}'s per-IP send rate limit is backed by real Redis. */
    private static String uniqueClientIp() {
        return UUID.randomUUID().toString();
    }

    @BeforeEach
    void actAsSuperAdmin() {
        AdminUser superAdmin = adminUsers.save(new AdminUser("vacapp-actor-" + unique(),
                "vacapp-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Vacancy Application Test Actor", null, true, false));
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .claim("sub", superAdmin.getId().toString())
                .claim("super_admin", true)
                .claim("authorities", List.of("SUPER_ADMIN"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        Authentication authentication = jwtAuthenticationConverter.convert(jwt);
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    // ---- fixture helpers (vacancy side - mirrors AdminVacancyControllerIntegrationTest's own helpers) ----

    private record StateCity(UUID stateId, String stateName, UUID cityId, String cityName) {
    }

    private List<StateCity> seededStateCitiesWithCities(int count) {
        List<StateCity> result = new ArrayList<>();
        for (var state : geography.listStates()) {
            var cities = geography.listCities(state.id());
            if (!cities.isEmpty()) {
                result.add(new StateCity(state.id(), state.name(), cities.get(0).id(), cities.get(0).name()));
                if (result.size() == count) {
                    return result;
                }
            }
        }
        throw new IllegalStateException("Need " + count + " seeded states with at least one city each for this test");
    }

    private UUID createIndustry() {
        return industryService.create(new CreateIndustryRequest("VacApp Test Industry " + unique())).id();
    }

    private UUID createDesignation(UUID skillCategoryId) {
        UUID industryId = createIndustry();
        return designationService.create(new CreateDesignationRequest("VacApp Test Designation " + unique(),
                Set.of(industryId), industryId, skillCategoryId)).id();
    }

    private UUID createSkillCategory() {
        return skillCategoryService.create(new CreateSkillCategoryRequest("VacApp Test Category " + unique())).id();
    }

    private void createMinimumWageRate(UUID stateId, UUID skillCategoryId, BigDecimal minDailyRate) {
        minimumWageRateService.create(new CreateMinimumWageRateRequest(stateId, skillCategoryId, minDailyRate, LocalDate.of(2020, 1, 1)));
    }

    private record CompanyFixture(UUID companyId, UUID addressId, UUID stateId) {
    }

    private CompanyFixture createActiveCompanyWithAddress() {
        StateCity stateCity = seededStateCitiesWithCities(1).get(0);
        CompanyAddressRequest address = new CompanyAddressRequest(CompanyAddressType.REGISTERED_OFFICE, true,
                "1 VacApp Street", null, stateCity.stateId(), stateCity.cityId(), "302001");
        CreateCompanyRequest request = new CreateCompanyRequest("VacApp Test Co " + unique(), createIndustry(), null,
                null, List.of(address), "Owner " + unique(), "owner-" + unique() + "@example.com", null);
        CompanyResponse created = companyController.create(request).data();
        companyController.updateStatus(created.id(), new UpdateCompanyStatusRequest(CompanyStatus.ACTIVE, null));
        return new CompanyFixture(created.id(), created.addresses().get(0).id(), stateCity.stateId());
    }

    /** A fresh (company, designation, minimum-wage-rate) triple and a published DAILY vacancy above every floor. */
    private record PublishedVacancyFixture(VacancyResponse vacancy, UUID designationId) {
    }

    private PublishedVacancyFixture createAndPublishVacancy(int headcountRequired) {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID skillCategoryId = createSkillCategory();
        UUID designationId = createDesignation(skillCategoryId);
        createMinimumWageRate(company.stateId(), skillCategoryId, new BigDecimal("650.00"));
        LocalDate startDate = LocalDate.now().plusDays(7);
        // payRate comfortably clears the minimum wage after payroll carves the Benefits out of it (step 1e
        // engine check): 9 paid hours at 650.00 per 8 h = 81.25/h; 800.00 would leave about 80.50/h.
        CreateVacancyRequest createRequest = new CreateVacancyRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, headcountRequired, new BigDecimal("1200.00"), startDate, startDate.plusMonths(6),
                LocalTime.of(9, 0), LocalTime.of(18, 0), 30, true, true, Set.of(DayOfWeek.SUNDAY), false,
                null, List.of(), false, null, null, false, true, null);
        VacancyResponse draft = vacancyController.create(createRequest).data();
        VacancyResponse published = vacancyController.publish(draft.id()).data();
        return new PublishedVacancyFixture(published, designationId);
    }

    private VacancyResponse createDraftVacancy() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID designationId = createDesignation(null);
        LocalDate startDate = LocalDate.now().plusDays(7);
        CreateVacancyRequest createRequest = new CreateVacancyRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, 5, new BigDecimal("700.00"), startDate, startDate.plusMonths(6),
                LocalTime.of(9, 0), LocalTime.of(18, 0), 30, true, true, Set.of(DayOfWeek.SUNDAY), false,
                null, List.of(), false, null, null, false, true, null);
        return vacancyController.create(createRequest).data();
    }

    // ---- fixture helpers (worker side) -------------------------------------------------------------

    /** A worker REGISTERED via the real Aadhaar e-KYC stub path, auto-activated to ACTIVE asynchronously - see this class's own Javadoc. */
    private WorkerResponse createActiveWorker(UUID designationId) {
        AadhaarOtpChallengeDto challenge = intakeService.sendAadhaarOtp(uniqueAadhaar(), true, uniqueClientIp());
        AadhaarVerificationResultDto result = intakeService.verifyAadhaarOtp(challenge.verificationId(), FIXED_DEV_OTP);
        WorkerResponse worker = workerService.create(new CreateWorkerRequest("VacApp", null, "Worker " + unique(), null,
                Gender.MALE, null, uniqueMobile(), null, null, null, Set.of(designationId), designationId, Set.of(),
                result.verificationId()));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(workerService.get(worker.id()).status()).isEqualTo(WorkerStatus.ACTIVE));
        return workerService.get(worker.id());
    }

    /** A plain manual-entry worker - no KYC, stays REGISTERED (never ACTIVE). */
    private WorkerResponse createRegisteredWorker(UUID designationId) {
        return workerService.create(new CreateWorkerRequest("VacApp", null, "Worker " + unique(), null, Gender.MALE, null,
                uniqueMobile(), null, null, null, Set.of(designationId), designationId, Set.of()));
    }

    // =================================================================================================
    // directAssign
    // =================================================================================================

    @Test
    void directAssign_happyPath_assignsWorkerIncrementsHeadcountAndMarksFirstApplicant() {
        PublishedVacancyFixture fixture = createAndPublishVacancy(5);
        WorkerResponse worker = createActiveWorker(fixture.designationId());

        VacancyApplicationResponse response = applicationController
                .directAssign(fixture.vacancy().id(), new DirectAssignWorkerRequest(worker.id())).data();

        assertThat(response.worker().id()).isEqualTo(worker.id());
        assertThat(response.status()).isEqualTo(VacancyApplicationStatus.ACCEPTED);
        assertThat(response.source()).isEqualTo(ApplicationSource.ADMIN_ASSIGNED);
        assertThat(response.assignedBy()).isNotNull();
        assertThat(response.respondedAt()).isNotNull();
        assertThat(response.assignmentEndedAt()).isNull();

        VacancyResponse reloaded = vacancyController.get(fixture.vacancy().id()).data();
        assertThat(reloaded.headcountFilled()).isEqualTo(1);
        assertThat(reloaded.firstApplicantAt()).isNotNull();
    }

    @Test
    void directAssign_vacancyNotPublished_isRejected() {
        VacancyResponse draft = createDraftVacancy();
        WorkerResponse worker = createRegisteredWorker(draft.designation().id());

        assertThatThrownBy(() -> applicationController.directAssign(draft.id(), new DirectAssignWorkerRequest(worker.id())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("PUBLISHED");
    }

    @Test
    void directAssign_noOpenSlots_isRejected() {
        PublishedVacancyFixture fixture = createAndPublishVacancy(1);
        WorkerResponse worker1 = createActiveWorker(fixture.designationId());
        WorkerResponse worker2 = createActiveWorker(fixture.designationId());
        applicationController.directAssign(fixture.vacancy().id(), new DirectAssignWorkerRequest(worker1.id()));

        assertThatThrownBy(() -> applicationController.directAssign(fixture.vacancy().id(), new DirectAssignWorkerRequest(worker2.id())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no open slots");
    }

    @Test
    void directAssign_workerNotActive_isRejected() {
        PublishedVacancyFixture fixture = createAndPublishVacancy(5);
        WorkerResponse worker = createRegisteredWorker(fixture.designationId());

        assertThatThrownBy(() -> applicationController.directAssign(fixture.vacancy().id(), new DirectAssignWorkerRequest(worker.id())))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void directAssign_workerAlreadyActivelyAssigned_isRejected() {
        PublishedVacancyFixture fixture = createAndPublishVacancy(5);
        WorkerResponse worker = createActiveWorker(fixture.designationId());
        applicationController.directAssign(fixture.vacancy().id(), new DirectAssignWorkerRequest(worker.id()));

        assertThatThrownBy(() -> applicationController.directAssign(fixture.vacancy().id(), new DirectAssignWorkerRequest(worker.id())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already actively assigned");
    }

    @Test
    void directAssign_unknownVacancy_isRejected() {
        WorkerResponse worker = createRegisteredWorker(createDesignation(null));

        assertThatThrownBy(() -> applicationController.directAssign(UUID.randomUUID(), new DirectAssignWorkerRequest(worker.id())))
                .isInstanceOf(in.anytimework.atwbackend.shared.exception.ResourceNotFoundException.class);
    }

    // =================================================================================================
    // removeWorker
    // =================================================================================================

    @Test
    void removeWorker_happyPath_decrementsHeadcountAndRecordsCompanyRemoval() {
        PublishedVacancyFixture fixture = createAndPublishVacancy(5);
        WorkerResponse worker = createActiveWorker(fixture.designationId());
        applicationController.directAssign(fixture.vacancy().id(), new DirectAssignWorkerRequest(worker.id()));

        VacancyApplicationResponse response = applicationController.removeWorker(fixture.vacancy().id(),
                new RemoveWorkerRequest(worker.id(), WorkerRemovalReason.PERFORMANCE, 4, false)).data();

        assertThat(response.assignmentEndedReason()).isEqualTo(AssignmentEndedReason.COMPANY_REMOVAL);
        assertThat(response.removalReason()).isEqualTo(WorkerRemovalReason.PERFORMANCE);
        assertThat(response.exitRating()).isEqualTo(4);
        assertThat(response.companyCaused()).isFalse();
        assertThat(response.assignmentEndedAt()).isNotNull();
        assertThat(response.assignmentEndedBy()).isNotNull();
        assertThat(response.status()).isEqualTo(VacancyApplicationStatus.ACCEPTED); // never changes away

        VacancyResponse reloaded = vacancyController.get(fixture.vacancy().id()).data();
        assertThat(reloaded.headcountFilled()).isZero();
    }

    @Test
    void removeWorker_companyCaused_allowsNullReasonAndRating() {
        PublishedVacancyFixture fixture = createAndPublishVacancy(5);
        WorkerResponse worker = createActiveWorker(fixture.designationId());
        applicationController.directAssign(fixture.vacancy().id(), new DirectAssignWorkerRequest(worker.id()));

        VacancyApplicationResponse response = applicationController.removeWorker(fixture.vacancy().id(),
                new RemoveWorkerRequest(worker.id(), null, null, true)).data();

        assertThat(response.removalReason()).isNull();
        assertThat(response.exitRating()).isNull();
        assertThat(response.companyCaused()).isTrue();
    }

    @Test
    void removeWorker_notCompanyCausedMissingRemovalReason_isRejected() {
        PublishedVacancyFixture fixture = createAndPublishVacancy(5);
        WorkerResponse worker = createActiveWorker(fixture.designationId());
        applicationController.directAssign(fixture.vacancy().id(), new DirectAssignWorkerRequest(worker.id()));

        assertThatThrownBy(() -> applicationController.removeWorker(fixture.vacancy().id(),
                new RemoveWorkerRequest(worker.id(), null, 4, false)))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("removalReason");
    }

    @Test
    void removeWorker_notCompanyCausedMissingExitRating_isRejected() {
        PublishedVacancyFixture fixture = createAndPublishVacancy(5);
        WorkerResponse worker = createActiveWorker(fixture.designationId());
        applicationController.directAssign(fixture.vacancy().id(), new DirectAssignWorkerRequest(worker.id()));

        assertThatThrownBy(() -> applicationController.removeWorker(fixture.vacancy().id(),
                new RemoveWorkerRequest(worker.id(), WorkerRemovalReason.OTHER, null, false)))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("exitRating");
    }

    @Test
    void removeWorker_noCurrentlyActiveAssignment_isRejected() {
        PublishedVacancyFixture fixture = createAndPublishVacancy(5);
        WorkerResponse worker = createActiveWorker(fixture.designationId()); // never assigned

        assertThatThrownBy(() -> applicationController.removeWorker(fixture.vacancy().id(),
                new RemoveWorkerRequest(worker.id(), WorkerRemovalReason.OTHER, 3, false)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no currently-active assignment");
    }

    /**
     * Directly validates this round's own migration-level judgment call: the V45 partial unique index
     * (originally "at most one ACCEPTED ever" per (vacancy, worker)) was corrected by
     * {@code V52__vacancy_application_assignment.sql} to "at most one CURRENTLY ACTIVE ACCEPTED" - a
     * worker whose assignment ended must be re-assignable to the SAME vacancy afterward (e.g. an
     * auto-refilled slot) without hitting a raw database constraint violation.
     */
    @Test
    void directAssign_afterAPriorRemovalOfTheSameWorker_canReassignWithoutConstraintViolation() {
        PublishedVacancyFixture fixture = createAndPublishVacancy(5);
        WorkerResponse worker = createActiveWorker(fixture.designationId());
        applicationController.directAssign(fixture.vacancy().id(), new DirectAssignWorkerRequest(worker.id()));
        applicationController.removeWorker(fixture.vacancy().id(),
                new RemoveWorkerRequest(worker.id(), WorkerRemovalReason.ROLE_ENDED, 5, false));

        VacancyApplicationResponse reassigned = applicationController
                .directAssign(fixture.vacancy().id(), new DirectAssignWorkerRequest(worker.id())).data();

        assertThat(reassigned.status()).isEqualTo(VacancyApplicationStatus.ACCEPTED);
        assertThat(reassigned.assignmentEndedAt()).isNull();
        VacancyResponse reloaded = vacancyController.get(fixture.vacancy().id()).data();
        assertThat(reloaded.headcountFilled()).isEqualTo(1);

        PageResponse<VacancyApplicationResponse> page = applicationController
                .listApplications(fixture.vacancy().id(), PageRequest.of(0, 20)).data();
        long activeRowsForWorker = page.content().stream()
                .filter(a -> a.worker().id().equals(worker.id()) && a.assignmentEndedAt() == null)
                .count();
        assertThat(activeRowsForWorker).isEqualTo(1);
        assertThat(page.content()).hasSizeGreaterThanOrEqualTo(2); // the ended row plus the fresh active one
    }

    // =================================================================================================
    // listApplications
    // =================================================================================================

    @Test
    void listApplications_afterDirectAssign_includesTheAssignment() {
        PublishedVacancyFixture fixture = createAndPublishVacancy(5);
        WorkerResponse worker = createActiveWorker(fixture.designationId());
        applicationController.directAssign(fixture.vacancy().id(), new DirectAssignWorkerRequest(worker.id()));

        PageResponse<VacancyApplicationResponse> page = applicationController
                .listApplications(fixture.vacancy().id(), PageRequest.of(0, 20)).data();

        assertThat(page.content()).anySatisfy(a -> {
            assertThat(a.worker().id()).isEqualTo(worker.id());
            assertThat(a.worker().name()).isNotBlank();
            assertThat(a.status()).isEqualTo(VacancyApplicationStatus.ACCEPTED);
        });
    }

    @Test
    void listApplications_unknownVacancy_isRejected() {
        assertThatThrownBy(() -> applicationController.listApplications(UUID.randomUUID(), PageRequest.of(0, 20)))
                .isInstanceOf(in.anytimework.atwbackend.shared.exception.ResourceNotFoundException.class);
    }

    // =================================================================================================
    // payroll settled marker (payroll redesign step 1f) - the real queries and the vacancy-lock path on Postgres
    // =================================================================================================

    /** An update command carrying {@code current}'s own values (a no-op update) except {@code endDate}. */
    private static UpdateVacancyCommand sameTermsWithEndDate(VacancyResponse current, LocalDate endDate) {
        return new UpdateVacancyCommand(current.designation().id(), current.companyAddressId(), current.vacancyType(),
                current.shiftStartTime(), current.shiftEndTime(), current.lunchDurationMinutes(), current.lunchPaid(),
                current.foodProvided(), current.weekOffDays().stream().map(DayOfWeek::name).toList(),
                current.overtimeAllowed(), current.payoutFrequency(),
                current.payValues().stream()
                        .map(p -> new VacancyPayValue(p.componentId(), p.value(), p.startsAfterHours())).toList(),
                current.transportSafetyConfirmed(), current.startDate(), current.trialPeriodDays(),
                current.trialPeriodHours(), current.trialPeriodPaid(), current.autoRefillEnabled(), current.minimumRating(),
                current.payRate(), current.headcountRequired(), endDate);
    }

    private Timestamp payrollSettledAt(UUID vacancyApplicationId) {
        return jdbc.queryForObject("SELECT payroll_settled_at FROM vacancy_application WHERE id = ?", Timestamp.class,
                vacancyApplicationId);
    }

    private long rowVersion(UUID vacancyApplicationId) {
        return jdbc.queryForObject("SELECT version FROM vacancy_application WHERE id = ?", Long.class, vacancyApplicationId);
    }

    @Test
    void payrollSettled_onlyAFinishedAssignmentIsSettled_andMovingTheEndDateLaterReopensIt() {
        PublishedVacancyFixture fixture = createAndPublishVacancy(5);
        UUID vacancyId = fixture.vacancy().id();
        WorkerResponse worker = createActiveWorker(fixture.designationId());
        UUID applicationId = applicationController
                .directAssign(vacancyId, new DirectAssignWorkerRequest(worker.id())).data().id();

        // Running (its vacancy ends months from now, not ended): on the sweep's work list, and settling is refused.
        assertThat(assignmentLookup.findAssignmentIdsToSweep()).contains(applicationId);
        LocalDate runningEndDate = vacancyController.get(vacancyId).data().endDate();
        assertThatThrownBy(() -> assignmentEnding.markPayrollSettled(applicationId, runningEndDate))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not finished");
        assertThat(payrollSettledAt(applicationId)).isNull();

        // Back-date the vacancy: its end date has passed, so the assignment is finished for payroll without being ended.
        LocalDate today = LocalDate.now(clock);
        jdbc.update("UPDATE vacancy SET start_date = ?, end_date = ? WHERE id = ?",
                today.minusDays(40), today.minusDays(10), vacancyId);

        // A sweep that walked to an older end date settles nothing: the end date changed since it read it.
        assertThat(assignmentEnding.markPayrollSettled(applicationId, runningEndDate)).isFalse();
        assertThat(payrollSettledAt(applicationId)).isNull();

        assertThat(assignmentEnding.markPayrollSettled(applicationId, today.minusDays(10))).isTrue();
        Timestamp settledAt = payrollSettledAt(applicationId);
        assertThat(settledAt).isNotNull();
        assertThat(assignmentLookup.findAssignmentIdsToSweep()).doesNotContain(applicationId);

        assignmentEnding.markPayrollSettled(applicationId, today.minusDays(10)); // a repeat call changes nothing
        assertThat(payrollSettledAt(applicationId)).isEqualTo(settledAt);

        // Moving the end date later (here to another past date) reopens it, in one UPDATE that bumps the row version.
        long versionBefore = rowVersion(applicationId);
        vacancyService.update(vacancyId, sameTermsWithEndDate(vacancyController.get(vacancyId).data(), today.minusDays(3)));

        assertThat(payrollSettledAt(applicationId)).isNull();
        assertThat(rowVersion(applicationId)).isEqualTo(versionBefore + 1);
        assertThat(assignmentLookup.findAssignmentIdsToSweep()).contains(applicationId);

        // The sweep settles it again once the added days are credited (this also leaves no unsettled row behind).
        assignmentEnding.markPayrollSettled(applicationId, today.minusDays(3));
        assertThat(payrollSettledAt(applicationId)).isNotNull();
        assertThat(assignmentLookup.findAssignmentIdsToSweep()).doesNotContain(applicationId);
    }
}
