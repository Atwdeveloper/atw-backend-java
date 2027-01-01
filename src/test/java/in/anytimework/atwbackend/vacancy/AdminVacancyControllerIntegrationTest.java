package in.anytimework.atwbackend.vacancy;

import in.anytimework.atwbackend.company.api.admin.AdminCompanyController;
import in.anytimework.atwbackend.company.api.admin.dto.CompanyAddressRequest;
import in.anytimework.atwbackend.company.api.admin.dto.CompanyResponse;
import in.anytimework.atwbackend.company.api.admin.dto.CreateCompanyRequest;
import in.anytimework.atwbackend.company.api.admin.dto.UpdateCompanyStatusRequest;
import in.anytimework.atwbackend.company.domain.CompanyAddressType;
import in.anytimework.atwbackend.company.domain.CompanyStatus;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.masterdata.api.admin.AdminDesignationController;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateDesignationRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateIndustryRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateSkillCategoryRequest;
import in.anytimework.atwbackend.masterdata.application.DesignationService;
import in.anytimework.atwbackend.masterdata.application.IndustryService;
import in.anytimework.atwbackend.masterdata.application.SkillCategoryService;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRate;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRateRepository;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayFacts;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayTermsService;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.AdminVacancyPayTermsController;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.VacancyCostPreviewRequest;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayOptionsView;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayTermsView;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeKind;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.statutory.domain.DesignationStatutorySetting;
import in.anytimework.atwbackend.payroll.statutory.domain.DesignationStatutorySettingRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryRepository;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.vacancy.api.admin.AdminVacancyController;
import in.anytimework.atwbackend.vacancy.api.admin.dto.CreateVacancyRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.UpdateVacancyRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyCostPreviewResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyPayValueRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyStatusHistoryResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyTypeRuleResponse;
import in.anytimework.atwbackend.vacancy.application.VacancyListScope;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * End-to-end coverage for the admin-side vacancy CRUD/lifecycle/field-locking/publish-gate surface
 * against the real local Postgres - mirrors {@code AdminCompanyControllerIntegrationTest}'s style,
 * calling the real, Spring-proxied {@code AdminVacancyController} bean (not raw HTTP) under a
 * super-admin {@code SecurityContext} set up once per test in {@code @BeforeEach} (the super-admin
 * bypass and every {@code vacancy.*} permission gate are proven separately, once, by
 * {@code AdminVacancyAuthorizationIntegrationTest} - this class exists to exercise the actual business
 * behavior, not re-prove the permission gate on every call).
 *
 * <p><strong>Pay terms (payroll redesign step 1e):</strong> publishing runs payroll's real quote and lock on the
 * migration-seeded Pay Structures, Payroll Settings and statutory law. This suite reads the pay options from payroll
 * rather than hardcoding component ids or limits, so it stays correct when a later version changes them.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class AdminVacancyControllerIntegrationTest {

    @Autowired
    private AdminVacancyController controller;
    @Autowired
    private AdminCompanyController companyController;
    @Autowired
    private AdminDesignationController designationController;
    @Autowired
    private IndustryService industryService;
    @Autowired
    private DesignationService designationService;
    @Autowired
    private SkillCategoryService skillCategoryService;
    @Autowired
    private MinimumWageRateRepository minimumWageRateRepository;
    @Autowired
    private AdminVacancyPayTermsController payTermsController;
    @Autowired
    private VacancyPayTermsService vacancyPayTerms;
    @Autowired
    private PayrollSettingLookup payrollSettings;
    @Autowired
    private GeographyLookupService geography;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private Clock clock;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JsonMapper jsonMapper;
    @Autowired
    private DesignationStatutorySettingRepository designationSwitches;
    @Autowired
    private StatutoryCategoryRepository statutoryCategories;

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private record StateCity(UUID stateId, String stateName, UUID cityId, String cityName) {
    }

    /**
     * Scans the seeded masterdata for states that actually have at least one city on file
     * (V21__seed_city_data.sql), rather than assuming a fixed id - test data is seed data, not a
     * hardcoded fixture. Copied verbatim from {@code AdminCompanyControllerIntegrationTest}.
     */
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

    @BeforeEach
    void actAsSuperAdmin() {
        AdminUser superAdmin = adminUsers.save(new AdminUser("crud-actor-" + unique(),
                "crud-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "CRUD Test Actor", null, true, false));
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

    // ---- fixture helpers ------------------------------------------------------------------------

    private UUID createIndustry() {
        return industryService.create(new CreateIndustryRequest("Vacancy Test Industry " + unique())).id();
    }

    /** skillCategoryId may be null - only needed by tests that go on to publish (the minimum-wage lookup needs it). */
    private UUID createDesignation(UUID skillCategoryId) {
        UUID industryId = createIndustry();
        return designationService.create(new CreateDesignationRequest("Vacancy Test Designation " + unique(),
                Set.of(industryId), industryId, skillCategoryId)).id();
    }

    private UUID createSkillCategory() {
        return skillCategoryService.create(new CreateSkillCategoryRequest("Vacancy Test Category " + unique())).id();
    }

    /** Always a fresh (stateId, skillCategoryId) pair in the caller - a fixed effectiveFrom literal is therefore always collision-safe, same reasoning as MinimumWageRateAdminIntegrationTest. */
    private void createMinimumWageRate(UUID stateId, UUID skillCategoryId, BigDecimal minDailyRate) {
        minimumWageRateRepository.saveAndFlush(new MinimumWageRate(stateId, skillCategoryId, minDailyRate, LocalDate.of(2020, 1, 1)));
    }

    private record CompanyFixture(UUID companyId, UUID addressId, UUID stateId) {
    }

    private CompanyFixture createActiveCompanyWithAddress() {
        StateCity stateCity = seededStateCitiesWithCities(1).get(0);
        CompanyAddressRequest address = new CompanyAddressRequest(CompanyAddressType.REGISTERED_OFFICE, true,
                "1 Vacancy Street", null, stateCity.stateId(), stateCity.cityId(), "302001");
        CreateCompanyRequest request = new CreateCompanyRequest("Vacancy Test Co " + unique(), createIndustry(), null,
                null, List.of(address), "Owner " + unique(), "owner-" + unique() + "@example.com", null);
        CompanyResponse created = companyController.create(request).data();
        companyController.updateStatus(created.id(), new UpdateCompanyStatusRequest(CompanyStatus.ACTIVE, null));
        return new CompanyFixture(created.id(), created.addresses().get(0).id(), stateCity.stateId());
    }

    /** A plain, publishable-shaped DAILY-type draft by default (09:00-18:00, 30 min paid lunch = 9 paid hours); pay picks are the caller's. */
    private CreateVacancyRequest draftRequest(UUID companyId, UUID addressId, UUID designationId, VacancyType vacancyType,
                                               BigDecimal payRate, List<VacancyPayValueRequest> payValues) {
        LocalDate startDate = LocalDate.now(clock).plusDays(7);
        LocalDate endDate = startDate.plusMonths(6);
        return new CreateVacancyRequest(companyId, addressId, designationId, vacancyType, 5, payRate, startDate, endDate,
                LocalTime.of(9, 0), LocalTime.of(18, 0), 30, true, true, Set.of(DayOfWeek.SUNDAY), false, payValues, false, null, null, false, true, null);
    }

    /**
     * A Daily Pay Structure option the company may change today (payroll's pay options): the first editable option
     * other than Overtime Pay, else Overtime Pay. Since step 2f Festival Pay is never editable (each festival sets its
     * own multiplier), so with the seeds this is Overtime Pay.
     */
    private VacancyPayOptionsView.Option editableDailyOption() {
        List<VacancyPayOptionsView.Option> editable = payTermsController.payOptions(PayStructureType.DAILY).data()
                .options().stream().filter(VacancyPayOptionsView.Option::editable).toList();
        return editable.stream().filter(o -> o.kind() != ComponentKind.OVERTIME_PAY).findFirst()
                .orElseGet(() -> editable.stream().findFirst().orElseThrow(
                        () -> new IllegalStateException("The Daily Pay Structure in force has no company choice")));
    }

    /** Full no-op replacement of `current` except for the six fields a given test actually wants to vary - every other field round-trips through unchanged, so it never trips a lock-tier check by accident. */
    private UpdateVacancyRequest updateRequest(VacancyResponse current, UUID designationId, UUID companyAddressId,
                                                VacancyType vacancyType, BigDecimal payRate, int headcountRequired, LocalDate endDate) {
        return new UpdateVacancyRequest(designationId, companyAddressId, vacancyType, current.shiftStartTime(),
                current.shiftEndTime(), current.lunchDurationMinutes(), current.lunchPaid(), current.foodProvided(),
                current.weekOffDays(), current.overtimeAllowed(),
                current.payValues().stream().map(v -> new VacancyPayValueRequest(v.componentId(), v.value(),
                        v.startsAfterHours())).toList(),
                current.transportSafetyConfirmed(), current.startDate(), current.trialPeriodDays(), current.trialPeriodHours(),
                current.trialPeriodPaid(), current.autoRefillEnabled(), current.minimumRating(),
                payRate, headcountRequired, endDate);
    }

    /** Builds a company/designation/minimum-wage fixture (650.00/day), creates a DAILY draft with every default, and publishes it. */
    private VacancyResponse createAndPublishVacancy(BigDecimal payRate) {
        DraftFixture fixture = publishableDraft(payRate, List.of());
        return controller.publish(fixture.draft().id()).data();
    }

    private record DraftFixture(VacancyResponse draft, UUID designationId) {
    }

    /** A DAILY draft whose designation has a skill category and a 650.00/day minimum wage in the address's state. */
    private DraftFixture publishableDraft(BigDecimal payRate, List<VacancyPayValueRequest> payValues) {
        return publishableDraft(payRate, payValues, false);
    }

    /** {@link #publishableDraft(BigDecimal, List)}, allowing overtime when {@code overtimeAllowed}. */
    private DraftFixture publishableDraft(BigDecimal payRate, List<VacancyPayValueRequest> payValues,
                                          boolean overtimeAllowed) {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID skillCategoryId = createSkillCategory();
        UUID designationId = createDesignation(skillCategoryId);
        createMinimumWageRate(company.stateId(), skillCategoryId, new BigDecimal("650.00"));
        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, payRate, payValues);
        return new DraftFixture(controller.create(overtimeAllowed ? allowingOvertime(createRequest) : createRequest)
                .data(), designationId);
    }

    /** The same request with overtime allowed. */
    private static CreateVacancyRequest allowingOvertime(CreateVacancyRequest b) {
        return new CreateVacancyRequest(b.companyId(), b.companyAddressId(), b.designationId(), b.vacancyType(),
                b.headcountRequired(), b.payRate(), b.startDate(), b.endDate(), b.shiftStartTime(), b.shiftEndTime(),
                b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(), true, b.payValues(),
                b.transportSafetyConfirmed(), b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(),
                b.autoRefillEnabled(), b.minimumRating());
    }

    /** The vacancy form as payroll's live cost box receives it while the admin types (nothing is saved). */
    private static VacancyCostPreviewRequest costPreviewRequest(VacancyResponse v) {
        return new VacancyCostPreviewRequest(PayStructureType.valueOf(v.vacancyType().name()), v.company().id(),
                v.companyAddressId(), v.designation().id(), v.payRate(), v.shiftStartTime(), v.shiftEndTime(),
                v.lunchDurationMinutes(), v.lunchPaid(), v.weekOffDays(), v.overtimeAllowed(),
                v.payValues().stream().map(p -> new in.anytimework.atwbackend.payroll.paystructure.api.admin.dto
                        .VacancyPayValueRequest(p.componentId(), p.value(), p.startsAfterHours())).toList(),
                null, null);
    }

    // ---- create / get ---------------------------------------------------------------------------

    @Test
    void create_thenGet_roundTrips() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID designationId = createDesignation(null);
        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, new BigDecimal("650.00"), List.of());

        VacancyResponse created = controller.create(createRequest).data();

        assertThat(created.status()).isEqualTo(VacancyStatus.DRAFT);
        assertThat(created.vacancyCode()).startsWith("VAC");
        assertThat(created.company().id()).isEqualTo(company.companyId());
        // Known, documented limitation (see CompanyRef's own class Javadoc) - never populated this phase.
        assertThat(created.company().companyCode()).isNull();
        assertThat(created.companyAddressId()).isEqualTo(company.addressId());
        assertThat(created.designation().id()).isEqualTo(designationId);
        assertThat(created.headcountFilled()).isZero();
        assertThat(created.autoRefillEnabled()).isTrue();
        assertThat(created.publishedAt()).isNull();
        assertThat(created.payValues()).isEmpty();
        assertThat(created.warnings()).isEmpty();

        VacancyResponse fetched = controller.get(created.id()).data();
        assertThat(fetched.id()).isEqualTo(created.id());
        assertThat(fetched.vacancyCode()).isEqualTo(created.vacancyCode());
        assertThat(fetched.designation().name()).isEqualTo(created.designation().name());
    }

    @Test
    void create_withInactiveOrUnknownCompany_isRejected() {
        UUID designationId = createDesignation(null);

        UUID pendingCompanyId = companyController.create(new CreateCompanyRequest("Vacancy Inactive Co " + unique(),
                createIndustry(), null, null, List.of(), "Owner", "owner-" + unique() + "@example.com", null)).data().id();
        UUID pendingAddressId = companyController.addAddress(pendingCompanyId, new CompanyAddressRequest(
                CompanyAddressType.REGISTERED_OFFICE, true, "Office", null, null, null, null)).data().id();
        // Never activated - still PENDING_VERIFICATION.
        CreateVacancyRequest againstInactive = draftRequest(pendingCompanyId, pendingAddressId, designationId,
                VacancyType.DAILY, new BigDecimal("650.00"), List.of());
        assertThatThrownBy(() -> controller.create(againstInactive)).isInstanceOf(ValidationException.class);

        CreateVacancyRequest againstUnknown = draftRequest(UUID.randomUUID(), UUID.randomUUID(), designationId,
                VacancyType.DAILY, new BigDecimal("650.00"), List.of());
        assertThatThrownBy(() -> controller.create(againstUnknown)).isInstanceOf(ValidationException.class);
    }

    // ---- list: status filter ---------------------------------------------------------------------

    @Test
    void list_filtersByStatus() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID designationId = createDesignation(null);
        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, new BigDecimal("650.00"), List.of());
        VacancyResponse draft = controller.create(createRequest).data();

        PageResponse<VacancyResponse> draftMatches = controller.list(Set.of(VacancyStatus.DRAFT), null, null, null,
                draft.vacancyCode(), null, PageRequest.of(0, 20)).data();
        assertThat(draftMatches.content()).extracting(VacancyResponse::id).containsExactly(draft.id());

        PageResponse<VacancyResponse> publishedMatches = controller.list(Set.of(VacancyStatus.PUBLISHED), null, null, null,
                draft.vacancyCode(), null, PageRequest.of(0, 20)).data();
        assertThat(publishedMatches.content()).isEmpty();
    }

    // ---- list: current and history (plan §18 BC-4) ---------------------------------------------------

    @Test
    void list_withNoScopeOrStatus_showsOnlyCurrentVacancies_andHistoryShowsTheExpiredAndCancelledOnes() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID designationId = createDesignation(null);
        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, new BigDecimal("650.00"), List.of());
        UUID draft = controller.create(createRequest).data().id();
        UUID expired = controller.create(createRequest).data().id();
        UUID cancelled = controller.create(createRequest).data().id();
        jdbc.update("UPDATE vacancy SET status = 'EXPIRED' WHERE id = ?", expired);
        jdbc.update("UPDATE vacancy SET status = 'CANCELLED' WHERE id = ?", cancelled);

        assertThat(listIds(company.companyId(), null, null)).as("default: current only").containsExactly(draft);
        assertThat(listIds(company.companyId(), null, VacancyListScope.CURRENT)).containsExactly(draft);
        assertThat(listIds(company.companyId(), null, VacancyListScope.HISTORY))
                .containsExactlyInAnyOrder(expired, cancelled);
        assertThat(listIds(company.companyId(), null, VacancyListScope.ALL))
                .containsExactlyInAnyOrder(draft, expired, cancelled);
        assertThat(listIds(company.companyId(), Set.of(VacancyStatus.EXPIRED), null))
                .as("a status filter alone searches every vacancy").containsExactly(expired);
        assertThat(listIds(company.companyId(), Set.of(VacancyStatus.EXPIRED), VacancyListScope.CURRENT))
                .as("both given: both apply").isEmpty();
    }

    private List<UUID> listIds(UUID companyId, Set<VacancyStatus> status, VacancyListScope scope) {
        return controller.list(status, null, companyId, null, null, scope, PageRequest.of(0, 20)).data().content()
                .stream().map(VacancyResponse::id).toList();
    }

    // ---- update while DRAFT: every field freely editable -----------------------------------------

    @Test
    void update_whileDraft_allowsFreelyChangingEveryField() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID designationId = createDesignation(null);
        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, new BigDecimal("650.00"), List.of());
        VacancyResponse draft = controller.create(createRequest).data();
        UUID newDesignationId = createDesignation(null);

        // DAILY -> SALARY: the payout frequency follows the type's rule (DAILY -> MONTHLY), and the trial switches unit.
        assertThat(draft.payoutFrequency()).isEqualTo(PayoutFrequency.DAILY);
        UpdateVacancyRequest changeEverything = new UpdateVacancyRequest(newDesignationId, draft.companyAddressId(),
                VacancyType.SALARY, LocalTime.of(10, 0), LocalTime.of(19, 0), 45, false, false,
                Set.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), true,
                List.of(), true, draft.startDate(), 2, null, true, false,
                new BigDecimal("4.0"), new BigDecimal("40000.00"), 3, draft.endDate());

        VacancyResponse updated = controller.update(draft.id(), changeEverything).data();

        assertThat(updated.designation().id()).isEqualTo(newDesignationId);
        assertThat(updated.vacancyType()).isEqualTo(VacancyType.SALARY);
        assertThat(updated.payRate()).isEqualByComparingTo("40000.00");
        assertThat(updated.headcountRequired()).isEqualTo(3);
        assertThat(updated.payoutFrequency()).isEqualTo(PayoutFrequency.MONTHLY);
        assertThat(updated.weekOffDays()).containsExactlyInAnyOrder(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
        assertThat(updated.trialPeriodDays()).isEqualTo(2);
        assertThat(updated.trialPeriodHours()).isNull();
        assertThat(updated.overtimeAllowed()).isTrue();
        assertThat(updated.autoRefillEnabled()).isFalse();
        assertThat(updated.status()).isEqualTo(VacancyStatus.DRAFT);
    }

    // ---- create / update: payValues are checked by payroll against the Pay Structure in force ------------

    @Test
    void create_withAPayValueOutsideItsLimits_isRejectedWithAFieldError() {
        VacancyPayOptionsView.Option option = editableDailyOption();
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID designationId = createDesignation(null);
        BigDecimal tooHigh = option.upperLimit().add(BigDecimal.ONE);
        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, new BigDecimal("650.00"),
                List.of(new VacancyPayValueRequest(option.componentId(), tooHigh, null)));

        assertThatThrownBy(() -> controller.create(createRequest))
                .isInstanceOf(BusinessRuleException.class)
                .satisfies(e -> assertThat(((BusinessRuleException) e).getFieldErrors())
                        .extracting(f -> f.field()).containsExactly("payValues[0].value"));
    }

    // ---- overtime needs an active Overtime Pay (step 1g, plan §18 AJ-5) --------------------------------------------

    @Test
    void payOptions_offerOvertimeOnlyWhereTheTypeHasAnActiveOvertimePay() {
        assertThat(payTermsController.payOptions(PayStructureType.DAILY).data().overtimeOffered()).isTrue();
        assertThat(payTermsController.payOptions(PayStructureType.PIECE_RATE).data().overtimeOffered()).isFalse();
    }

    @Test
    void create_pieceRateAllowingOvertime_isRejectedWithAFieldError() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID designationId = createDesignation(null);
        CreateVacancyRequest withOvertime = allowingOvertime(draftRequest(company.companyId(), company.addressId(),
                designationId, VacancyType.PIECE_RATE, new BigDecimal("25.00"), List.of()));

        assertThatThrownBy(() -> controller.create(withOvertime))
                .isInstanceOf(BusinessRuleException.class)
                .satisfies(e -> assertThat(((BusinessRuleException) e).getFieldErrors())
                        .extracting(f -> f.field(), f -> f.message())
                        .containsExactly(tuple("overtimeAllowed", "Overtime can’t be allowed: the Piece Rate Pay "
                                + "Structure in force has no active Overtime Pay. Turn overtime off.")));
    }

    @Test
    void create_withAnUnknownComponent_isRejected() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID designationId = createDesignation(null);
        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, new BigDecimal("650.00"),
                List.of(new VacancyPayValueRequest(UUID.randomUUID(), BigDecimal.ONE, null)));

        assertThatThrownBy(() -> controller.create(createRequest))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not a company choice");
    }

    /** The same request with other pay picks. */
    private static UpdateVacancyRequest withPayValues(UpdateVacancyRequest b, List<VacancyPayValueRequest> payValues) {
        return new UpdateVacancyRequest(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), payValues, b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(), b.minimumRating(),
                b.payRate(), b.headcountRequired(), b.endDate());
    }

    @Test
    void update_whileDraft_changingAPicksValue_thenOvertimeHours_thenClearingAll_isSaved() {
        // vacancy_pay_value's key is (vacancy_id, pay_component_id) and starts_after_hours is nullable: changing a
        // pick must delete the old row before inserting the new one, with or without starts-after hours. Since step 2f
        // Overtime Pay is the Daily seed's only company choice (Festival Pay is set per festival), so it is the pick.
        VacancyPayOptionsView.Option overtime = payTermsController.payOptions(PayStructureType.DAILY).data().options()
                .stream().filter(o -> o.kind() == ComponentKind.OVERTIME_PAY).findFirst().orElseThrow();
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID designationId = createDesignation(null);
        VacancyResponse draft = controller.create(draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, new BigDecimal("650.00"), List.of(new VacancyPayValueRequest(overtime.componentId(),
                        overtime.lowerLimit(), overtime.startsAfter().lowerLimit())))).data();
        UpdateVacancyRequest base = updateRequest(draft, designationId, draft.companyAddressId(), draft.vacancyType(),
                draft.payRate(), draft.headcountRequired(), draft.endDate());

        VacancyResponse withoutHours = controller.update(draft.id(), withPayValues(base, List.of(
                new VacancyPayValueRequest(overtime.componentId(), overtime.upperLimit(), null)))).data();

        assertThat(withoutHours.payValues()).extracting(VacancyResponse.PayValue::componentId,
                VacancyResponse.PayValue::startsAfterHours).containsExactly(tuple(overtime.componentId(), null));
        assertThat(controller.get(draft.id()).data().payValues()).singleElement()
                .satisfies(v -> assertThat(v.value()).isEqualByComparingTo(overtime.upperLimit()));

        VacancyResponse changed = controller.update(draft.id(), withPayValues(base, List.of(
                new VacancyPayValueRequest(overtime.componentId(), overtime.upperLimit(),
                        overtime.startsAfter().upperLimit())))).data();

        assertThat(changed.payValues()).extracting(VacancyResponse.PayValue::componentId,
                VacancyResponse.PayValue::startsAfterHours).containsExactly(
                tuple(overtime.componentId(), overtime.startsAfter().upperLimit()));

        VacancyResponse cleared = controller.update(draft.id(), withPayValues(base, List.of())).data();

        assertThat(cleared.payValues()).isEmpty();
        assertThat(controller.get(draft.id()).data().payValues()).isEmpty();
    }

    // ---- publish: payroll checks and locks the pay terms -----------------------------------------

    @Test
    void publish_locksTheVersionValuesAndQuote_inPayroll() {
        VacancyPayOptionsView.Option option = editableDailyOption();
        BigDecimal pick = option.lowerLimit().add(option.upperLimit()).divide(BigDecimal.TWO, 2, RoundingMode.HALF_UP);
        DraftFixture fixture = publishableDraft(new BigDecimal("1200.00"),
                List.of(new VacancyPayValueRequest(option.componentId(), pick, null)));
        assertThat(fixture.draft().payValues()).hasSize(1);

        VacancyResponse published = controller.publish(fixture.draft().id()).data();

        assertThat(published.status()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(published.publishedAt()).isNotNull();
        VacancyPayTermsView terms = payTermsController.payTerms(published.id()).data();
        assertThat(terms.periods()).hasSize(1);
        VacancyPayTermsView.Period period = terms.periods().get(0);
        assertThat(period.changeKind()).isEqualTo(VacancyPayChangeKind.PUBLISH);
        assertThat(period.effectiveFrom()).isEqualTo(LocalDate.now(clock));
        assertThat(period.payStructureVersionId())
                .isEqualTo(payTermsController.payOptions(PayStructureType.DAILY).data().payStructureVersionId());
        // The complete values: every active Benefit / Extra Pay with a value, the company's pick among them.
        assertThat(period.values()).extracting(VacancyPayTermsView.Value::componentId).contains(option.componentId());
        assertThat(period.values()).filteredOn(v -> v.componentId().equals(option.componentId()))
                .singleElement().satisfies(v -> assertThat(v.value()).isEqualByComparingTo(pick));
        assertThat(period.values()).hasSizeGreaterThan(1);
        assertThat(period.quoteSnapshot()).isNotNull();

        PageResponse<VacancyStatusHistoryResponse> history = controller.statusHistory(published.id(), PageRequest.of(0, 10)).data();
        assertThat(history.content()).extracting(VacancyStatusHistoryResponse::toStatus).contains(VacancyStatus.PUBLISHED);
    }

    @Test
    void publish_rejectedWhenPayRateIsBelowTheMinimumWage_andLocksNothing() {
        DraftFixture fixture = publishableDraft(new BigDecimal("500.00"), List.of()); // 9 paid hours at 650.00/8 h

        assertThatThrownBy(() -> controller.publish(fixture.draft().id()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("below minimum wage");
        assertThat(controller.get(fixture.draft().id()).data().status()).isEqualTo(VacancyStatus.DRAFT);
        assertThatThrownBy(() -> payTermsController.payTerms(fixture.draft().id()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void publish_overtimeThatCouldNeverBeRecorded_isRefused_locksNothing_andALowerChoicePublishes() {
        // Plan §18 AO-Q2 on the V78 seeds in force today: a check-out is taken until 4 h after the shift end (this
        // 09:00-18:00 shift's next check-in opens 13 h after it ends), so overtime starting after the seed's highest
        // choice, 4 h, could never be recorded. Saving the draft doesn't check it; the cost box shows it and publish
        // refuses it.
        LocalDate today = LocalDate.now(clock);
        assertThat(payrollSettings.getNumber(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, today))
                .as("the seeded cut-off").isEqualByComparingTo("4");
        assertThat(payrollSettings.getNumber(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, today))
                .as("the seeded earliest check-in").isEqualByComparingTo("2");
        VacancyPayOptionsView.Option overtime = payTermsController.payOptions(PayStructureType.DAILY).data().options()
                .stream().filter(o -> o.kind() == ComponentKind.OVERTIME_PAY).findFirst().orElseThrow();
        assertThat(overtime.startsAfter().upperLimit()).as("the seed's highest choice").isEqualTo(4);
        DraftFixture fixture = publishableDraft(new BigDecimal("1200.00"), List.of(
                new VacancyPayValueRequest(overtime.componentId(), overtime.defaultValue(), 4)), true);
        VacancyResponse draft = fixture.draft();
        String refusal = "No overtime can be recorded on this vacancy: it starts after 4 h, but a check-out is taken "
                + "only until 4 h after the shift end (the “Forgotten check-out cut-off” in Payroll Settings). Lower "
                + "“starts after” to 3 h or ask a Super Admin to raise the cut-off.";

        assertThat(draft.overtimeAllowed()).isTrue();
        assertThat(controller.costPreview(draft.id()).data().quote().blocks()).containsExactly(refusal);
        assertThat(payTermsController.costPreview(costPreviewRequest(draft)).data().blocks())
                .as("the live cost box, before saving").containsExactly(refusal);
        assertThatThrownBy(() -> controller.publish(draft.id()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(refusal)
                .satisfies(e -> assertThat(((BusinessRuleException) e).getFieldErrors())
                        .extracting(f -> f.field(), f -> f.message()).containsExactly(tuple(null, refusal)));
        assertThat(controller.get(draft.id()).data().status()).isEqualTo(VacancyStatus.DRAFT);
        assertThatThrownBy(() -> payTermsController.payTerms(draft.id())).as("nothing is locked")
                .isInstanceOf(ResourceNotFoundException.class);

        // The fix the message names: 3 h fits inside the 4-hour window, so the vacancy publishes and locks 3 h.
        UpdateVacancyRequest base = updateRequest(draft, fixture.designationId(), draft.companyAddressId(),
                draft.vacancyType(), draft.payRate(), draft.headcountRequired(), draft.endDate());
        controller.update(draft.id(), withPayValues(base, List.of(
                new VacancyPayValueRequest(overtime.componentId(), overtime.defaultValue(), 3))));

        assertThat(controller.publish(draft.id()).data().status()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(vacancyPayTerms.overtimeStartsAfterHours(draft.id(), today)).hasValue(3);
    }

    @Test
    void publish_rejectedWhenTheTrialCantFitTheVacancy_andLocksNothing() {
        // Plan §18 AJ-6 (step 1g): a one-day vacancy with a 3-hour paid shift can never pass a 4-hour trial.
        DraftFixture fixture = publishableDraft(new BigDecimal("1200.00"), List.of());
        VacancyResponse d = fixture.draft();
        LocalDate day = LocalDate.now(clock).plusDays(7);
        if (day.getDayOfWeek() == DayOfWeek.SUNDAY) {
            day = day.plusDays(1);
        }
        UpdateVacancyRequest shortShiftWithTrial = new UpdateVacancyRequest(fixture.designationId(), d.companyAddressId(),
                d.vacancyType(), LocalTime.of(9, 0), LocalTime.of(12, 0), 0, false, d.foodProvided(),
                d.weekOffDays(), d.overtimeAllowed(), List.of(), d.transportSafetyConfirmed(), day, null, 4, false,
                d.autoRefillEnabled(), d.minimumRating(), d.payRate(), d.headcountRequired(), day);
        controller.update(d.id(), shortShiftWithTrial);

        assertThatThrownBy(() -> controller.publish(d.id()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The trial (4 hours) doesn't fit this vacancy: on " + day + " it has 3 h of paid work (1 "
                        + "working day x 3 h), and a worker passes a trial only by working longer than it. Shorten the "
                        + "trial or extend the vacancy.");
        assertThat(controller.get(d.id()).data().status()).isEqualTo(VacancyStatus.DRAFT);
        assertThatThrownBy(() -> payTermsController.payTerms(d.id()))
                .as("payroll's lock is rolled back with the refused publish")
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void update_publishedVacancyWhoseStartMovesLater_isRefusedOnceTheTrialNoLongerFits_andKeepsItsStartDate() {
        // Plan §18 AJ-6 after publish: until the first worker joins the start date may move (Tier 2), but the trial
        // can't shrink any more (Tier 1). Two shifts of 4 paid hours (09:00-13:30 with an unpaid 30-minute lunch, no
        // week-off) for a 4-hour trial publish; starting on the second day leaves exactly 4 h. The paid minutes come
        // from payroll's real lookup, which must take off the unpaid lunch exactly as publish's quote did.
        DraftFixture fixture = publishableDraft(new BigDecimal("1200.00"), List.of());
        VacancyResponse d = fixture.draft();
        LocalDate first = LocalDate.now(clock).plusDays(7);
        LocalDate second = first.plusDays(1);
        controller.update(d.id(), shortShiftsWithTrial(fixture, d, first, second));
        controller.publish(d.id());

        assertThatThrownBy(() -> controller.update(d.id(), shortShiftsWithTrial(fixture, d, second, second)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The trial (4 hours) doesn't fit this vacancy: on " + second + " it has 4 h of paid work (1 "
                        + "working day x 4 h), and a worker passes a trial only by working longer than it. Choose an "
                        + "earlier start date or extend the end date (the trial can't change once published).");
        assertThat(controller.get(d.id()).data().startDate()).isEqualTo(first);

        // Extending the end date in the same request makes room again: 2 days x 4 h = 8 h.
        controller.update(d.id(), shortShiftsWithTrial(fixture, d, second, second.plusDays(1)));
        assertThat(controller.get(d.id()).data().startDate()).isEqualTo(second);
    }

    /**
     * {@code d} as a DAILY 09:00-13:30 shift with an unpaid 30-minute lunch (4 paid hours) and no week-off, with a
     * 4-hour unpaid trial, from {@code start} to {@code end}.
     */
    private static UpdateVacancyRequest shortShiftsWithTrial(DraftFixture fixture, VacancyResponse d, LocalDate start,
                                                             LocalDate end) {
        return new UpdateVacancyRequest(fixture.designationId(), d.companyAddressId(), d.vacancyType(),
                LocalTime.of(9, 0), LocalTime.of(13, 30), 30, false, d.foodProvided(), Set.of(), d.overtimeAllowed(),
                List.of(), d.transportSafetyConfirmed(), start, null, 4, false, d.autoRefillEnabled(),
                d.minimumRating(), d.payRate(), d.headcountRequired(), end);
    }

    @Test
    void database_refusesATrialInTheOtherUnit_whateverWritesTheRow() {
        // V77 (step 1g, plan §18 AJ-6): a SALARY trial is in days, every other type's in hours. Each write runs in
        // its own rolled-back transaction, so the draft is left as it was.
        UUID id = publishableDraft(new BigDecimal("1200.00"), List.of()).draft().id(); // a DAILY draft
        String set = "UPDATE vacancy SET vacancy_type = ?, trial_period_days = ?, trial_period_hours = ? WHERE id = ?";

        assertThatCode(() -> rolledBack(() -> jdbc.update(set, "DAILY", null, 4, id))).doesNotThrowAnyException();
        assertThatCode(() -> rolledBack(() -> jdbc.update(set, "SALARY", 2, null, id))).doesNotThrowAnyException();
        assertThatThrownBy(() -> rolledBack(() -> jdbc.update(set, "DAILY", 2, null, id)))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_vacancy_trial_unit");
        assertThatThrownBy(() -> rolledBack(() -> jdbc.update(set, "SALARY", null, 4, id)))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_vacancy_trial_unit");
        VacancyResponse after = controller.get(id).data();
        assertThat(after.trialPeriodDays()).isNull();
        assertThat(after.trialPeriodHours()).isNull();
    }

    private void rolledBack(Runnable work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            status.setRollbackOnly();
            work.run();
        });
    }

    @Test
    void publish_rejectedWhenNoMinimumWageIsConfigured() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID designationId = createDesignation(createSkillCategory()); // no minimum wage rate for it
        VacancyResponse draft = controller.create(draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, new BigDecimal("1200.00"), List.of())).data();

        assertThatThrownBy(() -> controller.publish(draft.id()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("No minimum wage rate");
    }

    @Test
    void publish_designationWithPfDisabled_hasNoEpfInTheQuote() {
        DraftFixture fixture = publishableDraft(new BigDecimal("1200.00"), List.of());
        // EPF Off in force today. The API only schedules future dates, so the row is saved directly.
        UUID epf = statutoryCategories.findAll().stream().filter(c -> c.getCode().equals("EPF")).findFirst()
                .orElseThrow().getId();
        designationSwitches.save(new DesignationStatutorySetting(fixture.designationId(), epf, false, LocalDate.now(clock),
                "Vacancy integration test"));

        VacancyResponse published = controller.publish(fixture.draft().id()).data();

        VacancyPayQuote quote = controller.costPreview(published.id()).data().quote();
        assertThat(quote.statutoryRows()).extracting(VacancyPayQuote.StatutoryRow::categoryCode).doesNotContain("EPF");
        assertThat(quote.statutoryVersions()).extracting(VacancyPayQuote.StatutoryVersionUsed::code).doesNotContain("EPF");
    }

    @Test
    void update_afterPublish_rejectsAPayValueChange() {
        VacancyResponse published = createAndPublishVacancy(new BigDecimal("1200.00"));
        VacancyPayOptionsView.Option option = editableDailyOption();
        UpdateVacancyRequest base = updateRequest(published, published.designation().id(), published.companyAddressId(),
                published.vacancyType(), published.payRate(), published.headcountRequired(), published.endDate());
        UpdateVacancyRequest addsAPick = new UpdateVacancyRequest(base.designationId(), base.companyAddressId(),
                base.vacancyType(), base.shiftStartTime(), base.shiftEndTime(), base.lunchDurationMinutes(), base.lunchPaid(),
                base.foodProvided(), base.weekOffDays(), base.overtimeAllowed(),
                List.of(new VacancyPayValueRequest(option.componentId(), option.defaultValue(), null)),
                base.transportSafetyConfirmed(), base.startDate(), base.trialPeriodDays(), base.trialPeriodHours(),
                base.trialPeriodPaid(), base.autoRefillEnabled(), base.minimumRating(), base.payRate(),
                base.headcountRequired(), base.endDate());

        assertThatThrownBy(() -> controller.update(published.id(), addsAPick))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("payValues");
    }

    // ---- payroll's lock: once per vacancy, read by date --------------------------------------------

    private static VacancyPayFacts anyDailyFacts(VacancyResponse v) {
        return new VacancyPayFacts(PayStructureType.DAILY, v.company().id(), v.companyAddressId(), v.designation().id(),
                v.payRate(), v.shiftStartTime(), v.shiftEndTime(), v.lunchDurationMinutes(), v.lunchPaid(),
                v.weekOffDays(), v.overtimeAllowed(), List.of(), null, null);
    }

    @Test
    void lockAtPublish_secondTime_isRefused() {
        VacancyResponse published = createAndPublishVacancy(new BigDecimal("1200.00"));

        assertThatThrownBy(() -> vacancyPayTerms.lockAtPublish(published.id(), anyDailyFacts(published), null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This vacancy's pay terms are already locked.");
        assertThat(payTermsController.payTerms(published.id()).data().periods()).hasSize(1);
    }

    @Test
    void overtimeStartsAfterHours_isTheLockedValue_fromThePublishDateOn() {
        VacancyPayOptionsView.Option overtime = payTermsController.payOptions(PayStructureType.DAILY).data().options()
                .stream().filter(o -> o.kind() == ComponentKind.OVERTIME_PAY).findFirst().orElseThrow();
        VacancyResponse published = createAndPublishVacancy(new BigDecimal("1200.00"));
        LocalDate today = LocalDate.now(clock);

        assertThat(vacancyPayTerms.overtimeStartsAfterHours(published.id(), today))
                .hasValue(overtime.startsAfter().defaultHours());
        assertThat(vacancyPayTerms.overtimeStartsAfterHours(published.id(), today.minusDays(1))).isEmpty();
        assertThat(vacancyPayTerms.overtimeStartsAfterHours(UUID.randomUUID(), today)).isEmpty();
    }

    @Test
    void previewLocked_forAVacancyWithNoLock_isRefused() {
        DraftFixture fixture = publishableDraft(new BigDecimal("1200.00"), List.of());

        assertThatThrownBy(() -> vacancyPayTerms.previewLocked(fixture.draft().id(), anyDailyFacts(fixture.draft())))
                .isInstanceOf(BusinessRuleException.class);
    }

    // ---- update after publish: field locking + directional payRate -------------------------------

    @Test
    void update_afterPublish_rejectsALockedFieldChange_butAllowsPayRateToIncrease() {
        VacancyResponse published = createAndPublishVacancy(new BigDecimal("1200.00"));
        UUID otherDesignationId = createDesignation(null);

        UpdateVacancyRequest changesDesignation = updateRequest(published, otherDesignationId, published.companyAddressId(),
                published.vacancyType(), published.payRate(), published.headcountRequired(), published.endDate());
        assertThatThrownBy(() -> controller.update(published.id(), changesDesignation))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("designationId");

        BigDecimal increasedPayRate = published.payRate().add(new BigDecimal("50.00"));
        UpdateVacancyRequest increasesPayRate = updateRequest(published, published.designation().id(), published.companyAddressId(),
                published.vacancyType(), increasedPayRate, published.headcountRequired(), published.endDate());
        VacancyResponse updated = controller.update(published.id(), increasesPayRate).data();
        assertThat(updated.payRate()).isEqualByComparingTo(increasedPayRate);
        assertThat(updated.status()).isEqualTo(VacancyStatus.PUBLISHED);
    }

    @Test
    void update_afterPublish_rejectsAPayRateDecrease() {
        VacancyResponse published = createAndPublishVacancy(new BigDecimal("1200.00"));
        BigDecimal decreasedPayRate = published.payRate().subtract(new BigDecimal("50.00"));

        UpdateVacancyRequest decreasesPayRate = updateRequest(published, published.designation().id(), published.companyAddressId(),
                published.vacancyType(), decreasedPayRate, published.headcountRequired(), published.endDate());

        assertThatThrownBy(() -> controller.update(published.id(), decreasesPayRate))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("payRate");
    }

    // ---- cost preview: live, headcount-multiplied, DRAFT vs PUBLISHED -----------------------------

    @Test
    void costPreview_draftVacancy_quotesTodaysVersion_andMultipliesByHeadcount() {
        DraftFixture fixture = publishableDraft(new BigDecimal("1200.00"), List.of());
        VacancyResponse draft = fixture.draft();

        VacancyCostPreviewResponse preview = controller.costPreview(draft.id()).data();

        assertThat(preview.vacancyId()).isEqualTo(draft.id());
        assertThat(preview.locked()).isFalse();
        assertThat(preview.headcountRequired()).isEqualTo(draft.headcountRequired());
        assertThat(preview.quote().payRate()).isEqualByComparingTo("1200.00");
        assertThat(preview.quote().payableHours()).isEqualByComparingTo("9");
        assertThat(preview.quote().minimumWage().passed()).isTrue();
        assertThat(preview.quote().blocks()).isEmpty();
        assertThat(preview.totalForHeadcount()).isEqualByComparingTo(preview.quote().totals().grandTotal()
                .multiply(BigDecimal.valueOf(preview.headcountRequired())).setScale(2, RoundingMode.HALF_UP));
    }

    @Test
    void costPreview_publishedVacancy_isLocked_andTotalReflectsLiveHeadcountIncreaseAfterPublish() {
        VacancyResponse published = createAndPublishVacancy(new BigDecimal("1200.00"));
        VacancyCostPreviewResponse beforeIncrease = controller.costPreview(published.id()).data();

        UpdateVacancyRequest increaseHeadcount = updateRequest(published, published.designation().id(), published.companyAddressId(),
                published.vacancyType(), published.payRate(), published.headcountRequired() + 3, published.endDate());
        controller.update(published.id(), increaseHeadcount);

        VacancyCostPreviewResponse afterIncrease = controller.costPreview(published.id()).data();

        assertThat(afterIncrease.locked()).isTrue();
        assertThat(afterIncrease.quote().totals().grandTotal()).isEqualByComparingTo(beforeIncrease.quote().totals().grandTotal());
        assertThat(afterIncrease.headcountRequired()).isEqualTo(published.headcountRequired() + 3);
        assertThat(afterIncrease.totalForHeadcount()).isEqualByComparingTo(afterIncrease.quote().totals().grandTotal()
                .multiply(BigDecimal.valueOf(afterIncrease.headcountRequired())).setScale(2, RoundingMode.HALF_UP));
    }

    // ---- delete: DRAFT only -----------------------------------------------------------------------

    @Test
    void delete_allowedWhileDraft_thenDisappearsFromGet() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID designationId = createDesignation(null);
        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, new BigDecimal("650.00"), List.of());
        VacancyResponse draft = controller.create(createRequest).data();

        controller.delete(draft.id());

        assertThatThrownBy(() -> controller.get(draft.id())).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void delete_rejectedOncePublished() {
        VacancyResponse published = createAndPublishVacancy(new BigDecimal("1200.00"));

        assertThatThrownBy(() -> controller.delete(published.id()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("published");
    }

    // ---- vacancy type rules (step 1g, plan §18 AJ-2) -----------------------------------------------

    @Test
    void createRequest_fromAnOldClientStillSendingPayoutFrequency_isReadWithTheFieldIgnored() {
        // Step 1g removed payoutFrequency from the request (the server sets it). The application's JSON mapper ignores
        // a field the request doesn't have, so an old client that still sends one is not refused while it updates.
        String body = """
                {"companyId":"%s","companyAddressId":"%s","designationId":"%s","vacancyType":"DAILY",
                 "headcountRequired":5,"payRate":650.00,"startDate":"2027-01-04","endDate":"2027-02-04",
                 "shiftStartTime":"09:00","shiftEndTime":"18:00","lunchDurationMinutes":30,"lunchPaid":true,
                 "foodProvided":true,"weekOffDays":["SUNDAY"],"overtimeAllowed":false,"payValues":[],
                 "transportSafetyConfirmed":false,"trialPeriodHours":4,"trialPeriodPaid":false,
                 "autoRefillEnabled":true,"payoutFrequency":"WEEKLY"}
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

        CreateVacancyRequest read = jsonMapper.readValue(body, CreateVacancyRequest.class);

        assertThat(read.vacancyType()).isEqualTo(VacancyType.DAILY);
        assertThat(read.trialPeriodHours()).isEqualTo(4);
        assertThat(read.weekOffDays()).containsExactly(DayOfWeek.SUNDAY);
    }

    @Test
    void typeRules_listTheFixedPayoutFrequencyOfEveryType_inTypeOrder() {
        List<VacancyTypeRuleResponse> rules = controller.typeRules().data();

        assertThat(rules).extracting(VacancyTypeRuleResponse::vacancyType, VacancyTypeRuleResponse::payoutFrequency)
                .containsExactly(
                        tuple(VacancyType.SALARY, PayoutFrequency.MONTHLY),
                        tuple(VacancyType.DAILY, PayoutFrequency.DAILY),
                        tuple(VacancyType.HOURLY, PayoutFrequency.DAILY),
                        tuple(VacancyType.PIECE_RATE, PayoutFrequency.DAILY));
    }
}
