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
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateMinimumWageRateRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateSkillCategoryRequest;
import in.anytimework.atwbackend.masterdata.application.DesignationService;
import in.anytimework.atwbackend.masterdata.application.IndustryService;
import in.anytimework.atwbackend.masterdata.application.MinimumWageRateService;
import in.anytimework.atwbackend.masterdata.application.SkillCategoryService;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.LegacyStatutoryRate;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollRateLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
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
import in.anytimework.atwbackend.vacancy.api.admin.dto.UpdateVacancyTypeFieldConfigRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyCostPreviewResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyStatusHistoryResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyTypeFieldConfigResponse;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.VacancyTypeFieldKey;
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
import org.springframework.test.context.ActiveProfiles;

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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * End-to-end coverage for the admin-side vacancy CRUD/lifecycle/field-locking/publish-gate surface
 * against the real local Postgres - mirrors {@code AdminCompanyControllerIntegrationTest}'s style,
 * calling the real, Spring-proxied {@code AdminVacancyController} bean (not raw HTTP) under a
 * super-admin {@code SecurityContext} set up once per test in {@code @BeforeEach} (the super-admin
 * bypass and every {@code vacancy.*} permission gate are proven separately, once, by
 * {@code AdminVacancyAuthorizationIntegrationTest} - this class exists to exercise the actual business
 * behavior, not re-prove the permission gate on every call).
 *
 * <p><strong>{@code payroll_rate} fixture note:</strong>
 * every {@code payroll_rate}/{@code payroll_setting} row this flow needs is globally seeded by
 * {@code V49__payroll.sql} with no deliberately-missing row - there is no "ensure configured" dance
 * needed here any more. This suite reads the real current percentages via {@link PayrollRateLookupService}
 * rather than hardcoding the seeded values, so it stays correct even if those values are ever revised by a
 * later migration.</p>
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
    private MinimumWageRateService minimumWageRateService;
    @Autowired
    private PayrollRateLookupService payrollRateLookup;
    @Autowired
    private PayrollSettingLookup payrollSettingLookup;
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
        minimumWageRateService.create(new CreateMinimumWageRateRequest(stateId, skillCategoryId, minDailyRate, LocalDate.of(2020, 1, 1)));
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

    /** A plain, publishable-shaped DAILY-type draft by default; bonusPercent is left to the caller since only some tests need it set. */
    private CreateVacancyRequest draftRequest(UUID companyId, UUID addressId, UUID designationId, VacancyType vacancyType,
                                               BigDecimal payRate, BigDecimal bonusPercent) {
        LocalDate startDate = LocalDate.now(clock).plusDays(7);
        LocalDate endDate = startDate.plusMonths(6);
        return new CreateVacancyRequest(companyId, addressId, designationId, vacancyType, 5, payRate, startDate, endDate,
                LocalTime.of(9, 0), LocalTime.of(18, 0), 30, true, true, Set.of(DayOfWeek.SUNDAY), false, null, null, null,
                null, bonusPercent, null, false, null, null, false, true, null, null);
    }

    /** Full no-op replacement of `current` except for the six fields a given test actually wants to vary - every other field round-trips through unchanged, so it never trips a lock-tier check by accident. */
    private UpdateVacancyRequest updateRequest(VacancyResponse current, UUID designationId, UUID companyAddressId,
                                                VacancyType vacancyType, BigDecimal payRate, int headcountRequired, LocalDate endDate) {
        return new UpdateVacancyRequest(designationId, companyAddressId, vacancyType, current.shiftStartTime(),
                current.shiftEndTime(), current.lunchDurationMinutes(), current.lunchPaid(), current.foodProvided(),
                current.weekOffDays(), current.overtimeAllowed(), current.overtimeRateMultiplier(), current.overtimeMinimumHours(),
                current.overtimeBase(), current.payoutFrequency(), current.bonusPercent(), current.elAmount(),
                current.transportSafetyConfirmed(), current.startDate(), current.trialPeriodDays(), current.trialPeriodHours(),
                current.trialPeriodPaid(), current.autoRefillEnabled(), current.minimumRating(), current.nightAllowanceAmount(),
                payRate, headcountRequired, endDate);
    }

    /** Builds a company/designation/minimum-wage fixture, creates a DAILY draft above every floor, and publishes it. */
    private VacancyResponse createAndPublishVacancy(BigDecimal payRate, BigDecimal bonusPercent) {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID skillCategoryId = createSkillCategory();
        UUID designationId = createDesignation(skillCategoryId);
        createMinimumWageRate(company.stateId(), skillCategoryId, new BigDecimal("650.00"));
        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, payRate, bonusPercent);
        VacancyResponse draft = controller.create(createRequest).data();
        return controller.publish(draft.id()).data();
    }

    private BigDecimal currentPayrollRate(LegacyStatutoryRate rate) {
        return payrollRateLookup.getRateValue(rate, LocalDate.now(clock));
    }

    private BigDecimal currentSetting(PayrollSettingKey key) {
        return payrollSettingLookup.getNumber(key, LocalDate.now(clock));
    }

    private BigDecimal currentEmployerPfPercent() {
        return currentPayrollRate(LegacyStatutoryRate.EMPLOYER_EPF_PERCENT)
                .add(currentPayrollRate(LegacyStatutoryRate.EMPLOYER_EPS_PERCENT))
                .add(currentPayrollRate(LegacyStatutoryRate.EMPLOYER_EDLI_PERCENT))
                .add(currentPayrollRate(LegacyStatutoryRate.EMPLOYER_PF_ADMIN_PERCENT));
    }

    /** Replicates VacancyCostCalculator's cascading-rounding arithmetic (package-private, unreachable from this test's package) so the publish response's snapshot can be independently verified - DAILY only (the one type this suite's publish tests use), ceiling applied via the real seeded PF_WAGE_CEILING converted into DAILY's own period. */
    private BigDecimal expectedDailyCostBeforeFeeTotal(BigDecimal payRate, BigDecimal bonusPercent, BigDecimal pfPercent,
                                                        BigDecimal esiPercent, BigDecimal gratuityPercent) {
        BigDecimal rate = round(payRate);
        BigDecimal bonus = bonusPercent != null ? round(percentOf(rate, bonusPercent)) : BigDecimal.ZERO;
        BigDecimal standardMonthDays = currentSetting(PayrollSettingKey.SALARY_MIN_WAGE_CHECK_DAYS);
        BigDecimal pfWageCeiling = currentPayrollRate(LegacyStatutoryRate.PF_WAGE_CEILING);
        BigDecimal ceilingInDailyPeriod = pfWageCeiling.divide(standardMonthDays, 10, RoundingMode.HALF_UP);
        BigDecimal pfBase = rate.compareTo(ceilingInDailyPeriod) > 0 ? ceilingInDailyPeriod : rate;
        BigDecimal employerPf = round(percentOf(pfBase, pfPercent));
        BigDecimal employerEsi = round(percentOf(rate, esiPercent));
        BigDecimal gratuity = round(percentOf(rate, gratuityPercent));
        return round(rate.add(bonus).add(employerPf).add(employerEsi).add(gratuity));
    }

    private static BigDecimal percentOf(BigDecimal base, BigDecimal percent) {
        return base.multiply(percent).divide(BigDecimal.valueOf(100), 10, RoundingMode.HALF_UP);
    }

    private static BigDecimal round(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    // ---- create / get ---------------------------------------------------------------------------

    @Test
    void create_thenGet_roundTrips() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID designationId = createDesignation(null);
        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, new BigDecimal("650.00"), new BigDecimal("9.00"));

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
        assertThat(created.minimumWageRateSnapshot()).isNull();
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
                VacancyType.DAILY, new BigDecimal("650.00"), null);
        assertThatThrownBy(() -> controller.create(againstInactive)).isInstanceOf(ValidationException.class);

        CreateVacancyRequest againstUnknown = draftRequest(UUID.randomUUID(), UUID.randomUUID(), designationId,
                VacancyType.DAILY, new BigDecimal("650.00"), null);
        assertThatThrownBy(() -> controller.create(againstUnknown)).isInstanceOf(ValidationException.class);
    }

    // ---- list: status filter ---------------------------------------------------------------------

    @Test
    void list_filtersByStatus() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID designationId = createDesignation(null);
        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, new BigDecimal("650.00"), null);
        VacancyResponse draft = controller.create(createRequest).data();

        PageResponse<VacancyResponse> draftMatches = controller.list(Set.of(VacancyStatus.DRAFT), null, null, null,
                draft.vacancyCode(), PageRequest.of(0, 20)).data();
        assertThat(draftMatches.content()).extracting(VacancyResponse::id).containsExactly(draft.id());

        PageResponse<VacancyResponse> publishedMatches = controller.list(Set.of(VacancyStatus.PUBLISHED), null, null, null,
                draft.vacancyCode(), PageRequest.of(0, 20)).data();
        assertThat(publishedMatches.content()).isEmpty();
    }

    // ---- update while DRAFT: every field freely editable -----------------------------------------

    @Test
    void update_whileDraft_allowsFreelyChangingEveryField() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID designationId = createDesignation(null);
        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, new BigDecimal("650.00"), null);
        VacancyResponse draft = controller.create(createRequest).data();
        UUID newDesignationId = createDesignation(null);

        UpdateVacancyRequest changeEverything = new UpdateVacancyRequest(newDesignationId, draft.companyAddressId(),
                VacancyType.HOURLY, LocalTime.of(10, 0), LocalTime.of(19, 0), 45, false, false,
                Set.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), true, new BigDecimal("1.50"), 8, null, PayoutFrequency.WEEKLY,
                new BigDecimal("8.50"), new BigDecimal("1000.00"), true, draft.startDate(), 15, 3, true, false,
                new BigDecimal("4.0"), new BigDecimal("50.00"), new BigDecimal("400.00"), 3, draft.endDate());

        VacancyResponse updated = controller.update(draft.id(), changeEverything).data();

        assertThat(updated.designation().id()).isEqualTo(newDesignationId);
        assertThat(updated.vacancyType()).isEqualTo(VacancyType.HOURLY);
        assertThat(updated.payRate()).isEqualByComparingTo("400.00");
        assertThat(updated.headcountRequired()).isEqualTo(3);
        assertThat(updated.payoutFrequency()).isEqualTo(PayoutFrequency.WEEKLY);
        assertThat(updated.weekOffDays()).containsExactlyInAnyOrder(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
        assertThat(updated.trialPeriodDays()).isEqualTo(15);
        assertThat(updated.trialPeriodHours()).isEqualTo(3);
        assertThat(updated.overtimeMinimumHours()).isEqualTo(8);
        assertThat(updated.autoRefillEnabled()).isFalse();
        assertThat(updated.status()).isEqualTo(VacancyStatus.DRAFT);
    }

    // ---- publish: the fail-closed cost/compliance gate -------------------------------------------

    @Test
    void publish_succeeds_whenEveryRateIsConfigured_andStampsTheCostPreviewSnapshot() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID skillCategoryId = createSkillCategory();
        UUID designationId = createDesignation(skillCategoryId);
        BigDecimal minDailyRate = new BigDecimal("650.00");
        createMinimumWageRate(company.stateId(), skillCategoryId, minDailyRate);
        BigDecimal bonusFloor = currentSetting(PayrollSettingKey.STATUTORY_MIN_BONUS_PERCENT);
        BigDecimal bonusPercent = bonusFloor.add(BigDecimal.ONE);
        // A generous margin over the floor (not just +50.00 like the PF-disabled test below) - this
        // vacancy ALSO carries a bonusPercent, which the minimum-wage check now subtracts (as its
        // hourly-equivalent) from the comparison base, so a thin margin here could fail the wage-floor
        // check for a reason unrelated to what this test actually verifies (snapshot stamping).
        BigDecimal payRate = minDailyRate.add(new BigDecimal("300.00"));

        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, payRate, bonusPercent);
        VacancyResponse draft = controller.create(createRequest).data();

        VacancyResponse published = controller.publish(draft.id()).data();

        assertThat(published.status()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(published.publishedAt()).isNotNull();
        assertThat(published.minimumWageRateSnapshot()).isEqualByComparingTo(minDailyRate);
        BigDecimal pfPercent = currentEmployerPfPercent();
        BigDecimal esiPercent = currentPayrollRate(LegacyStatutoryRate.EMPLOYER_ESIC_PERCENT);
        BigDecimal gratuityPercent = currentPayrollRate(LegacyStatutoryRate.GRATUITY_PERCENT);
        assertThat(published.costPfPercentUsed()).isEqualByComparingTo(pfPercent);
        assertThat(published.costEsiPercentUsed()).isEqualByComparingTo(esiPercent);
        assertThat(published.costGratuityPercentUsed()).isEqualByComparingTo(gratuityPercent);
        assertThat(published.costBeforeFeePerWorkerSnapshot())
                .isEqualByComparingTo(expectedDailyCostBeforeFeeTotal(payRate, bonusPercent, pfPercent, esiPercent, gratuityPercent));
        assertThat(published.warnings()).isEmpty();

        PageResponse<VacancyStatusHistoryResponse> history = controller.statusHistory(draft.id(), PageRequest.of(0, 10)).data();
        assertThat(history.content()).extracting(VacancyStatusHistoryResponse::toStatus).contains(VacancyStatus.PUBLISHED);
    }

    @Test
    void publish_rejectedWhenPayRateIsBelowTheMinimumWage() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID skillCategoryId = createSkillCategory();
        UUID designationId = createDesignation(skillCategoryId);
        BigDecimal minDailyRate = new BigDecimal("700.00");
        createMinimumWageRate(company.stateId(), skillCategoryId, minDailyRate);
        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, new BigDecimal("500.00"), null);
        VacancyResponse draft = controller.create(createRequest).data();

        assertThatThrownBy(() -> controller.publish(draft.id()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("below the minimum wage");
    }

    @Test
    void publish_designationWithPfDisabled_employerPfExcludedFromSnapshot() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID skillCategoryId = createSkillCategory();
        UUID designationId = createDesignation(skillCategoryId);
        BigDecimal minDailyRate = new BigDecimal("650.00");
        createMinimumWageRate(company.stateId(), skillCategoryId, minDailyRate);
        // EPF Off in force today. The API only schedules future dates, so the row is saved directly.
        UUID epf = statutoryCategories.findAll().stream().filter(c -> c.getCode().equals("EPF")).findFirst()
                .orElseThrow().getId();
        designationSwitches.save(new DesignationStatutorySetting(designationId, epf, false, LocalDate.now(clock),
                "Vacancy integration test"));
        BigDecimal payRate = minDailyRate.add(new BigDecimal("50.00"));
        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, payRate, null);
        VacancyResponse draft = controller.create(createRequest).data();

        VacancyResponse published = controller.publish(draft.id()).data();

        assertThat(published.costPfPercentUsed()).isEqualByComparingTo("0.00");
        BigDecimal esiPercent = currentPayrollRate(LegacyStatutoryRate.EMPLOYER_ESIC_PERCENT);
        assertThat(published.costEsiPercentUsed()).isEqualByComparingTo(esiPercent);
        assertThat(published.costBeforeFeePerWorkerSnapshot())
                .isEqualByComparingTo(expectedDailyCostBeforeFeeTotal(payRate, null, BigDecimal.ZERO, esiPercent,
                        currentPayrollRate(LegacyStatutoryRate.GRATUITY_PERCENT)));
    }

    // ---- update after publish: field locking + directional payRate -------------------------------

    @Test
    void update_afterPublish_rejectsALockedFieldChange_butAllowsPayRateToIncrease() {
        VacancyResponse published = createAndPublishVacancy(new BigDecimal("700.00"), null);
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
        VacancyResponse published = createAndPublishVacancy(new BigDecimal("700.00"), null);
        BigDecimal decreasedPayRate = published.payRate().subtract(new BigDecimal("50.00"));

        UpdateVacancyRequest decreasesPayRate = updateRequest(published, published.designation().id(), published.companyAddressId(),
                published.vacancyType(), decreasedPayRate, published.headcountRequired(), published.endDate());

        assertThatThrownBy(() -> controller.update(published.id(), decreasesPayRate))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("payRate");
    }

    // ---- cost preview: live, headcount-multiplied, DRAFT vs PUBLISHED -----------------------------

    @Test
    void costPreview_draftVacancy_returnsLiveBreakdownAndHeadcountMultipliedGrandTotal() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID designationId = createDesignation(null);
        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, new BigDecimal("650.00"), null);
        VacancyResponse draft = controller.create(createRequest).data();

        VacancyCostPreviewResponse preview = controller.costPreview(draft.id()).data();

        assertThat(preview.vacancyId()).isEqualTo(draft.id());
        assertThat(preview.headcountRequired()).isEqualTo(draft.headcountRequired());
        assertThat(preview.rate()).isEqualByComparingTo("650.00");
        assertThat(preview.grandTotal()).isEqualByComparingTo(
                preview.perWorkerSubtotal().multiply(BigDecimal.valueOf(preview.headcountRequired())).setScale(2, RoundingMode.HALF_UP));
    }

    @Test
    void costPreview_publishedVacancy_grandTotalReflectsLiveHeadcountIncreaseAfterPublish() {
        VacancyResponse published = createAndPublishVacancy(new BigDecimal("700.00"), null);
        VacancyCostPreviewResponse beforeIncrease = controller.costPreview(published.id()).data();

        UpdateVacancyRequest increaseHeadcount = updateRequest(published, published.designation().id(), published.companyAddressId(),
                published.vacancyType(), published.payRate(), published.headcountRequired() + 3, published.endDate());
        controller.update(published.id(), increaseHeadcount);

        VacancyCostPreviewResponse afterIncrease = controller.costPreview(published.id()).data();

        assertThat(afterIncrease.perWorkerSubtotal()).isEqualByComparingTo(beforeIncrease.perWorkerSubtotal());
        assertThat(afterIncrease.headcountRequired()).isEqualTo(published.headcountRequired() + 3);
        assertThat(afterIncrease.grandTotal()).isEqualByComparingTo(
                afterIncrease.perWorkerSubtotal().multiply(BigDecimal.valueOf(afterIncrease.headcountRequired())).setScale(2, RoundingMode.HALF_UP));
    }

    // ---- delete: DRAFT only -----------------------------------------------------------------------

    @Test
    void delete_allowedWhileDraft_thenDisappearsFromGet() {
        CompanyFixture company = createActiveCompanyWithAddress();
        UUID designationId = createDesignation(null);
        CreateVacancyRequest createRequest = draftRequest(company.companyId(), company.addressId(), designationId,
                VacancyType.DAILY, new BigDecimal("650.00"), null);
        VacancyResponse draft = controller.create(createRequest).data();

        controller.delete(draft.id());

        assertThatThrownBy(() -> controller.get(draft.id())).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void delete_rejectedOncePublished() {
        VacancyResponse published = createAndPublishVacancy(new BigDecimal("700.00"), null);

        assertThatThrownBy(() -> controller.delete(published.id()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("published");
    }

    // ---- vacancy-type dynamic field configuration ------------------------------------------------

    @Test
    void typeFieldConfig_listAndUpsert_roundTrips() {
        List<VacancyTypeFieldConfigResponse> all = controller.listFieldConfig().data();
        assertThat(all).hasSize(32); // 4 types x 8 keys (OVERTIME_TERMS, BONUS_PERCENT, EL_AMOUNT,
        // PAYOUT_FREQUENCY, NIGHT_ALLOWANCE, TRIAL_PERIOD, WEEK_OFF_DAYS, LUNCH_TERMS)

        // This suite runs against a long-lived, never-reset shared database (see this class's own
        // Javadoc) - vacancy_type_field_config is migration-seeded reference data the frontend reads,
        // not a fixture this test owns, so the DAILY/BONUS_PERCENT row's original visible/defaultValue
        // must be restored afterward rather than left permanently mutated for every later run.
        VacancyTypeFieldConfigResponse original = all.stream()
                .filter(c -> c.vacancyType() == VacancyType.DAILY && c.fieldKey() == VacancyTypeFieldKey.BONUS_PERCENT)
                .findFirst().orElseThrow();
        try {
            VacancyTypeFieldConfigResponse updated = controller.updateFieldConfig(VacancyType.DAILY, VacancyTypeFieldKey.BONUS_PERCENT,
                    new UpdateVacancyTypeFieldConfigRequest(false, "5.00")).data();
            assertThat(updated.visible()).isFalse();
            assertThat(updated.defaultValue()).isEqualTo("5.00");

            List<VacancyTypeFieldConfigResponse> afterUpdate = controller.listFieldConfig().data();
            VacancyTypeFieldConfigResponse found = afterUpdate.stream()
                    .filter(c -> c.vacancyType() == VacancyType.DAILY && c.fieldKey() == VacancyTypeFieldKey.BONUS_PERCENT)
                    .findFirst().orElseThrow();
            assertThat(found.visible()).isFalse();
            assertThat(found.defaultValue()).isEqualTo("5.00");
        } finally {
            controller.updateFieldConfig(VacancyType.DAILY, VacancyTypeFieldKey.BONUS_PERCENT,
                    new UpdateVacancyTypeFieldConfigRequest(original.visible(), original.defaultValue()));
        }
    }

    @Test
    void typeFieldConfig_nightAllowance_isHiddenForEveryType() {
        List<VacancyTypeFieldConfigResponse> all = controller.listFieldConfig().data();

        assertThat(all.stream().filter(c -> c.fieldKey() == VacancyTypeFieldKey.NIGHT_ALLOWANCE))
                .allSatisfy(c -> assertThat(c.visible()).isFalse());
    }

    @Test
    void typeFieldConfig_weekOffDays_visibleOnlyForSalary() {
        List<VacancyTypeFieldConfigResponse> all = controller.listFieldConfig().data();

        assertThat(all.stream().filter(c -> c.fieldKey() == VacancyTypeFieldKey.WEEK_OFF_DAYS))
                .allSatisfy(c -> assertThat(c.visible()).isEqualTo(c.vacancyType() == VacancyType.SALARY));
    }

    @Test
    void typeFieldConfig_overtimeTerms_visibleOnlyForSalaryAndDaily() {
        List<VacancyTypeFieldConfigResponse> all = controller.listFieldConfig().data();

        assertThat(all.stream().filter(c -> c.fieldKey() == VacancyTypeFieldKey.OVERTIME_TERMS))
                .allSatisfy(c -> assertThat(c.visible())
                        .isEqualTo(c.vacancyType() == VacancyType.SALARY || c.vacancyType() == VacancyType.DAILY));
    }

    @Test
    void typeFieldConfig_lunchTerms_visibleOnlyForHourly() {
        List<VacancyTypeFieldConfigResponse> all = controller.listFieldConfig().data();

        assertThat(all.stream().filter(c -> c.fieldKey() == VacancyTypeFieldKey.LUNCH_TERMS))
                .allSatisfy(c -> assertThat(c.visible()).isEqualTo(c.vacancyType() == VacancyType.HOURLY));
    }
}
