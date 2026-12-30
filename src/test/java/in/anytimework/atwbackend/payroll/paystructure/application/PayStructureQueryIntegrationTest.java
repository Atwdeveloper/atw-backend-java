package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.AdminPayStructureController;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.BaseCandidateResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureDraftResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureFormRulesResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureRevisionRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureSummaryResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionSummaryResponse;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionState;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.ALLOWANCE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.BALANCE_OF_PAY_RATE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.BASIC_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.CANCELLATION_COMPENSATION;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.EARNED_LEAVE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.FESTIVAL_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.NIGHT_ALLOWANCE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.OTHER_BENEFIT;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.OVERTIME_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.STATUTORY_BONUS;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.WEEK_OFF_WORK_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.DAILY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.HOURLY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.PIECE_RATE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.SALARY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The Pay Structure reads (#1-#4) against the V69 seeds in {@code atw_test}, through the real, Spring-proxied
 * controller under a simulated Super Admin. {@code @Transactional}: every test rolls back, so each one sees exactly
 * the seeds (and its own draft, when it starts one).
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PayStructureQueryIntegrationTest {

    private static final LocalDate SEED_DATE = LocalDate.of(2026, 1, 1);
    private static final String SEED_NOTE = "Seeded from the spec (§2.1, §2.3, §3.1)";
    private static final String DAY_PAY_BASE = "Basic Pay + House Rent Allowance + Conveyance Allowance";

    @Autowired
    private AdminPayStructureController controller;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private Clock clock;
    @Autowired
    private JsonMapper jsonMapper;

    private UUID superAdmin;

    @BeforeEach
    void createSuperAdmin() {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        superAdmin = adminUsers.save(new AdminUser("pay-structure-query-" + unique,
                "pay-structure-query-" + unique + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false)).getId();
    }

    /** Copied from {@code StatutoryAuthorizationIntegrationTest.actingAs}: a Super Admin JWT in the SecurityContext. */
    private <T> T asSuperAdmin(Supplier<T> action) {
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .claim("sub", superAdmin.toString())
                .claim("super_admin", true)
                .claim("authorities", List.of("SUPER_ADMIN"))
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

    private List<PayStructureSummaryResponse> list() {
        return asSuperAdmin(() -> controller.list().data());
    }

    private PayStructureSummaryResponse structure(PayStructureType type) {
        return list().stream().filter(s -> s.vacancyType() == type).findFirst().orElseThrow();
    }

    private PayStructureVersionResponse inForceVersion(PayStructureType type) {
        PayStructureSummaryResponse s = structure(type);
        return asSuperAdmin(() -> controller.version(s.id(), s.inForce().versionId()).data());
    }

    private PayStructureFormRulesResponse formRules(PayStructureType type) {
        return asSuperAdmin(() -> controller.formRules(type).data());
    }

    private static PayStructureVersionResponse.Component component(PayStructureVersionResponse v, ComponentKind kind) {
        return v.sections().stream().flatMap(s -> s.components().stream()).filter(c -> c.kind() == kind).findFirst()
                .orElseThrow();
    }

    private static List<String> names(List<BaseCandidateResponse> candidates) {
        return candidates.stream().map(BaseCandidateResponse::label).toList();
    }

    // ================================================================================================== #1 list

    @Test
    void list_isTheFourSeedsInTypeOrder_eachWithItsRevision_v1InForceFromTheFirstOfJanuary_andNoDraft() {
        List<PayStructureSummaryResponse> rows = list();

        assertThat(rows).extracting(PayStructureSummaryResponse::vacancyType, PayStructureSummaryResponse::label,
                PayStructureSummaryResponse::name, PayStructureSummaryResponse::rateUnit).containsExactly(
                tuple(SALARY, "Salary", "Salary", "month"),
                tuple(DAILY, "Daily", "Daily", "day"),
                tuple(HOURLY, "Hourly", "Hourly", "hour"),
                tuple(PIECE_RATE, "Piece Rate", "Piece Rate", "piece"));
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.revision()).as("nothing has changed the seeds yet").isZero();
            assertThat(row.inForce().versionNo()).isEqualTo(1);
            assertThat(row.inForce().effectiveFrom()).isEqualTo(SEED_DATE);
            assertThat(row.upcoming()).isEmpty();
            assertThat(row.draft()).isNull();
            assertThat(row.lastChangedBy()).isEqualTo(ActorRef.SYSTEM);
            assertThat(row.lastChangedAt()).isNotNull();
            assertThat(row.message()).isNull();
        });
    }

    @Test
    void list_showsTheDraft_andTheNewRevision_afterAStart() {
        PayStructureSummaryResponse daily = structure(DAILY);

        asSuperAdmin(() -> controller.startDraft(daily.id(), new PayStructureRevisionRequest(daily.revision())));

        PayStructureSummaryResponse after = structure(DAILY);
        assertThat(after.revision()).isEqualTo(daily.revision() + 1);
        assertThat(after.draft().versionNo()).isEqualTo(2);
        assertThat(after.draft().createdBy()).isEqualTo(new ActorRef(superAdmin, "Setup Actor", ActorType.ADMIN));
        assertThat(after.lastChangedBy()).isEqualTo(new ActorRef(superAdmin, "Setup Actor", ActorType.ADMIN));
        assertThat(after.inForce().versionNo()).isEqualTo(1);
        assertThat(structure(SALARY).draft()).isNull();
    }

    // ================================================================================================== #3 versions

    @Test
    void versions_ofASeed_isV1_activeAndInForce_activatedBySystem_withTheSeedNote() {
        PayStructureSummaryResponse daily = structure(DAILY);

        List<PayStructureVersionSummaryResponse> versions = asSuperAdmin(() -> controller.versions(daily.id()).data());

        assertThat(versions).singleElement().satisfies(v -> {
            assertThat(v.versionNo()).isEqualTo(1);
            assertThat(v.state()).isEqualTo(PayStructureVersionState.ACTIVE);
            assertThat(v.effectiveFrom()).isEqualTo(SEED_DATE);
            assertThat(v.inForce()).isTrue();
            assertThat(v.upcoming()).isFalse();
            assertThat(v.activatedBy()).isEqualTo(ActorRef.SYSTEM);
            assertThat(v.note()).isEqualTo(SEED_NOTE);
            assertThat(v.createdBy()).isEqualTo(ActorRef.SYSTEM);
        });
    }

    @Test
    void versions_listTheDraftFirst_newestFirst() {
        PayStructureSummaryResponse hourly = structure(HOURLY);
        asSuperAdmin(() -> controller.startDraft(hourly.id(), new PayStructureRevisionRequest(hourly.revision())));

        List<PayStructureVersionSummaryResponse> versions = asSuperAdmin(() -> controller.versions(hourly.id()).data());

        assertThat(versions).extracting(PayStructureVersionSummaryResponse::versionNo,
                PayStructureVersionSummaryResponse::state, PayStructureVersionSummaryResponse::inForce)
                .containsExactly(tuple(2, PayStructureVersionState.DRAFT, false),
                        tuple(1, PayStructureVersionState.ACTIVE, true));
        assertThat(versions.get(0).activatedBy()).isNull();
        assertThat(versions.get(0).effectiveFrom()).isNull();
        assertThat(versions.get(0).createdBy()).isEqualTo(new ActorRef(superAdmin, "Setup Actor", ActorType.ADMIN));
    }

    @Test
    void versions_andVersion_ofAnUnknownStructureOrAnotherStructuresVersion_areNotFound() {
        PayStructureSummaryResponse daily = structure(DAILY);
        PayStructureSummaryResponse salary = structure(SALARY);

        asSuperAdmin(() -> {
            assertThatThrownBy(() -> controller.versions(UUID.randomUUID()))
                    .isInstanceOf(ResourceNotFoundException.class).hasMessage("Pay Structure not found.");
            assertThatThrownBy(() -> controller.version(daily.id(), salary.inForce().versionId()))
                    .isInstanceOf(ResourceNotFoundException.class).hasMessage("Pay Structure version not found.");
            return null;
        });
    }

    // ================================================================================================== #4 one version

    @ParameterizedTest
    @EnumSource(PayStructureType.class)
    void version_ofEverySeed_hasTheThreeSectionsInOrder_theHeader_andTheStatutoryFooter(PayStructureType type) {
        PayStructureSummaryResponse s = structure(type);
        PayStructureVersionResponse v = inForceVersion(type);

        assertThat(v.structureId()).isEqualTo(s.id());
        assertThat(v.vacancyType()).isEqualTo(type);
        assertThat(v.versionNo()).isEqualTo(1);
        assertThat(v.state()).isEqualTo(PayStructureVersionState.ACTIVE);
        assertThat(v.effectiveFrom()).isEqualTo(SEED_DATE);
        assertThat(v.inForce()).isTrue();
        assertThat(v.upcoming()).isFalse();
        assertThat(v.activatedBy()).isEqualTo(ActorRef.SYSTEM);
        assertThat(v.note()).isEqualTo(SEED_NOTE);
        assertThat(v.revision()).isEqualTo(s.revision());
        assertThat(v.checks()).as("only drafts carry the rule check").isNull();

        assertThat(v.sections()).extracting(PayStructureVersionResponse.Section::code,
                PayStructureVersionResponse.Section::title).containsExactly(
                tuple(PaySection.PAY_RATE_BREAKUP, "1) Pay Rate Breakup"),
                tuple(PaySection.BENEFITS, "2) Benefits"),
                tuple(PaySection.EXTRA_PAY, "3) Extra Pay"));
        assertThat(v.sections().get(0).components()).extracting(PayStructureVersionResponse.Component::name)
                .containsExactly("Basic Pay", "House Rent Allowance", "Conveyance Allowance");
        assertThat(v.sections().get(1).components()).extracting(PayStructureVersionResponse.Component::name)
                .containsExactly("Bonus", "Earned Leave");
        assertThat(v.sections().get(2).components()).extracting(PayStructureVersionResponse.Component::name)
                .containsExactlyElementsOf(type == PIECE_RATE
                        ? List.of("Night Allowance", "Week-off Work Pay", "Festival Pay", "Cancellation Compensation")
                        : List.of("Overtime Pay", "Night Allowance", "Week-off Work Pay", "Festival Pay",
                        "Cancellation Compensation"));
        assertThat(v.sections().get(2).pctUse()).as("the 100% bar is on Breakup and Benefits only").isNull();
        assertThat(v.sections()).flatExtracting(PayStructureVersionResponse.Section::components)
                .allSatisfy(c -> {
                    assertThat(c.canDelete()).as("an ACTIVE version has no delete").isFalse();
                    assertThat(c.draftChange()).isNull();
                });

        // The footer: the switch row in tab order, and "Statutory in words".
        assertThat(v.statutoryCategories()).extracting(PayStructureVersionResponse.StatutorySwitch::code,
                PayStructureVersionResponse.StatutorySwitch::enabled,
                PayStructureVersionResponse.StatutorySwitch::activeInLaw).containsExactly(
                tuple("EPF", true, true), tuple("ESIC", true, true), tuple("GRATUITY", true, true));
        assertThat(v.statutoryHeading()).isEqualTo("Statutory in words, for " + type.label());
        String allOn = "all on: Basic Pay + Week-off Work Pay + Festival Pay (+ 50% add-back)";
        assertThat(v.statutoryText()).extracting(PayStructureVersionResponse.StatWords::text,
                PayStructureVersionResponse.StatWords::allOn).containsExactly(
                tuple("EPF: Employee PF 12% (Worker, ceiling ₹15,000) · Employer EPF 3.67% (Company) · Employer EPS "
                        + "8.33% (Company, from age 58 → Employer EPF) · EDLI 0.5% (Company) · Admin Charges 0.5% "
                        + "(Company)", allOn),
                tuple("ESIC: Employee ESIC 0.75% (Worker) · Employer ESIC 3.25% (Company)", allOn),
                tuple("Gratuity: Gratuity 4.81% (Company)", allOn));
        assertThat(v.statutoryText()).extracting(PayStructureVersionResponse.StatWords::statutoryCategoryId)
                .containsExactlyElementsOf(v.statutoryCategories().stream()
                        .map(PayStructureVersionResponse.StatutorySwitch::statutoryCategoryId).toList());
        assertThat(component(v, BASIC_PAY).statutoryCategoryIds()).as("ticks in tab order")
                .containsExactlyElementsOf(v.statutoryCategories().stream()
                        .map(PayStructureVersionResponse.StatutorySwitch::statutoryCategoryId).toList());
    }

    @Test
    void version_ofTheDailySeed_hasThe100PercentCheck_theFormulas_theLimits_andTheRuleShorts() {
        PayStructureVersionResponse v = inForceVersion(DAILY);

        assertThat(v.sections().get(0).pctUse().used()).isEqualByComparingTo("81.665");
        assertThat(v.sections().get(0).pctUse().balance()).isEqualByComparingTo("18.335");
        assertThat(v.sections().get(0).pctUse().over()).isFalse();
        assertThat(v.sections().get(0).pctUse().balanceName()).isEqualTo("Conveyance Allowance");
        assertThat(v.sections().get(1).pctUse().used()).isEqualByComparingTo("81.665");

        assertThat(v.sections()).flatExtracting(PayStructureVersionResponse.Section::components)
                .extracting(PayStructureVersionResponse.Component::name, PayStructureVersionResponse.Component::formulaText,
                        PayStructureVersionResponse.Component::limitsText)
                .containsExactly(
                        tuple("Basic Pay", "50% of Pay Rate, never below minimum wage", "—"),
                        tuple("House Rent Allowance", "50% of Basic Pay, limited to what is left", "—"),
                        tuple("Conveyance Allowance", "Whatever is left of the Pay Rate (always last)", "—"),
                        tuple("Bonus", "8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival "
                                + "Pay (on top, when paid)", "8.33% · fixed · hidden"),
                        tuple("Earned Leave", "5% of Basic Pay", "5% · fixed · hidden"),
                        tuple("Overtime Pay", "2 × hourly rate of Basic Pay, per overtime hour, starts after 1 h",
                                "1× – 3× · default 2× · starts after 0–4 h (default 1)"),
                        tuple("Night Allowance", "₹0 per night shift", "₹0 · fixed · hidden · per night shift"),
                        tuple("Week-off Work Pay", "1 × day pay (" + DAY_PAY_BASE + "), per week-off day",
                                "1× · fixed · hidden"),
                        tuple("Festival Pay", "(multiplier − 1) × day pay (" + DAY_PAY_BASE + "); multiplier from the "
                                + "company’s festival, per festival day", "1× – 3× · set per festival by the company"),
                        tuple("Cancellation Compensation", "% of each booked worker’s one-day wage, by notice window "
                                + "(Payroll Settings → Cancellation)", "From Payroll Settings → Cancellation"));

        assertThat(component(v, BASIC_PAY).ruleShort())
                .isEqualTo("Never below minimum wage; shrinks on a low-earning day; always active.");
        assertThat(component(v, ALLOWANCE).ruleShort()).isNull();
        assertThat(component(v, BALANCE_OF_PAY_RATE).ruleShort())
                .isEqualTo("Takes whatever is left; always last and active; no method.");
        assertThat(component(v, OVERTIME_PAY).ruleShort()).isEqualTo("Per approved overtime hour; below the legal "
                + "minimum multiplier the company sees a warning.");
        assertThat(component(v, CANCELLATION_COMPENSATION).ruleShort())
                .isEqualTo("Not wages; its numbers come from Payroll Settings → Cancellation.");

        PayStructureVersionResponse.Component basic = component(v, BASIC_PAY);
        assertThat(basic.builtIn()).isTrue();
        assertThat(basic.canBeInactive()).isFalse();
        assertThat(basic.methodLabel()).isEqualTo("% of Pay Rate");
        assertThat(basic.unitText()).isEqualTo("(%)");
        assertThat(component(v, STATUTORY_BONUS).baseComponents())
                .extracting(PayStructureVersionResponse.BaseRef::name)
                .containsExactly("Basic Pay", "Week-off Work Pay", "Festival Pay");
        assertThat(component(v, NIGHT_ALLOWANCE).unitText()).isEqualTo("(₹ per night shift)");
        assertThat(component(v, NIGHT_ALLOWANCE).event().label()).isEqualTo("Night shift");
        assertThat(component(v, OVERTIME_PAY).startsAfterHours())
                .isEqualTo(new PayStructureVersionResponse.StartsAfterHours(1, 0, 4));
        assertThat(component(v, FESTIVAL_PAY).unitText()).isEqualTo("(×)");
        assertThat(component(v, WEEK_OFF_WORK_PAY).canBeInactive()).isTrue();
        assertThat(v.fixedValuesNote()).isEqualTo("Fixed values (lower = upper), so hidden from companies and used "
                + "silently: Bonus 8.33% · Earned Leave 5% · Night Allowance ₹0 · Week-off Work Pay 1×");
    }

    @Test
    void version_ofTheSalarySeed_uses75Percent_andItsOwnBenefitFormulas() {
        PayStructureVersionResponse v = inForceVersion(SALARY);

        assertThat(v.sections().get(0).pctUse().used()).isEqualByComparingTo("75");
        assertThat(v.sections().get(0).pctUse().balance()).isEqualByComparingTo("25");
        assertThat(component(v, STATUTORY_BONUS).formulaText())
                .isEqualTo("8.33% of Basic Pay + Week-off Work Pay + Festival Pay");
        assertThat(component(v, STATUTORY_BONUS).limitsText()).isEqualTo("8.33% – 20% · default 8.33%");
        assertThat(component(v, EARNED_LEAVE).formulaText())
                .isEqualTo("1.25 days of pay a month (pay ÷ days in month)");
        assertThat(component(v, EARNED_LEAVE).limitsText()).isEqualTo("1.25 days – 3 days · default 1.25 days");
        assertThat(component(v, EARNED_LEAVE).unitText()).isEqualTo("(days a month)");
        assertThat(v.fixedValuesNote()).isEqualTo("Fixed values (lower = upper), so hidden from companies and used "
                + "silently: Night Allowance ₹0 · Week-off Work Pay 1×");
    }

    // ================================================================================================== JSON

    @Test
    void responses_serialiseWithTheApplicationsJsonMapper_leavingEmptyFieldsOut() {
        PayStructureSummaryResponse daily = structure(DAILY);

        String list = jsonMapper.writeValueAsString(asSuperAdmin(() -> controller.list()));
        String rules = jsonMapper.writeValueAsString(asSuperAdmin(() -> controller.formRules(DAILY)));
        String version = jsonMapper.writeValueAsString(asSuperAdmin(() ->
                controller.version(daily.id(), daily.inForce().versionId())));

        assertThat(list).contains("\"vacancyType\":\"SALARY\"", "\"revision\":0", "\"inForce\":{")
                .doesNotContain("\"draft\"", "\"message\"");
        assertThat(rules).contains("\"legalLimits\":[", "\"valueMax\":{", "\"tryIt\":{")
                .doesNotContain("\"cancellation\"", "\"draft\"");
        assertThat(version).contains("\"formulaText\":\"50% of Pay Rate, never below minimum wage\"",
                "\"statutoryHeading\":\"Statutory in words, for Daily\"").doesNotContain("\"checks\"");
    }

    // ================================================================================================== #2 form rules

    @ParameterizedTest
    @EnumSource(PayStructureType.class)
    void formRules_ofEveryType_carryTheMethodsLimitsTryItAndTheLockToken(PayStructureType type) {
        PayStructureSummaryResponse s = structure(type);
        PayStructureFormRulesResponse rules = formRules(type);

        assertThat(rules.asOf()).isEqualTo(LocalDate.now(clock));
        assertThat(rules.vacancyType()).isEqualTo(type);
        assertThat(rules.label()).isEqualTo(type.label());
        assertThat(rules.structureId()).isEqualTo(s.id());
        assertThat(rules.revision()).isEqualTo(s.revision());
        assertThat(rules.draft()).as("no draft yet").isNull();
        assertThat(rules.cancellation()).as("step 1c").isNull();

        // Sections and kinds: both method lists, so the dialog never hardcodes one.
        assertThat(rules.sections()).extracting(PayStructureFormRulesResponse.SectionRule::code,
                PayStructureFormRulesResponse.SectionRule::namePlaceholder).containsExactly(
                tuple(PaySection.PAY_RATE_BREAKUP, "e.g. Shift Allowance"),
                tuple(PaySection.BENEFITS, "e.g. Attendance Benefit"),
                tuple(PaySection.EXTRA_PAY, "e.g. Site Allowance"));
        assertThat(rules.kinds()).hasSize(ComponentKind.values().length);
        Map<ComponentKind, PayStructureFormRulesResponse.KindRule> kinds = rules.kinds().stream()
                .collect(java.util.stream.Collectors.toMap(PayStructureFormRulesResponse.KindRule::kind, k -> k));
        assertThat(kinds.get(OTHER_BENEFIT).methodsNotIncluded()).containsExactly(CalculationMethod.PCT_OF_COMPONENTS,
                CalculationMethod.DAYS_OF_PAY, CalculationMethod.FLAT_AMOUNT);
        assertThat(kinds.get(OTHER_BENEFIT).methodsIncluded()).containsExactly(CalculationMethod.PCT_OF_COMPONENTS);
        assertThat(kinds.get(EARNED_LEAVE).methodsNotIncluded())
                .containsExactly(CalculationMethod.PCT_OF_COMPONENTS, CalculationMethod.DAYS_OF_PAY);
        assertThat(kinds.get(EARNED_LEAVE).methodsIncluded()).containsExactly(CalculationMethod.PCT_OF_COMPONENTS);
        assertThat(kinds.get(ALLOWANCE).methodsNotIncluded()).as("outside Benefits Included changes nothing")
                .isEqualTo(kinds.get(ALLOWANCE).methodsIncluded())
                .containsExactly(CalculationMethod.PCT_OF_PAY_RATE, CalculationMethod.PCT_OF_COMPONENTS);
        assertThat(kinds.get(BALANCE_OF_PAY_RATE).methodsNotIncluded()).isEmpty();
        assertThat(kinds.get(BASIC_PAY).canBeInactive()).isFalse();
        assertThat(kinds.get(BASIC_PAY).cannotBeInactiveTitle()).isEqualTo("Basic Pay is always needed");
        assertThat(kinds.get(STATUTORY_BONUS).canBeInactive()).as("§18 AJ-4").isFalse();
        assertThat(kinds.get(STATUTORY_BONUS).cannotBeInactiveTitle()).isEqualTo("Bonus is always paid");
        assertThat(kinds.get(EARNED_LEAVE).canBeInactive()).as("§18 AJ-4").isFalse();
        assertThat(kinds.get(EARNED_LEAVE).cannotBeInactiveTitle()).isEqualTo("Earned Leave is always paid");
        assertThat(kinds.get(CANCELLATION_COMPENSATION).canBeInactive()).as("§18 BB-11").isFalse();
        assertThat(kinds.get(CANCELLATION_COMPENSATION).cannotBeInactiveTitle())
                .isEqualTo("Cancellation Compensation is always charged");
        assertThat(kinds.get(STATUTORY_BONUS).ceilingLabel()).contains("max(₹7,000, minimum wage × days in month)");
        assertThat(kinds.get(OVERTIME_PAY).availableForType()).isEqualTo(type != PIECE_RATE);
        assertThat(kinds.get(OVERTIME_PAY).hasStartsAfter()).isTrue();
        assertThat(kinds.get(CANCELLATION_COMPENSATION).ticksLocked()).isTrue();
        assertThat(kinds.get(ALLOWANCE).baseHint()).isEqualTo(PayStructureViewAssembler.BASE_HINT);
        assertThat(kinds.get(OVERTIME_PAY).baseHint()).isEqualTo(PayStructureViewAssembler.OVERTIME_BASE_HINT);
        assertThat(kinds.get(NIGHT_ALLOWANCE).baseHint()).as("its Multiple of Rate needs a base")
                .isEqualTo(PayStructureViewAssembler.BASE_HINT);
        assertThat(kinds.get(CANCELLATION_COMPENSATION).baseHint()).as("no method, so no base").isNull();

        // Legal limits in force today, each from 01-Jan-2026, with no change scheduled.
        assertThat(rules.legalLimits()).extracting(PayStructureFormRulesResponse.LegalLimit::key,
                PayStructureFormRulesResponse.LegalLimit::label, PayStructureFormRulesResponse.LegalLimit::unit,
                PayStructureFormRulesResponse.LegalLimit::effectiveFrom).containsExactly(
                tuple("STATUTORY_MIN_BONUS_PERCENT", "Bonus legal minimum", "%", SEED_DATE),
                tuple("BONUS_BASE_CEILING", "Bonus base ceiling", "₹", SEED_DATE),
                tuple("STATUTORY_MIN_OVERTIME_MULTIPLIER", "Overtime legal minimum multiplier", "×", SEED_DATE),
                tuple("STATUTORY_MIN_EL_DAYS_SALARY", "EL floor (Salary)", "days a month", SEED_DATE));
        assertThat(rules.legalLimits()).extracting(PayStructureFormRulesResponse.LegalLimit::value)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("8.33"), new BigDecimal("7000"), new BigDecimal("2"),
                        new BigDecimal("1.25"));
        assertThat(rules.legalLimits()).allSatisfy(l -> {
            assertThat(l.nextValue()).isNull();
            assertThat(l.nextEffectiveFrom()).isNull();
        });

        // Input limits.
        PayStructureFormRulesResponse.FieldLimits limits = rules.fieldLimits();
        assertThat(limits.nameMaxLength()).isEqualTo(100);
        assertThat(limits.valueMaxDecimals()).isEqualTo(4);
        assertThat(limits.valueMin()).isEqualByComparingTo("0");
        assertThat(limits.valueMax().get(CalculationMethod.PCT_OF_PAY_RATE)).isEqualByComparingTo("100");
        assertThat(limits.valueMax().get(CalculationMethod.PCT_OF_COMPONENTS)).isEqualByComparingTo("1000");
        assertThat(limits.valueMax().get(CalculationMethod.MULTIPLE_OF_RATE)).isEqualByComparingTo("10");
        assertThat(limits.valueMax().get(CalculationMethod.FLAT_AMOUNT)).isEqualByComparingTo("1000000");
        assertThat(limits.valueMax().get(CalculationMethod.DAYS_OF_PAY)).isEqualByComparingTo("31");
        assertThat(limits.startsAfterMinHours()).isZero();
        assertThat(limits.startsAfterMaxHours()).isEqualTo(24);
        assertThat(limits.startsAfterWholeHours()).isTrue();
        assertThat(limits.startsAfterDefaults()).isEqualTo(new PayStructureVersionResponse.StartsAfterHours(1, 0, 4));

        // The statutory categories, each active today and so switchable.
        assertThat(rules.statutoryCategories()).extracting(PayStructureFormRulesResponse.StatutoryCategory::code,
                PayStructureFormRulesResponse.StatutoryCategory::activeInLawToday,
                PayStructureFormRulesResponse.StatutoryCategory::activeFrom,
                PayStructureFormRulesResponse.StatutoryCategory::canBeSwitchedOn).containsExactly(
                tuple("EPF", true, SEED_DATE, true), tuple("ESIC", true, SEED_DATE, true),
                tuple("GRATUITY", true, SEED_DATE, true));

        // Try it: the type's own inputs first, then the shared ones; the values it assumes.
        List<String> keys = rules.tryIt().fields().stream().map(PayStructureFormRulesResponse.TryItField::key).toList();
        List<String> own = switch (type) {
            case SALARY -> List.of("payRate", "daysInMonth", "workedShifts");
            case DAILY, HOURLY -> List.of("payRate", "hours", "daysInMonth");
            case PIECE_RATE -> List.of("units", "payRate", "hours", "daysInMonth");
        };
        assertThat(keys.subList(0, own.size())).containsExactlyElementsOf(own);
        assertThat(keys.subList(own.size(), keys.size())).containsExactly("minimumDailyWage", "workerAge",
                "employeePfAlreadyThisMonth", "esicEligible", "nightShift");
        assertThat(rules.tryIt().fields()).filteredOn(f -> f.key().equals("minimumDailyWage")).singleElement()
                .satisfies(f -> assertThat(f.defaultValue()).isEqualByComparingTo("283"));
        assertThat(rules.tryIt().fields()).filteredOn(f -> f.key().equals("esicEligible")).singleElement()
                .satisfies(f -> {
                    assertThat(f.inputType()).isEqualTo("CHECKBOX");
                    assertThat(f.defaultChecked()).isTrue();
                });
        assertThat(rules.tryIt().assumptions()).extracting(PayStructureFormRulesResponse.Assumption::label,
                PayStructureFormRulesResponse.Assumption::value).containsExactly(
                tuple("Minimum-wage top-up for Piece Rate", "Off"),
                tuple("Bonus & EL payout: Daily / Hourly / Piece", "With each credit"),
                tuple("Bonus & EL payout: Salary", "Into the fund"),
                tuple("Service fee 8% (billing, example slab)", "8%"));
        assertThat(rules.tryIt().assumptions().subList(0, 3)).allSatisfy(a ->
                assertThat(a.note()).isEqualTo("Payroll Settings on " + PayText.date(LocalDate.now(clock))));
    }

    @Test
    void formRules_ofDaily_carryTheDraftsBaseCandidates_onceADraftExists() {
        PayStructureSummaryResponse daily = structure(DAILY);
        assertThat(formRules(DAILY).draft()).isNull();

        PayStructureDraftResponse started = asSuperAdmin(() -> controller.startDraft(daily.id(),
                new PayStructureRevisionRequest(daily.revision())).data());

        PayStructureFormRulesResponse rules = formRules(DAILY);
        assertThat(rules.revision()).isEqualTo(daily.revision() + 1);
        PayStructureFormRulesResponse.Draft draft = rules.draft();
        assertThat(draft.versionId()).isEqualTo(started.draft().versionId());
        assertThat(draft.versionNo()).isEqualTo(2);

        PayStructureVersionResponse v = started.draft();
        // Every component that has a method, in calculation order (the balance and Cancellation have none).
        assertThat(draft.components()).extracting(PayStructureFormRulesResponse.CandidateSet::componentId)
                .containsExactly(component(v, BASIC_PAY).componentId(), component(v, ALLOWANCE).componentId(),
                        component(v, STATUTORY_BONUS).componentId(), component(v, EARNED_LEAVE).componentId(),
                        component(v, OVERTIME_PAY).componentId(), component(v, NIGHT_ALLOWANCE).componentId(),
                        component(v, WEEK_OFF_WORK_PAY).componentId(), component(v, FESTIVAL_PAY).componentId());
        PayStructureFormRulesResponse.CandidateSet hra = draft.components().get(1);
        assertThat(names(hra.candidates())).containsExactly("Basic Pay");
        assertThat(hra.included()).isNull();
        PayStructureFormRulesResponse.CandidateSet bonus = draft.components().get(2);
        assertThat(bonus.candidates()).isNull();
        assertThat(names(bonus.included())).containsExactly("Basic Pay", "House Rent Allowance",
                "Overtime Pay (Extra Pay)", "Night Allowance (Extra Pay)", "Week-off Work Pay (Extra Pay)",
                "Festival Pay (Extra Pay)");
        assertThat(names(bonus.notIncluded())).containsExactly("Basic Pay", "House Rent Allowance",
                "Conveyance Allowance", "Overtime Pay (Extra Pay)", "Night Allowance (Extra Pay)",
                "Week-off Work Pay (Extra Pay)", "Festival Pay (Extra Pay)");
        assertThat(names(draft.components().get(4).candidates()))
                .containsExactly("Basic Pay", "House Rent Allowance", "Conveyance Allowance");

        // One set per section for a component not added yet.
        assertThat(draft.newComponents()).extracting(PayStructureFormRulesResponse.CandidateSet::section,
                PayStructureFormRulesResponse.CandidateSet::componentId).containsExactly(
                tuple(PaySection.PAY_RATE_BREAKUP, null), tuple(PaySection.BENEFITS, null),
                tuple(PaySection.EXTRA_PAY, null));
        assertThat(names(draft.newComponents().get(0).candidates())).containsExactly("Basic Pay", "House Rent Allowance");
        assertThat(names(draft.newComponents().get(2).candidates()))
                .containsExactly("Basic Pay", "House Rent Allowance", "Conveyance Allowance");
    }
}
