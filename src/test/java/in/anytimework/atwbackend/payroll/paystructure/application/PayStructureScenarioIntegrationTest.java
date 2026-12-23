package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.AdminPayStructureController;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayComponentStatusRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayComponentValidationResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivateRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivationCheckRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivationCheckResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureDraftResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureFormRulesResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureRevisionRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureSummaryResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureTryResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionSummaryResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.RuleProblemResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.TryPayStructureRequest;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.Form;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionState;
import in.anytimework.atwbackend.payroll.statutory.application.CreateStatutoryCategoryCommand;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryProposal;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryService;
import in.anytimework.atwbackend.payroll.statutory.application.StatutorySnapshot;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.category;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.component;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.components;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.named;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.names;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.off;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.on;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.section;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.DAYS_OF_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.FLAT_AMOUNT;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.PCT_OF_COMPONENTS;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.PCT_OF_PAY_RATE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.ALLOWANCE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.BALANCE_OF_PAY_RATE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.BASIC_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.EARNED_LEAVE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.FESTIVAL_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.NIGHT_ALLOWANCE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.OTHER_EXTRA_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.OVERTIME_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.STATUTORY_BONUS;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.WEEK_OFF_WORK_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent.EVERY_SHIFT;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent.FESTIVAL_WORKED;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent.NIGHT_SHIFT;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent.WEEK_OFF_WORKED;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PaySection.BENEFITS;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PaySection.EXTRA_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PaySection.PAY_RATE_BREAKUP;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.DAILY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.HOURLY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.PIECE_RATE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.SALARY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Step 1b stage C2: the end-to-end flows the coverage audit found without an integration test (design §11 "F01-F23
 * end-to-end" and "Also required"), each through the proxied controller under a simulated JWT:
 * <ul>
 *   <li>the S1-S6 smoke per type: list → form-rules → v1 + Try it with the screen's defaults → start → add / update /
 *       status → validate → activation-check → activate → versions → version detail → Try it on the new version;</li>
 *   <li>the mockup flows F04, F05, F06, F08, F09(c), F10, F11, F13, F16, F19, F20, F21 and F23 as an admin clicks
 *       them, Try it included where the flow reads a calculated amount (the F01 / F06 / F08 / F09 / F10 / F11 / F16
 *       amounts are the engine goldens, so a draft and the engine agree);</li>
 *   <li>rule 10 at Activate, a page from a discarded draft against the next draft, and a save with the revision that
 *       Copy into an existing draft returned.</li>
 * </ul>
 * Every controller method answers {@code ApiResponse.ok(...)} (no {@code @ResponseStatus}), so "200" is asserted as
 * {@code success = true} with no error; refusals as the exception and its HTTP status.
 *
 * <p>{@code @Transactional}: every test rolls back to the seeds.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PayStructureScenarioIntegrationTest {

    @Autowired
    private AdminPayStructureController controller;
    @Autowired
    private PayStructureRepository structures;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private StatutoryService statutoryService;
    @Autowired
    private Clock clock;

    private PayStructureTestClient api;

    @BeforeEach
    void signIn() {
        UUID admin = PayStructureTestClient.saveSuperAdmin(adminUsers, passwordEncoder, "pay-structure-scenario",
                "Scenario Actor");
        api = new PayStructureTestClient(controller, structures, jwtAuthenticationConverter, admin);
    }

    // ================================================================================================== helpers

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    /** "200": the standard envelope with {@code success = true} and no error. */
    private static <T> T ok(ApiResponse<T> response) {
        assertThat(response.success()).as("success").isTrue();
        assertThat(response.error()).isNull();
        return response.data();
    }

    /** A Try-it sample: the pay rate and hours, every other field empty (the service's defaults). */
    private static TryPayStructureRequest sample(String payRate, String hours) {
        return sample(payRate, hours, false, Map.of());
    }

    private static TryPayStructureRequest sample(String payRate, String hours, boolean nightShift,
                                                 Map<UUID, BigDecimal> companyValues) {
        return new TryPayStructureRequest(new BigDecimal(payRate), null, new BigDecimal("283"),
                hours == null ? null : new BigDecimal(hours), null, null, null, null, nightShift, null, companyValues,
                null, null);
    }

    /** The Try-it request the screen sends untouched: every field at form-rules' {@code tryIt} default. */
    private static TryPayStructureRequest screenDefaults(PayStructureFormRulesResponse rules) {
        Map<String, PayStructureFormRulesResponse.TryItField> fields = rules.tryIt().fields().stream()
                .collect(Collectors.toMap(PayStructureFormRulesResponse.TryItField::key, Function.identity()));
        Function<String, BigDecimal> number = key -> fields.containsKey(key) ? fields.get(key).defaultValue() : null;
        Function<String, Integer> whole = key -> number.apply(key) == null ? null : number.apply(key).intValueExact();
        Function<String, Boolean> tick = key -> fields.containsKey(key) ? fields.get(key).defaultChecked() : null;
        return new TryPayStructureRequest(number.apply("payRate"), number.apply("units"),
                number.apply("minimumDailyWage"), number.apply("hours"), whole.apply("daysInMonth"),
                whole.apply("workedShifts"), whole.apply("workerAge"), tick.apply("esicEligible"),
                tick.apply("nightShift"), number.apply("employeePfAlreadyThisMonth"), Map.of(), null, null);
    }

    /** Each earning line as {@code [tag] name amount | formula}, the engine goldens' format. */
    private static List<String> lines(PayStructureTryResponse r) {
        return r.lines().stream().map(l -> tag(l) + " " + l.name() + " " + l.amount().toPlainString() + " | "
                + l.formulaText()).toList();
    }

    /** Each earning line as {@code name amount}. */
    private static List<String> amounts(PayStructureTryResponse r) {
        return r.lines().stream().map(l -> l.name() + " " + l.amount().toPlainString()).toList();
    }

    private static List<String> notes(PayStructureTryResponse r) {
        return r.notes().stream().map(n -> n.kind() + ": " + n.text()).toList();
    }

    private static String tag(PayStructureTryResponse.Line l) {
        return switch (l.section()) {
            case PAY_RATE_BREAKUP -> "[breakup]";
            case BENEFITS -> l.insidePayRate() ? "[inside]" : "[on top]";
            case EXTRA_PAY -> "[extra]";
        };
    }

    private static PayStructureFormRulesResponse.KindRule kind(PayStructureFormRulesResponse rules,
                                                               ComponentKind kind) {
        return rules.kinds().stream().filter(k -> k.kind() == kind).findFirst().orElseThrow();
    }

    private static List<UUID> baseIds(PayStructureVersionResponse.Component c) {
        return c.baseComponents().stream().map(PayStructureVersionResponse.BaseRef::componentId).toList();
    }

    /** A new law category whose first version starts {@code from} (active, everyone, one company row). */
    private UUID newCategory(String code, String name, LocalDate from) {
        return statutoryService.createCategory(new CreateStatutoryCategoryCommand(code, name,
                new StatutoryProposal(from, false, "Integration test", new StatutorySnapshot(true,
                        EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH, false,
                        List.of(new StatutorySnapshot.Row(null, name + " Row", PaidBy.COMPANY, "Not in any file", true,
                                new BigDecimal("1"), null, null, null, StatutoryRounding.UP)))))).categoryId();
    }

    // ================================================================================================== S1-S6 smoke

    /**
     * S1-S6 (cross-check §5.1): every endpoint of the screen's flow answers 200 for every type, and the key fields
     * hold. S1-S5's "Try it with the defaults gives no engine error" runs on v1 with the exact request form-rules
     * describes; S6's "every dialog opens" is form-rules, the activation check on a fresh draft and the versions list.
     */
    @ParameterizedTest
    @EnumSource(PayStructureType.class)
    void sFlow_everyStepAnswers200_forEveryType(PayStructureType type) {
        LocalDate tomorrow = today().plusDays(1);
        PayStructureSummaryResponse row = ok(api.asViewer(() -> controller.list())).stream()
                .filter(s -> s.vacancyType() == type).findFirst().orElseThrow();
        UUID id = row.id();
        assertThat(row.inForce().versionNo()).isEqualTo(1);
        assertThat(row.draft()).isNull();

        PayStructureFormRulesResponse rules = ok(api.asViewer(() -> controller.formRules(type)));
        assertThat(rules.vacancyType()).isEqualTo(type);
        assertThat(rules.structureId()).isEqualTo(id);
        assertThat(rules.revision()).isEqualTo(row.revision());
        assertThat(rules.draft()).isNull();
        assertThat(rules.kinds()).extracting(PayStructureFormRulesResponse.KindRule::kind)
                .contains(BASIC_PAY, BALANCE_OF_PAY_RATE, ALLOWANCE, STATUTORY_BONUS, EARNED_LEAVE);

        // S1-S5: the version in force and Try it with the screen's defaults
        UUID v1 = row.inForce().versionId();
        PayStructureVersionResponse v1View = ok(api.asViewer(() -> controller.version(id, v1)));
        assertThat(v1View.sections()).hasSize(3);
        assertThat(v1View.statutoryCategories()).isNotEmpty();
        TryPayStructureRequest defaults = screenDefaults(rules);
        PayStructureTryResponse sample = ok(api.asViewer(() -> controller.tryIt(v1, defaults)));
        assertThat(sample.versionNo()).isEqualTo(1);
        assertThat(sample.earning()).isEqualByComparingTo(switch (type) {
            case SALARY -> "20000";
            case DAILY -> "1000";
            case HOURLY -> "100";
            case PIECE_RATE -> "210";
        });
        assertThat(sample.lines()).extracting(PayStructureTryResponse.Line::kind)
                .contains(BASIC_PAY, BALANCE_OF_PAY_RATE);
        assertThat(sample.belowZero()).isFalse();
        assertThat(sample.statutoryRows()).isNotEmpty();

        // start, add, update, status
        PayStructureDraftResponse started = ok(api.asSuperAdmin(() -> controller.startDraft(id,
                new PayStructureRevisionRequest(row.revision()))));
        assertThat(started.message()).isEqualTo("Draft v2 started as a copy of v1.");
        assertThat(started.draft().state()).isEqualTo(PayStructureVersionState.DRAFT);
        assertThat(started.draft().checks().blocks()).isEmpty();
        assertThat(started.draft().checks().warnings()).as("F23 (a): no seed has a gap warning")
                .extracting(RuleProblemResponse::code).doesNotContain(RuleCodes.GAP);
        PayStructureDraftResponse added = ok(api.asSuperAdmin(() -> controller.addComponent(id,
                Form.of("Smoke Allowance", PCT_OF_PAY_RATE, "1").add(PAY_RATE_BREAKUP, started.draft().revision()))));
        UUID smoke = added.componentId();
        assertThat(named(added.draft(), "Smoke Allowance").componentId()).isEqualTo(smoke);
        PayStructureVersionResponse.Component night = component(added.draft(), NIGHT_ALLOWANCE);
        PayStructureDraftResponse updated = ok(api.asSuperAdmin(() -> controller.updateComponent(id,
                night.componentId(), Form.from(night).limits("0", "100").update(added.draft().revision()))));
        assertThat(component(updated.draft(), NIGHT_ALLOWANCE).companyMax()).isEqualByComparingTo("100");
        PayStructureDraftResponse switchedOff = ok(api.asSuperAdmin(() -> controller.changeStatus(id, smoke,
                new PayComponentStatusRequest(false, updated.draft().revision()))));
        assertThat(switchedOff.message()).isEqualTo("Smoke Allowance is now inactive in the draft.");
        PayStructureDraftResponse switchedOn = ok(api.asSuperAdmin(() -> controller.changeStatus(id, smoke,
                new PayComponentStatusRequest(true, switchedOff.draft().revision()))));
        assertThat(switchedOn.message()).isEqualTo("Smoke Allowance is now active in the draft.");

        // validate, activation-check, activate
        PayStructureVersionResponse.Component basic = component(switchedOn.draft(), BASIC_PAY);
        PayComponentValidationResponse validated = ok(api.asSuperAdmin(() -> controller.validateComponent(id,
                Form.from(basic).validate(basic.componentId(), null))));
        assertThat(validated.ok()).isTrue();
        assertThat(validated.revision()).isEqualTo(switchedOn.draft().revision());
        PayStructureActivationCheckResponse check = ok(api.asSuperAdmin(() -> controller.activationCheck(id,
                new PayStructureActivationCheckRequest(tomorrow))));
        assertThat(check.canActivate()).isTrue();
        assertThat(check.blockCount()).isZero();
        assertThat(check.revision()).isEqualTo(switchedOn.draft().revision());
        PayStructureDraftResponse activated = ok(api.asSuperAdmin(() -> controller.activate(id,
                new PayStructureActivateRequest(tomorrow, "Smoke test", check.revision()))));
        assertThat(activated.draft().versionNo()).isEqualTo(2);
        assertThat(activated.draft().state()).isEqualTo(PayStructureVersionState.ACTIVE);
        assertThat(activated.draft().effectiveFrom()).isEqualTo(tomorrow);
        assertThat(activated.message()).startsWith(type.label() + " v2 activated from " + PayText.date(tomorrow) + ".");

        // versions, version detail, Try it on the new version
        List<PayStructureVersionSummaryResponse> versions = ok(api.asViewer(() -> controller.versions(id)));
        assertThat(versions).extracting(PayStructureVersionSummaryResponse::versionNo,
                PayStructureVersionSummaryResponse::state, PayStructureVersionSummaryResponse::inForce,
                PayStructureVersionSummaryResponse::upcoming).containsExactly(
                tuple(2, PayStructureVersionState.ACTIVE, false, true),
                tuple(1, PayStructureVersionState.ACTIVE, true, false));
        UUID v2 = activated.draft().versionId();
        PayStructureVersionResponse v2View = ok(api.asViewer(() -> controller.version(id, v2)));
        assertThat(v2View.checks()).as("only drafts carry the rule check").isNull();
        assertThat(v2View.note()).isEqualTo("Smoke test");
        assertThat(named(v2View, "Smoke Allowance").active()).isTrue();
        assertThat(component(v2View, NIGHT_ALLOWANCE).companyMax()).isEqualByComparingTo("100");
        PayStructureTryResponse tried = ok(api.asViewer(() -> controller.tryIt(v2, defaults)));
        assertThat(tried.asOf()).as("an activated version that starts later is tried on its own date")
                .isEqualTo(tomorrow);
        assertThat(tried.lines()).extracting(PayStructureTryResponse.Line::name).contains("Smoke Allowance");

        PayStructureFormRulesResponse after = ok(api.asViewer(() -> controller.formRules(type)));
        assertThat(after.draft()).isNull();
        assertThat(after.revision()).isEqualTo(api.revision(id));
    }

    // ================================================================================================== F04 + F05

    /**
     * F04, then F05 on the same draft (the mockup runs them in a row): Daily draft = seeds + Shift Allowance; Basic
     * renamed. v1 keeps the old names, the HRA base still works (bases are stored by identity), the old name can never
     * go to another component; then the draft activates from tomorrow despite its gap warning, and today stays on v1.
     */
    @Test
    void f04_f05_aRenamedBasic_leavesV1AsItWas_keepsItsOldName_andAGapWarningNeverBlocksActivate() {
        PayStructureSummaryResponse daily = api.structure(DAILY);
        UUID dailyId = daily.id();
        UUID v1 = daily.inForce().versionId();
        api.start(dailyId);
        UUID shift = api.add(dailyId, PAY_RATE_BREAKUP, Form.of("Shift Allowance", PCT_OF_PAY_RATE, "5"))
                .componentId();
        PayStructureVersionResponse.Component basic = component(api.draftOf(dailyId), BASIC_PAY);

        PayStructureDraftResponse renamed = api.update(dailyId, basic.componentId(),
                Form.from(basic).name("Basic Salary").payslip("Basic salary"));

        assertThat(renamed.message()).isEqualTo("Saved changes to Basic Salary in the draft.");
        assertThat(component(renamed.draft(), BASIC_PAY)).satisfies(c -> {
            assertThat(c.componentId()).isEqualTo(basic.componentId());
            assertThat(c.name()).isEqualTo("Basic Salary");
            assertThat(c.payslipName()).isEqualTo("Basic salary");
        });
        PayStructureVersionResponse.Component v1Basic = PayStructureTestClient.byId(api.version(dailyId, v1),
                basic.componentId());
        assertThat(v1Basic.name()).as("v1 keeps its names").isEqualTo("Basic Pay");
        assertThat(v1Basic.payslipName()).isEqualTo("Basic");
        // F04 (d) and the F01 engine half (Shift 50, Conveyance 133.35) on the draft
        assertThat(amounts(api.tryIt(renamed.draft().versionId(), sample("1000", "8")))).containsExactly(
                "Basic Salary 500.000000", "House Rent Allowance 250.000000", "Shift Allowance 50.000000",
                "Conveyance Allowance 133.350000", "Bonus 41.650000", "Earned Leave 25.000000");

        // F04 (e): "Basic Pay" belongs to Basic for good
        String takenElsewhere = "“Basic Pay” was the name of another component in v1. A name belongs to one "
                + "component for good, so reports never mix two components. Pick another name.";
        Form oldName = Form.of("Basic Pay", PCT_OF_PAY_RATE, "1");
        PayComponentValidationResponse validated = api.validateNew(dailyId, PAY_RATE_BREAKUP, oldName);
        BusinessRuleException refused = api.refused(BusinessRuleException.class, () -> controller.addComponent(
                dailyId, oldName.add(PAY_RATE_BREAKUP, api.revision(dailyId))));
        assertThat(refused).hasMessage(takenElsewhere);
        assertThat(refused.getStatus().value()).isEqualTo(422);
        assertThat(refused.getFieldErrors()).containsExactly(new ApiError.FieldError("name", takenElsewhere));
        assertThat(validated.problems()).extracting(RuleProblemResponse::code, RuleProblemResponse::message)
                .containsExactly(tuple(RuleCodes.NAME_TAKEN_OTHER_VERSION, takenElsewhere));

        // F05: warnings never block
        LocalDate tomorrow = today().plusDays(1);
        PayStructureActivationCheckResponse check = api.check(dailyId, tomorrow);
        assertThat(check.canActivate()).isTrue();
        assertThat(check.items()).filteredOn(i -> i.status() == ActivationItem.Status.WARN)
                .extracting(PayStructureActivationCheckResponse.Item::code,
                        PayStructureActivationCheckResponse.Item::componentIds)
                .containsExactly(tuple(RuleCodes.GAP, List.of(shift)),
                        tuple(RuleCodes.OT_BELOW_MIN, List.of(component(renamed.draft(), OVERTIME_PAY).componentId())));
        PayStructureDraftResponse activated = api.activate(dailyId, tomorrow, null);
        assertThat(activated.draft().versionNo()).isEqualTo(2);
        assertThat(activated.draft().state()).isEqualTo(PayStructureVersionState.ACTIVE);
        assertThat(activated.draft().effectiveFrom()).isEqualTo(tomorrow);
        PayStructureSummaryResponse row = api.structure(DAILY);
        assertThat(row.draft()).as("no Daily draft remains").isNull();
        assertThat(row.inForce().versionNo()).as("today is still v1").isEqualTo(1);
        assertThat(row.upcoming()).extracting(PayStructureSummaryResponse.VersionRef::versionNo,
                PayStructureSummaryResponse.VersionRef::effectiveFrom).containsExactly(tuple(2, tomorrow));
    }

    // ================================================================================================== F06

    @Test
    void f06_theBalance_isAlwaysActive_hasNoMethod_andItsRename_leavesV1sNameAndStillTakesTheRest() {
        PayStructureSummaryResponse hourly = api.structure(HOURLY);
        UUID hourlyId = hourly.id();
        PayStructureDraftResponse started = api.start(hourlyId);
        assertThat(started.message()).isEqualTo("Draft v2 started as a copy of v1.");
        PayStructureVersionResponse.Component balance = component(started.draft(), BALANCE_OF_PAY_RATE);
        assertThat(balance.name()).isEqualTo("Conveyance Allowance");
        assertThat(balance.canBeInactive()).isFalse();

        // (a), (c), (d): form-rules
        PayStructureFormRulesResponse rules = api.formRules(HOURLY);
        assertThat(kind(rules, BALANCE_OF_PAY_RATE)).satisfies(k -> {
            assertThat(k.hasMethod()).isFalse();
            assertThat(k.canBeInactive()).isFalse();
            assertThat(k.cannotBeInactiveTitle())
                    .isEqualTo("The balance is always needed, so the parts add up to the rate");
        });
        assertThat(kind(rules, ALLOWANCE).methodsNotIncluded()).containsExactly(PCT_OF_PAY_RATE, PCT_OF_COMPONENTS);
        assertThat(api.validateNew(hourlyId, PAY_RATE_BREAKUP, Form.of("Food Allowance", PCT_OF_PAY_RATE, "1"))
                .methods()).containsExactly(PCT_OF_PAY_RATE, PCT_OF_COMPONENTS);

        // (b)
        BusinessRuleException refused = api.refused(BusinessRuleException.class, () -> controller.changeStatus(
                hourlyId, balance.componentId(), new PayComponentStatusRequest(false, api.revision(hourlyId))));
        assertThat(refused).hasMessage("Conveyance Allowance is the Balance of Pay Rate. It is always needed, so the "
                + "parts add up to the rate.");
        assertThat(refused.getStatus().value()).isEqualTo(422);
        assertThat(component(api.draftOf(hourlyId), BALANCE_OF_PAY_RATE).active()).isTrue();

        // (e)-(i)
        PayStructureDraftResponse renamed = api.update(hourlyId, balance.componentId(),
                Form.from(balance).name("Special Allowance").payslip("Special"));
        assertThat(renamed.message()).isEqualTo("Saved changes to Special Allowance in the draft.");
        assertThat(names(renamed.draft(), PAY_RATE_BREAKUP))
                .containsExactly("Basic Pay", "House Rent Allowance", "Special Allowance");
        PayStructureTryResponse tried = api.tryIt(renamed.draft().versionId(), sample("100", "1"));
        assertThat(amounts(tried)).containsExactly("Basic Pay 50.000000", "House Rent Allowance 25.000000",
                "Special Allowance 18.335000", "Bonus 4.165000", "Earned Leave 2.500000");
        assertThat(tried.lines().stream().filter(PayStructureTryResponse.Line::insidePayRate)
                .map(PayStructureTryResponse.Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .as("the inside lines add up to the rate").isEqualByComparingTo("100");
        assertThat(PayStructureTestClient.byId(api.version(hourlyId, hourly.inForce().versionId()),
                balance.componentId()).name()).as("v1 keeps its name").isEqualTo("Conveyance Allowance");
    }

    // ================================================================================================== F08

    @Test
    void f08_aPlainExtraPay_andAnIncludedBonusOnNightAllowance_savedInCandidateOrder_paysThePartOnTop() {
        UUID hourlyId = api.structure(HOURLY).id();
        PayStructureVersionResponse draft = api.start(hourlyId).draft();
        UUID basic = component(draft, BASIC_PAY).componentId();
        UUID night = component(draft, NIGHT_ALLOWANCE).componentId();
        UUID weekOff = component(draft, WEEK_OFF_WORK_PAY).componentId();
        UUID festival = component(draft, FESTIVAL_PAY).componentId();
        PayStructureVersionResponse.Component bonus = component(draft, STATUTORY_BONUS);

        PayStructureDraftResponse site = api.add(hourlyId, EXTRA_PAY, Form.of("Site Allowance", FLAT_AMOUNT, "50")
                .limits("0", "100").paidWhen(EVERY_SHIFT));
        assertThat(named(site.draft(), "Site Allowance").kind()).isEqualTo(OTHER_EXTRA_PAY);

        PayStructureDraftResponse saved = api.update(hourlyId, bonus.componentId(),
                Form.from(bonus).base(festival, night, basic, weekOff));
        assertThat(component(saved.draft(), STATUTORY_BONUS).baseComponents())
                .extracting(PayStructureVersionResponse.BaseRef::name).as("saved in candidate order")
                .containsExactly("Basic Pay", "Night Allowance", "Week-off Work Pay", "Festival Pay");
        assertThat(section(saved.draft(), PAY_RATE_BREAKUP).pctUse().used()).as("Extra Pay adds no load")
                .isEqualByComparingTo("81.665");

        // Hourly seeds Night at ₹0-0, which Try it would refuse for ₹100: widen it first (cross-check C15)
        api.update(hourlyId, night, Form.from(component(draft, NIGHT_ALLOWANCE)).limits("0", "100"));
        PayStructureTryResponse tried = api.tryIt(draft.versionId(),
                sample("100", "1", true, Map.of(night, new BigDecimal("100"))));

        assertThat(lines(tried)).containsExactly(
                "[breakup] Basic Pay 50.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 25.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 18.335000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 4.165000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Night Allowance + Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 2.500000 | 5% of Basic Pay",
                "[extra] Night Allowance 100.000000 | ₹100 per night shift",
                "[extra] Site Allowance 50.000000 | ₹50 per shift",
                "[on top] Bonus 8.330000 | 8.33% of Night Allowance (the Extra Pay part, added on top: plan §18 F)");
        PayStructureTryResponse.Line part = tried.lines().getLast();
        assertThat(part.componentId()).isEqualTo(bonus.componentId());
        assertThat(part.extraPayPart()).isTrue();
        assertThat(tried.totals().total()).isEqualByComparingTo("258.33");
        assertThat(tried.totals().addBack()).isEqualByComparingTo("79.165");
        assertThat(tried.totals().wallet()).isEqualByComparingTo("241.861463");
    }

    // ================================================================================================== F09 (c)

    @Test
    void f09c_aNameUsedOnlyInADiscardedDraft_isFreeAgain() {
        UUID hourlyId = api.structure(HOURLY).id();
        api.start(hourlyId);
        UUID discarded = api.add(hourlyId, EXTRA_PAY, Form.of("Site Allowance", FLAT_AMOUNT, "50")
                .limits("0", "100").paidWhen(EVERY_SHIFT)).componentId();
        api.discard(hourlyId);
        api.start(hourlyId);

        PayStructureDraftResponse fits = api.add(hourlyId, PAY_RATE_BREAKUP,
                Form.of("Site Allowance", PCT_OF_PAY_RATE, "15"));

        assertThat(fits.componentId()).isNotEqualTo(discarded);
        assertThat(named(fits.draft(), "Site Allowance").kind()).isEqualTo(ALLOWANCE);
        assertThat(section(fits.draft(), PAY_RATE_BREAKUP).pctUse().used()).isEqualByComparingTo("96.665");
        assertThat(amounts(api.tryIt(fits.draft().versionId(), sample("100", "1"))))
                .contains("Site Allowance 15.000000", "Conveyance Allowance 3.335000");
    }

    // ================================================================================================== F10

    @Test
    void f10_anIncludedBenefitCountsAtItsUpperLimit_butTryItPaysTheValue() {
        UUID hourlyId = api.structure(HOURLY).id();
        PayStructureVersionResponse draft = api.start(hourlyId).draft();
        PayStructureVersionResponse.Component bonus = component(draft, STATUTORY_BONUS);

        PayStructureDraftResponse saved = api.update(hourlyId, bonus.componentId(), Form.from(bonus).limits("8.33",
                "20"));

        assertThat(component(saved.draft(), STATUTORY_BONUS).companyMax()).isEqualByComparingTo("20");
        assertThat(section(saved.draft(), PAY_RATE_BREAKUP).pctUse().used()).isEqualByComparingTo("87.5");
        assertThat(amounts(api.tryIt(draft.versionId(), sample("100", "1"))))
                .contains("Conveyance Allowance 18.335000", "Bonus 4.165000");
    }

    // ================================================================================================== F11

    @Test
    void f11_theMethodListsFollowIncluded_andAFlatBenefitOnHourlyIsPaidPerHour() {
        UUID hourlyId = api.structure(HOURLY).id();
        PayStructureVersionResponse draft = api.start(hourlyId).draft();
        PayStructureVersionResponse.Component el = component(draft, EARNED_LEAVE);

        assertThat(api.validateEdit(hourlyId, el.componentId(), Form.from(el)).methods()).as("(a) EL, Included")
                .containsExactly(PCT_OF_COMPONENTS);
        assertThat(api.validateEdit(hourlyId, el.componentId(), Form.from(el).inside(false)).methods())
                .as("(b) EL, Not included").containsExactly(PCT_OF_COMPONENTS, DAYS_OF_PAY);
        PayComponentValidationResponse tool = api.validateNew(hourlyId, BENEFITS,
                Form.of("Tool Benefit", FLAT_AMOUNT, "2"));
        assertThat(tool.methods()).as("(c) a new benefit starts Not included")
                .containsExactly(PCT_OF_COMPONENTS, DAYS_OF_PAY, FLAT_AMOUNT);
        assertThat(tool.unitLabel()).as("(e)").isEqualTo("(₹ per hour)");
        assertThat(tool.ok()).isTrue();
        assertThat(api.validateNew(hourlyId, BENEFITS, Form.of("Tool Benefit", FLAT_AMOUNT, "2").inside(true))
                .methods()).as("(d) a new benefit, Included").containsExactly(PCT_OF_COMPONENTS);

        PayStructureDraftResponse added = api.add(hourlyId, BENEFITS, Form.of("Tool Benefit", FLAT_AMOUNT, "2"));

        PayStructureVersionResponse.Component saved = named(added.draft(), "Tool Benefit");
        assertThat(saved.companyMin()).as("(f) empty limits = the value").isEqualByComparingTo("2");
        assertThat(saved.companyMax()).isEqualByComparingTo("2");
        assertThat(amounts(api.tryIt(draft.versionId(), sample("100", "8")))).as("(g) ₹2 × 8 paid hours")
                .contains("Tool Benefit 16.000000");
    }

    // ================================================================================================== F13

    @Test
    void f13_paidWhenIsAFixedEventList_theUnitFollows_andTheTwinIsAHintNeverABlock() {
        UUID hourlyId = api.structure(HOURLY).id();
        PayStructureVersionResponse draft = api.start(hourlyId).draft();
        UUID night = component(draft, NIGHT_ALLOWANCE).componentId();

        assertThat(api.formRules(HOURLY).events()).filteredOn(PayStructureFormRulesResponse.EventRule::pickable)
                .extracting(PayStructureFormRulesResponse.EventRule::code,
                        PayStructureFormRulesResponse.EventRule::label, PayStructureFormRulesResponse.EventRule::unit)
                .containsExactly(
                        tuple(EVERY_SHIFT, "Every worked shift", "shift"),
                        tuple(NIGHT_SHIFT, "Night shift", "night shift"),
                        tuple(WEEK_OFF_WORKED, "Week-off worked", "week-off day"),
                        tuple(FESTIVAL_WORKED, "Festival worked", "festival day"));

        PayComponentValidationResponse meal = api.validateNew(hourlyId, EXTRA_PAY,
                Form.of("Night Meal", FLAT_AMOUNT, "30").paidWhen(NIGHT_SHIFT));
        assertThat(meal.ok()).as("a hint, never a block").isTrue();
        assertThat(meal.unitLabel()).isEqualTo("(₹ per night shift)");
        assertThat(meal.warnings()).extracting(RuleProblemResponse::code, RuleProblemResponse::componentId,
                RuleProblemResponse::detailId, RuleProblemResponse::message).containsExactly(tuple(RuleCodes.TWIN,
                null, night, "Night Allowance already pays on “night shift”. Use this item only for a second, "
                        + "separate amount, for example a night meal of ₹30."));

        PayStructureVersionResponse.Component weekOff = component(draft, WEEK_OFF_WORK_PAY);
        assertThat(weekOff.paidWhen()).as("a built-in's event is fixed").isNull();
        assertThat(weekOff.event().code()).isEqualTo(WEEK_OFF_WORKED);
        assertThat(weekOff.event().label()).isEqualTo("Week-off worked");
        assertThat(kind(api.formRules(HOURLY), WEEK_OFF_WORK_PAY).fixedEvent()).isEqualTo(WEEK_OFF_WORKED);
    }

    // ================================================================================================== F16

    @Test
    void f16_theGovernmentCeilingIsATickOnTheBonusOnly_itSaves_andTryItCapsTheBaseAt8490() {
        UUID salaryId = api.structure(SALARY).id();
        PayStructureVersionResponse draft = api.start(salaryId).draft();
        assertThat(api.formRules(SALARY).kinds()).filteredOn(PayStructureFormRulesResponse.KindRule::hasCeilingTick)
                .extracting(PayStructureFormRulesResponse.KindRule::kind).containsExactly(STATUTORY_BONUS);
        PayStructureVersionResponse.Component bonus = component(draft, STATUTORY_BONUS);

        PayStructureDraftResponse saved = api.update(salaryId, bonus.componentId(), Form.from(bonus).ceiling(true));

        assertThat(component(saved.draft(), STATUTORY_BONUS).applyBonusCeiling()).isTrue();
        PayStructureTryResponse tried = api.tryIt(draft.versionId(), sample("20000", null));
        assertThat(lines(tried)).contains("[on top] Bonus 707.217000 | 8.33% of Basic Pay + Week-off Work Pay + "
                + "Festival Pay, base capped at max(₹7,000, minimum wage × days in month)");
        assertThat(notes(tried)).contains("NOTE: Bonus: the government ceiling caps the base at ₹8,490.00.");
    }

    // ================================================================================================== F19

    @Test
    void f19_dailyCopiedIntoPieceRate_hasNoOvertime_keepsPieceRatesBasic_andTryItRuns() {
        PayStructureSummaryResponse piece = api.structure(PIECE_RATE);
        UUID pieceBasic = component(api.version(piece.id(), piece.inForce().versionId()), BASIC_PAY).componentId();

        PayStructureDraftResponse copied = api.copy(piece.id(), api.structure(DAILY).id());

        assertThat(components(copied.draft())).extracting(PayStructureVersionResponse.Component::kind)
                .doesNotContain(OVERTIME_PAY);
        assertThat(component(copied.draft(), BASIC_PAY).componentId()).isEqualTo(pieceBasic);
        PayStructureTryResponse tried = api.tryIt(copied.draft().versionId(), new TryPayStructureRequest(
                new BigDecimal("3"), new BigDecimal("70"), new BigDecimal("283"), new BigDecimal("8"), null, null,
                null, null, null, null, Map.of(), null, null));
        assertThat(tried.overtime()).isNull();
        assertThat(tried.earning()).isEqualByComparingTo("210");
        assertThat(tried.lines()).extracting(PayStructureTryResponse.Line::componentId).contains(pieceBasic);
    }

    // ================================================================================================== F20

    @Test
    void f20_esicSwitchedOff_inTryIt_andEarnedLeaveCantBeMadeInactive() {
        UUID salaryId = api.structure(SALARY).id();
        PayStructureVersionResponse draft = api.start(salaryId).draft();
        UUID esic = category(draft, "ESIC");
        UUID el = component(draft, EARNED_LEAVE).componentId();

        PayStructureDraftResponse switched = api.switchRow(salaryId, off(esic));
        // Plan §18 AJ-4 (step 1g): Earned Leave is always paid, so the status change is refused.
        BusinessRuleException refused = api.refused(BusinessRuleException.class, () -> controller.changeStatus(
                salaryId, el, new PayComponentStatusRequest(false, api.revision(salaryId))));

        assertThat(switched.message()).isEqualTo("ESIC switched off for Salary in the draft.");
        assertThat(switched.draft().statutoryCategories()).filteredOn(s -> s.statutoryCategoryId().equals(esic))
                .extracting(PayStructureVersionResponse.StatutorySwitch::enabled).containsExactly(false);
        assertThat(refused).hasMessage("Earned Leave is always paid, so it can’t be made inactive.");
        assertThat(refused.getStatus().value()).isEqualTo(422);
        assertThat(component(api.draftOf(salaryId), EARNED_LEAVE).active()).isTrue();
        assertThat(component(api.draftOf(salaryId), EARNED_LEAVE).canBeInactive()).isFalse();
        PayStructureTryResponse tried = api.tryIt(draft.versionId(), sample("20000", null));
        assertThat(tried.statutoryRows()).extracting(PayStructureTryResponse.StatutoryRow::categoryCode)
                .doesNotContain("ESIC");
        assertThat(notes(tried)).contains("NOTE: ESIC is switched off for this vacancy type.");
        PayStructureActivationCheckResponse check = api.check(salaryId, today().plusDays(1));
        assertThat(check.items()).extracting(PayStructureActivationCheckResponse.Item::code)
                .doesNotContain(RuleCodes.EL_INACTIVE, RuleCodes.BONUS_INACTIVE);
        assertThat(check.canActivate()).isTrue();
    }

    // ================================================================================================== F21

    @Test
    void f21_overtimeIsOfferedTheBreakupRows_andABaseOfBasicAndHraPays187_5AnHourInTryIt() {
        UUID dailyId = api.structure(DAILY).id();
        PayStructureVersionResponse draft = api.start(dailyId).draft();
        PayStructureVersionResponse.Component overtime = component(draft, OVERTIME_PAY);
        assertThat(api.validateEdit(dailyId, overtime.componentId(), Form.from(overtime)).baseCandidates())
                .extracting(c -> c.name())
                .containsExactly("Basic Pay", "House Rent Allowance", "Conveyance Allowance");

        api.update(dailyId, overtime.componentId(), Form.from(overtime).base(component(draft, BASIC_PAY).componentId(),
                component(draft, ALLOWANCE).componentId()));

        PayStructureTryResponse tried = api.tryIt(draft.versionId(), sample("1000", "8"));
        assertThat(tried.overtime().componentId()).isEqualTo(overtime.componentId());
        assertThat(tried.overtime().perHour()).isEqualByComparingTo("187.5");
    }

    // ================================================================================================== F23

    @Test
    void f23_anAllowanceLeftOutOfABaseThatHoldsTheBalance_isWarnedEverywhere_untilItIsTickedIn() {
        UUID dailyId = api.structure(DAILY).id();
        PayStructureVersionResponse draft = api.start(dailyId).draft();
        PayStructureVersionResponse.Component overtime = component(draft, OVERTIME_PAY);
        api.update(dailyId, overtime.componentId(), Form.from(overtime).base(component(draft, BASIC_PAY).componentId(),
                component(draft, ALLOWANCE).componentId(), component(draft, BALANCE_OF_PAY_RATE).componentId()));

        PayStructureDraftResponse dust = api.add(dailyId, PAY_RATE_BREAKUP,
                Form.of("Dust Allowance", PCT_OF_PAY_RATE, "2"));

        UUID dustId = dust.componentId();
        String miss = "Overtime Pay, Week-off Work Pay, Festival Pay";
        assertThat(dust.message()).as("(d) the toast").isEqualTo("Added Dust Allowance in the draft. ⚠️ It is not in "
                + "the base of " + miss + ", so that pay goes down (it takes its share from the balance). Tick it there "
                + "if it should count.");
        assertThat(dust.warnings()).extracting(RuleProblemResponse::code, RuleProblemResponse::componentId)
                .containsExactly(tuple(RuleCodes.GAP, dustId));
        assertThat(section(dust.draft(), PAY_RATE_BREAKUP).pctUse().used()).isEqualByComparingTo("83.665");
        assertThat(named(dust.draft(), "Dust Allowance").rowNote()).as("(e) the row note").isEqualTo("⚠️ Not in the "
                + "base of " + miss + ", so that pay goes down. Tick it there if it should count.");
        PayStructureActivationCheckResponse check = api.check(dailyId, today().plusDays(1));
        assertThat(check.items()).as("(f) Activate lists it").contains(new PayStructureActivationCheckResponse.Item(
                ActivationItem.Status.WARN, "Dust Allowance is not in the base of " + miss + ", but Conveyance "
                + "Allowance is. Dust Allowance takes its share from Conveyance Allowance, so that pay goes down. Tick "
                + "Dust Allowance there if it should count.", RuleCodes.GAP, List.of(dustId)));
        assertThat(check.blockCount()).as("never a block").isZero();

        // (g): tick it into each base that holds the balance; every save succeeds
        for (ComponentKind kind : List.of(WEEK_OFF_WORK_PAY, FESTIVAL_PAY, OVERTIME_PAY)) {
            PayStructureVersionResponse.Component c = component(api.draftOf(dailyId), kind);
            List<UUID> base = new ArrayList<>(baseIds(c));
            base.add(dustId);
            PayStructureDraftResponse ticked = api.update(dailyId, c.componentId(),
                    Form.from(c).base(base.toArray(UUID[]::new)));
            assertThat(ticked.message()).isEqualTo("Saved changes to " + c.name() + " in the draft.");
        }
        PayStructureVersionResponse fixed = api.draftOf(dailyId);
        assertThat(fixed.checks().warnings()).noneMatch(w -> RuleCodes.GAP.equals(w.code())
                && dustId.equals(w.componentId()));
        assertThat(named(fixed, "Dust Allowance").rowNote()).isNull();
    }

    // ================================================================================================== rule 10

    /** Design D9 / rule 10 at Activate (R18): a switched-on category must be active in the law on the date. */
    @Test
    void rule10_atActivate_aCategoryNotYetInTheLawBlocksTheDate_andItsStartDateActivates() {
        UUID dailyId = api.structure(DAILY).id();
        api.start(dailyId);
        LocalDate starts = today().plusDays(10);
        UUID scheduled = newCategory("RULE10_SCHED", "Rule Ten Law", starts);
        api.switchRow(dailyId, on(scheduled));
        LocalDate tomorrow = today().plusDays(1);
        String block = "Rule Ten Law is switched on, but it is inactive in the law on " + PayText.date(tomorrow)
                + ". Switch it off in this draft, or pick a date when it is active.";

        BusinessRuleException refused = api.refused(BusinessRuleException.class, () -> controller.activate(dailyId,
                new PayStructureActivateRequest(tomorrow, null, api.revision(dailyId))));

        assertThat(refused).hasMessage(block);
        assertThat(refused.getStatus().value()).isEqualTo(422);
        assertThat(refused.getFieldErrors()).containsExactly(new ApiError.FieldError(null, block));
        PayStructureDraftResponse activated = api.activate(dailyId, starts, null);
        assertThat(activated.draft().state()).isEqualTo(PayStructureVersionState.ACTIVE);
        assertThat(activated.draft().effectiveFrom()).isEqualTo(starts);
    }

    // ================================================================================================== revisions

    /** Design §11: "discard, start again, save with the old revision" is 409, though the component id still exists. */
    @Test
    void aPageFromADiscardedDraft_cantSaveIntoTheNextDraft() {
        UUID dailyId = api.structure(DAILY).id();
        PayStructureVersionResponse page = api.start(dailyId).draft();
        PayStructureVersionResponse.Component night = component(page, NIGHT_ALLOWANCE);
        api.discard(dailyId);
        PayStructureVersionResponse next = api.start(dailyId).draft();
        assertThat(next.versionNo()).isEqualTo(page.versionNo());
        assertThat(component(next, NIGHT_ALLOWANCE).componentId()).as("the same identity")
                .isEqualTo(night.componentId());

        ConflictException stale = api.refused(ConflictException.class, () -> controller.updateComponent(dailyId,
                night.componentId(), Form.from(night).limits("0", "100").update(page.revision())));

        assertThat(stale).hasMessage("Someone else changed this draft just now. Reload it and try again.");
        assertThat(stale.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(component(api.draftOf(dailyId), NIGHT_ALLOWANCE).companyMax()).isEqualByComparingTo("0");
    }

    /** Design §11: Copy into an existing draft, then save with the revision Copy returned → 200. */
    @Test
    void copyIntoAnExistingDraft_thenASaveWithTheRevisionCopyReturned_is200() {
        UUID pieceId = api.structure(PIECE_RATE).id();
        PayStructureDraftResponse started = api.start(pieceId);

        PayStructureDraftResponse copied = api.copy(pieceId, api.structure(DAILY).id());

        long returned = copied.draft().revision();
        assertThat(copied.draft().versionId()).isEqualTo(started.draft().versionId());
        assertThat(returned).isEqualTo(started.draft().revision() + 1).isEqualTo(api.revision(pieceId));
        PayStructureVersionResponse.Component night = component(copied.draft(), NIGHT_ALLOWANCE);
        PayStructureDraftResponse saved = ok(api.asSuperAdmin(() -> controller.updateComponent(pieceId,
                night.componentId(), Form.from(night).limits("0", "100").update(returned))));
        assertThat(component(saved.draft(), NIGHT_ALLOWANCE).companyMax()).isEqualByComparingTo("100");
        assertThat(saved.draft().revision()).isEqualTo(returned + 1);
    }
}
