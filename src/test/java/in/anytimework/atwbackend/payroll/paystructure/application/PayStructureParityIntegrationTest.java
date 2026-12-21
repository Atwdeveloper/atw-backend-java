package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.AdminPayStructureController;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayComponentValidationResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivationCheckResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureDraftResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.RuleProblemResponse;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.Form;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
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
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.category;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.component;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.named;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.off;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTestClient.on;
import static in.anytimework.atwbackend.payroll.paystructure.application.RuleCodes.*;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.FLAT_AMOUNT;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.PCT_OF_COMPONENTS;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.PCT_OF_PAY_RATE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.ALLOWANCE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.BALANCE_OF_PAY_RATE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.BASIC_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.CANCELLATION_COMPENSATION;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.EARNED_LEAVE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.FESTIVAL_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.NIGHT_ALLOWANCE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.OTHER_EXTRA_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.OVERTIME_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.STATUTORY_BONUS;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.WEEK_OFF_WORK_PAY;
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
 * Design §11 "parity": the rule checker's answer for one draft is the same wherever it is read. For each draft state
 * below it asserts
 * <ol>
 *   <li>a no-op validate of an existing component, the response of the write that made the state (Copy's or the last
 *       Save's {@code draft.checks}) and GET #4's {@code checks} are the same list of
 *       {@code (severity, code, componentId, detailId, message)};</li>
 *   <li>the activation-check BLOCK items that carry a {@code check()} code cover exactly {@code check()}'s BLOCKs, in
 *       both directions (and each {@code check()} warning is its own ⚠️ line);</li>
 *   <li>a Save that would add a problem is refused with exactly design D6's set: its 422 {@code fieldErrors} are
 *       validate's {@code problems} for the same body, and the codes are the ones the rules predict; a Save D6
 *       allows is accepted, whatever old problems the draft has.</li>
 * </ol>
 *
 * <p><b>Which state reaches which rule group.</b> Copy copies an activated (so check()-clean) version, and every Save
 * refuses its own problems and the BLOCKs it adds, so no check() BLOCK can be reached by both ways:
 * <ul>
 *   <li>{@link #sharedState_reachedByCopyAndBySaves_givesTheSameChecksBothWays}: one Hourly draft state reached once
 *       by Copy and once by Saves, with the same component ids. Its blocks are the activation-only ones both ways can
 *       reach (the effective date after the latest version, a switched-on category inactive in the law on the date);
 *       its check() findings are warnings (an inactive base item, a gap).</li>
 *   <li>{@link #copyOnly_namesAndBaseBlocks_eachSaveIsJudgedOnItsOwn}: what only Copy can leave behind (a name
 *       another identity has here and in an earlier version, a base item that no longer exists, an emptied base).</li>
 *   <li>{@link #savesOnly_baseLaterThroughStatusChanges_andTheActivationOnlyBlocks}: what only Saves can leave behind
 *       (an allowance above an item of its base, via two status changes; the legal-minimum, negative-line, EL-floor
 *       and category blocks).</li>
 *   <li>{@link #writerBuilt_theGroupsNoEndpointCanStore_areReportedTheSameEverywhere}: the groups no endpoint can
 *       store at all (a method not allowed, the other base reasons, over 100%, a missing built-in, the field
 *       rules), written straight through {@link PayStructureVersionWriter} the way a bad Copy could.</li>
 * </ul>
 * Never storable at all (a database CHECK, unique index or foreign key refuses the row), so no test can build them:
 * {@code BUILT_IN_DUPLICATE}, {@code NAME_REQUIRED}, {@code NAME_TOO_LONG} / {@code PAYSLIP_NAME_TOO_LONG} (the
 * column is as long as the limit), {@code METHOD_REQUIRED}, {@code VALUE_INVALID}, {@code COMPANY_MIN_NEGATIVE},
 * {@code LIMITS_ORDER}, {@code CEILING_NOT_BONUS}, {@code STARTS_AFTER_*} and {@code CATEGORY_UNKNOWN}.</p>
 *
 * <p>{@code @Transactional}: every test rolls back to the seeds. Payroll rates are never touched.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PayStructureParityIntegrationTest {

    /** Codes only the Activate dialog gives (never {@code check()}). */
    private static final Set<String> ACTIVATION_ONLY = Set.of(NEGATIVE_LINE, BONUS_BELOW_MIN, EL_BELOW_FLOOR,
            OT_BELOW_MIN, BONUS_INACTIVE, EL_INACTIVE, LEGAL_LIMIT_MISSING, SETTING_MISSING, DATE_PAST,
            DATE_NOT_AFTER_LATEST, CATEGORY_INACTIVE_IN_LAW);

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
    private PayStructureLoader loader;
    @Autowired
    private PayStructureVersionWriter writer;
    @Autowired
    private Clock clock;

    private PayStructureTestClient api;

    @BeforeEach
    void signIn() {
        UUID admin = PayStructureTestClient.saveSuperAdmin(adminUsers, passwordEncoder, "pay-structure-parity",
                "Parity Actor");
        api = new PayStructureTestClient(controller, structures, jwtAuthenticationConverter, admin);
    }

    // ================================================================================================== helpers

    /** One finding as the parity assertions compare it. */
    private record CheckRow(RuleProblem.Severity severity, String code, UUID componentId, UUID detailId,
                            String message) {
    }

    /** The BLOCKs, then the warnings, in the checker's order. */
    private static List<CheckRow> rows(PayStructureVersionResponse.Checks checks) {
        List<CheckRow> out = new ArrayList<>();
        checks.blocks().forEach(p -> out.add(row(p)));
        checks.warnings().forEach(p -> out.add(row(p)));
        return out;
    }

    private static CheckRow row(RuleProblemResponse p) {
        return new CheckRow(p.severity(), p.code(), p.componentId(), p.detailId(), p.message());
    }

    private static List<String> codes(List<RuleProblemResponse> problems) {
        return problems.stream().map(RuleProblemResponse::code).toList();
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private static void assertActivated(PayStructureDraftResponse response) {
        assertThat(response.draft().state()).isEqualTo(PayStructureVersionState.ACTIVE);
    }

    /** A new law category whose first version starts {@code from} (active, everyone, one company row). */
    private UUID newCategory(String code, String name, LocalDate from) {
        return statutoryService.createCategory(new CreateStatutoryCategoryCommand(code, name,
                new StatutoryProposal(from, false, "Integration test", new StatutorySnapshot(true,
                        EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH, false,
                        List.of(new StatutorySnapshot.Row(null, name + " Row", PaidBy.COMPANY, "Not in any file", true,
                                new BigDecimal("1"), null, null, null, StatutoryRounding.UP)))))).categoryId();
    }

    /**
     * Assertion (1): a no-op validate of the {@code noOpKind} component (its form exactly as stored), the write's
     * response {@code checks} and GET #4's {@code checks} are the same list. Returns that list.
     */
    private List<CheckRow> assertOneCheckList(UUID structureId, PayStructureVersionResponse.Checks fromWrite,
                                              ComponentKind noOpKind) {
        PayStructureVersionResponse draft = api.draftOf(structureId);
        PayStructureVersionResponse.Component c = component(draft, noOpKind);
        PayComponentValidationResponse noOp = api.validateEdit(structureId, c.componentId(), Form.from(c));
        List<CheckRow> fromGet = rows(draft.checks());
        assertThat(rows(noOp.checks())).as("a no-op validate of %s", c.name()).isEqualTo(fromGet);
        assertThat(rows(fromWrite)).as("the write's response").isEqualTo(fromGet);
        return fromGet;
    }

    /**
     * Assertion (2): the activation-check BLOCK items that carry a check() code cover exactly the check() BLOCKs (for
     * every block an item of its code naming its component; every such item backed by blocks of its code, naming only
     * their components and details), and every check() warning is its own ⚠️ line. Returns the activation check.
     */
    private PayStructureActivationCheckResponse assertActivationCoversCheck(UUID structureId, LocalDate date,
                                                                            PayStructureVersionResponse.Checks checks) {
        PayStructureActivationCheckResponse activation = api.check(structureId, date);
        List<PayStructureActivationCheckResponse.Item> checkItems = activation.items().stream()
                .filter(i -> i.status() == ActivationItem.Status.BLOCK && !ACTIVATION_ONLY.contains(i.code()))
                .toList();
        for (RuleProblemResponse block : checks.blocks()) {
            assertThat(checkItems).as("a BLOCK line for %s", block).anySatisfy(item -> {
                assertThat(item.code()).isEqualTo(block.code());
                if (block.componentId() != null) {
                    assertThat(item.componentIds()).contains(block.componentId());
                }
            });
        }
        for (PayStructureActivationCheckResponse.Item item : checkItems) {
            List<RuleProblemResponse> backing = checks.blocks().stream()
                    .filter(b -> b.code().equals(item.code())).toList();
            assertThat(backing).as("check() BLOCKs behind the line “%s”", item.text()).isNotEmpty();
            Set<UUID> mentioned = new HashSet<>();
            backing.forEach(b -> {
                if (b.componentId() != null) {
                    mentioned.add(b.componentId());
                }
                if (b.detailId() != null) {
                    mentioned.add(b.detailId());
                }
            });
            assertThat(mentioned).as("the line “%s” names only their components", item.text())
                    .containsAll(item.componentIds());
        }
        for (RuleProblemResponse warning : checks.warnings()) {
            assertThat(activation.items()).as("a ⚠️ line for %s", warning).contains(
                    new PayStructureActivationCheckResponse.Item(ActivationItem.Status.WARN, warning.message(),
                            warning.code(), warning.componentId() == null ? List.of() : List.of(warning.componentId())));
        }
        long blocks = activation.items().stream().filter(i -> i.status() == ActivationItem.Status.BLOCK).count();
        assertThat(activation.blockCount()).isEqualTo((int) blocks);
        assertThat(activation.canActivate()).isEqualTo(blocks == 0);
        return activation;
    }

    private static List<String> blockCodes(PayStructureActivationCheckResponse activation) {
        return activation.items().stream().filter(i -> i.status() == ActivationItem.Status.BLOCK)
                .map(PayStructureActivationCheckResponse.Item::code).toList();
    }

    /**
     * Assertion (3) for a new component: validate first, then Save the same body. With no {@code refusedWith} the
     * Save must be accepted (and validate ok); otherwise validate's problems have exactly these codes and the Save's
     * 422 lists exactly them (same fields and texts, one-or-many headline). Returns what happened, for comparing two
     * ways to the same state.
     */
    private String saveNew(UUID structureId, PaySection section, Form form, String... refusedWith) {
        PayComponentValidationResponse validated = api.validateNew(structureId, section, form);
        if (refusedWith.length == 0) {
            assertThat(validated.problems()).as("%s is allowed", form).isEmpty();
            assertThat(validated.ok()).isTrue();
            PayStructureDraftResponse saved = api.add(structureId, section, form);
            assertThat(saved.componentId()).isNotNull();
            return "added " + form;
        }
        assertThat(codes(validated.problems())).as("validate of %s", form).containsExactly(refusedWith);
        BusinessRuleException refused = api.refused(BusinessRuleException.class, () -> controller.addComponent(
                structureId, form.add(section, api.revision(structureId))));
        assertSameAsValidate(validated, refused);
        return "refused " + form + ": " + refused.getFieldErrors();
    }

    /** {@link #saveNew} for an edit; an accepted edit's draft also has validate's {@code checks} exactly. */
    private String saveEdit(UUID structureId, UUID componentId, Form form, String... refusedWith) {
        PayComponentValidationResponse validated = api.validateEdit(structureId, componentId, form);
        if (refusedWith.length == 0) {
            assertThat(validated.problems()).as("%s is allowed", form).isEmpty();
            assertThat(validated.ok()).isTrue();
            PayStructureDraftResponse saved = api.update(structureId, componentId, form);
            assertThat(rows(saved.draft().checks())).as("the saved draft is what validate said")
                    .isEqualTo(rows(validated.checks()));
            assertThat(saved.warnings()).isEqualTo(validated.warnings());
            return "saved " + form;
        }
        assertThat(codes(validated.problems())).as("validate of %s", form).containsExactly(refusedWith);
        BusinessRuleException refused = api.refused(BusinessRuleException.class, () -> controller.updateComponent(
                structureId, componentId, form.update(api.revision(structureId))));
        assertSameAsValidate(validated, refused);
        return "refused " + form + ": " + refused.getFieldErrors();
    }

    private static void assertSameAsValidate(PayComponentValidationResponse validated, BusinessRuleException saved) {
        assertThat(validated.ok()).isFalse();
        assertThat(saved.getFieldErrors()).isEqualTo(validated.problems().stream()
                .map(p -> new ApiError.FieldError(p.field(), p.message())).toList());
        int n = validated.problems().size();
        assertThat(saved).hasMessage(n == 1 ? validated.problems().get(0).message()
                : "The change has " + n + " problems. Fix them and try again.");
    }

    // ================================================================================================== state S

    /**
     * One Hourly draft state S reached twice: by Copy (from a Daily v2 that holds S) and by Saves (after discarding
     * the copy and starting again). Hourly v2 already has "Shift Allowance", so both ways use the same identities.
     *
     * <p>S: Shift Allowance = 10% of HRA, ticked for EPF and placed above HRA, which is inactive; Earned Leave
     * inactive; Night Allowance limits ₹0-100; ESIC switched off and a law category that starts in 10 days switched
     * on.</p>
     */
    @Test
    void sharedState_reachedByCopyAndBySaves_givesTheSameChecksBothWays() {
        UUID hourlyId = api.structure(HOURLY).id();
        UUID dailyId = api.structure(DAILY).id();
        api.start(hourlyId);
        UUID hourlyShift = api.add(hourlyId, PAY_RATE_BREAKUP, Form.of("Shift Allowance", PCT_OF_PAY_RATE, "5"))
                .componentId();
        assertActivated(api.activate(hourlyId, today().plusDays(1), "Shift Allowance"));
        UUID scheduled = newCategory("PARITY_SCHED", "Parity Scheduled Law", today().plusDays(10));

        // Daily v2 = S, from the day the category starts (so Daily's own activation passes)
        PayStructureVersionResponse daily = api.start(dailyId).draft();
        UUID dailyHra = component(daily, ALLOWANCE).componentId();
        UUID epf = category(daily, "EPF");
        UUID esic = category(daily, "ESIC");
        UUID dailyShift = api.add(dailyId, PAY_RATE_BREAKUP, Form.of("Shift Allowance", PCT_OF_COMPONENTS, "10")
                .base(dailyHra).ticks(epf)).componentId();
        api.status(dailyId, dailyHra, false);
        api.order(dailyId, dailyShift, dailyHra);
        api.status(dailyId, component(daily, EARNED_LEAVE).componentId(), false);
        api.update(dailyId, component(daily, NIGHT_ALLOWANCE).componentId(),
                Form.from(component(daily, NIGHT_ALLOWANCE)).limits("0", "100"));
        api.switchRow(dailyId, off(esic), on(scheduled));
        assertActivated(api.activate(dailyId, today().plusDays(10), "Parity state S"));

        // ---- way 1: Copy
        PayStructureDraftResponse copied = api.copy(hourlyId, dailyId);
        assertThat(copied.message()).isEqualTo("Copied Daily into the Hourly draft. Review it, then Activate.");
        assertThat(copied.warnings()).isEmpty();
        assertThat(named(copied.draft(), "Shift Allowance").componentId()).as("matched by name")
                .isEqualTo(hourlyShift);
        List<CheckRow> viaCopy = assertOneCheckList(hourlyId, copied.draft().checks(), BASIC_PAY);
        PayStructureVersionResponse copyView = api.draftOf(hourlyId);
        PayStructureActivationCheckResponse copyCheck = assertActivationCoversCheck(hourlyId, today().plusDays(1),
                copied.draft().checks());
        List<String> copySaves = sharedStateSaves(hourlyId);
        api.discard(hourlyId);

        // ---- way 2: Saves, each one validated first
        PayStructureVersionResponse started = api.start(hourlyId).draft();
        UUID hra = component(started, ALLOWANCE).componentId();
        PayStructureVersionResponse.Component shift = named(started, "Shift Allowance");
        assertThat(shift.componentId()).isEqualTo(hourlyShift);
        saveEdit(hourlyId, hourlyShift, Form.from(shift).method(PCT_OF_COMPONENTS).value("10").base(hra).ticks(epf));
        api.status(hourlyId, hra, false);
        api.order(hourlyId, hourlyShift, hra);
        api.status(hourlyId, component(started, EARNED_LEAVE).componentId(), false);
        saveEdit(hourlyId, component(started, NIGHT_ALLOWANCE).componentId(),
                Form.from(component(started, NIGHT_ALLOWANCE)).limits("0", "100"));
        PayStructureDraftResponse lastSave = api.switchRow(hourlyId, off(esic), on(scheduled));
        List<CheckRow> viaSaves = assertOneCheckList(hourlyId, lastSave.draft().checks(), BASIC_PAY);
        PayStructureVersionResponse savesView = api.draftOf(hourlyId);
        PayStructureActivationCheckResponse savesCheck = assertActivationCoversCheck(hourlyId, today().plusDays(1),
                lastSave.draft().checks());

        // ---- the same state, the same answers
        assertThat(viaSaves).as("Copy and Saves give the same check list").isEqualTo(viaCopy);
        assertThat(savesView.sections()).as("the same components, settings and markers")
                .isEqualTo(copyView.sections());
        assertThat(savesView.statutoryCategories()).isEqualTo(copyView.statutoryCategories());
        assertThat(savesView.statutoryText()).isEqualTo(copyView.statutoryText());
        assertThat(savesCheck.items()).as("the same Activate dialog").isEqualTo(copyCheck.items());
        assertThat(viaCopy).extracting(CheckRow::severity, CheckRow::code, CheckRow::componentId)
                .containsExactly(
                        tuple(RuleProblem.Severity.WARN, BASE_INACTIVE, hourlyShift),
                        tuple(RuleProblem.Severity.WARN, BASE_INACTIVE, component(savesView, WEEK_OFF_WORK_PAY)
                                .componentId()),
                        tuple(RuleProblem.Severity.WARN, BASE_INACTIVE, component(savesView, FESTIVAL_PAY)
                                .componentId()),
                        tuple(RuleProblem.Severity.WARN, GAP, hourlyShift));
        assertThat(blockCodes(copyCheck)).as("S's blocks are the activation-only ones both ways reach")
                .containsExactly(DATE_NOT_AFTER_LATEST, CATEGORY_INACTIVE_IN_LAW);
        assertThat(blockCodes(api.check(hourlyId, today().minusDays(1)))).contains(DATE_PAST);
        assertThat(sharedStateSaves(hourlyId)).as("each Save is judged the same both ways").isEqualTo(copySaves);
    }

    /**
     * Assertion (3) on state S: the Saves an admin could try, refused or accepted exactly as D6 says. The accepted
     * ones come last because they change the draft.
     */
    private List<String> sharedStateSaves(UUID hourlyId) {
        PayStructureVersionResponse s = api.draftOf(hourlyId);
        PayStructureVersionResponse.Component shift = named(s, "Shift Allowance");
        // by name: Shift Allowance is the first ALLOWANCE row in S
        UUID hra = named(s, "House Rent Allowance").componentId();
        UUID balance = component(s, BALANCE_OF_PAY_RATE).componentId();
        UUID bonus = component(s, STATUTORY_BONUS).componentId();
        PayStructureVersionResponse.Component night = component(s, NIGHT_ALLOWANCE);
        List<String> outcomes = new ArrayList<>();
        outcomes.add(saveNew(hourlyId, PAY_RATE_BREAKUP, Form.of("  shift   ALLOWANCE ", PCT_OF_PAY_RATE, "1"),
                NAME_TAKEN_HERE));
        outcomes.add(saveNew(hourlyId, PAY_RATE_BREAKUP, Form.of("Big Allowance", PCT_OF_PAY_RATE, "60"),
                PCT_OVER_100));
        outcomes.add(saveNew(hourlyId, PAY_RATE_BREAKUP, Form.of("Tool Allowance", FLAT_AMOUNT, "10"),
                METHOD_NOT_ALLOWED));
        outcomes.add(saveNew(hourlyId, EXTRA_PAY, Form.of("Bonus Top-up", PCT_OF_COMPONENTS, "10")
                .paidWhen(PayEvent.EVERY_SHIFT).base(bonus), BASE_NOT_BREAKUP));
        // Design D18: HRA is inactive now, so Shift Allowance may not keep it; the balance is never offered
        outcomes.add(saveEdit(hourlyId, shift.componentId(), Form.from(shift).base(hra, balance),
                BASE_INACTIVE, BASE_IS_BALANCE));
        outcomes.add(saveEdit(hourlyId, night.componentId(), Form.from(night).value("50")));
        outcomes.add(saveNew(hourlyId, EXTRA_PAY, Form.of("Site Allowance", FLAT_AMOUNT, "50").limits("0", "100")
                .paidWhen(PayEvent.EVERY_SHIFT)));
        return outcomes;
    }

    // ================================================================================================== Copy only

    /**
     * What only Copy can leave in a draft. Daily v2 adds Shift Allowance, puts it in the Overtime base and adds an
     * "Overtime Benefit" on Overtime Pay alone; Piece Rate v2 adds a plain extra pay named "Overtime Pay" (Piece Rate
     * has no built-in Overtime Pay).
     * <ul>
     *   <li>Piece Rate → Daily: the plain "Overtime Pay" gets a new identity, whose name Daily's built-in had in v1;
     *       the built-in is kept (Piece Rate lacks it) with its base, whose Shift Allowance is not copied.</li>
     *   <li>Daily → Piece Rate: Overtime Pay is never copied into Piece Rate, so the benefit's base empties.</li>
     * </ul>
     */
    @Test
    void copyOnly_namesAndBaseBlocks_eachSaveIsJudgedOnItsOwn() {
        UUID dailyId = api.structure(DAILY).id();
        UUID pieceId = api.structure(PIECE_RATE).id();
        PayStructureVersionResponse daily = api.start(dailyId).draft();
        UUID dailyBasic = component(daily, BASIC_PAY).componentId();
        UUID dailyOvertime = component(daily, OVERTIME_PAY).componentId();
        UUID dailyShift = api.add(dailyId, PAY_RATE_BREAKUP, Form.of("Shift Allowance", PCT_OF_PAY_RATE, "5"))
                .componentId();
        api.update(dailyId, dailyOvertime, Form.from(component(daily, OVERTIME_PAY)).base(dailyBasic, dailyShift));
        api.add(dailyId, BENEFITS, Form.of("Overtime Benefit", PCT_OF_COMPONENTS, "1").inside(false)
                .base(dailyOvertime));
        assertActivated(api.activate(dailyId, today().plusDays(1), "Copy sources"));
        api.start(pieceId);
        api.add(pieceId, EXTRA_PAY, Form.of("Overtime Pay", FLAT_AMOUNT, "10").paidWhen(PayEvent.EVERY_SHIFT));
        assertActivated(api.activate(pieceId, today().plusDays(1), "A plain extra pay named Overtime Pay"));

        // ---- Piece Rate → Daily
        PayStructureDraftResponse intoDaily = api.copy(dailyId, pieceId);
        PayStructureVersionResponse d = intoDaily.draft();
        UUID plain = d.sections().stream().flatMap(s -> s.components().stream())
                .filter(c -> c.kind() == OTHER_EXTRA_PAY).findFirst().orElseThrow().componentId();
        assertThat(plain).isNotIn(dailyOvertime, dailyShift);
        assertThat(intoDaily.message()).isEqualTo("Copied Piece Rate into the Daily draft. Review it, then Activate. "
                + "The rule checker found 3 things to fix first: Activate… lists them.");
        assertThat(intoDaily.warnings()).isEmpty();
        assertThat(d.checks().blocks()).extracting(RuleProblemResponse::code, RuleProblemResponse::componentId,
                        RuleProblemResponse::detailId)
                .containsExactly(
                        tuple(BASE_MISSING, dailyOvertime, dailyShift),
                        tuple(NAME_TAKEN_OTHER_VERSION, plain, dailyOvertime),
                        tuple(NAME_TAKEN_HERE, dailyOvertime, plain));
        assertOneCheckList(dailyId, d.checks(), BASIC_PAY);
        PayStructureActivationCheckResponse dailyCheck = assertActivationCoversCheck(dailyId, today().plusDays(2),
                d.checks());
        assertThat(dailyCheck.items()).contains(new PayStructureActivationCheckResponse.Item(
                ActivationItem.Status.BLOCK, "Duplicate names: Overtime Pay", NAME_TAKEN_HERE,
                List.of(dailyOvertime, plain)));

        PayStructureVersionResponse.Component night = component(d, NIGHT_ALLOWANCE);
        PayStructureVersionResponse.Component overtime = component(d, OVERTIME_PAY);
        PayStructureVersionResponse.Component plainRow = PayStructureTestClient.byId(d, plain);
        saveEdit(dailyId, night.componentId(), Form.from(night).limits("0", "100"));
        saveEdit(dailyId, overtime.componentId(), Form.from(overtime), NAME_TAKEN_HERE, BASE_MISSING);
        saveNew(dailyId, EXTRA_PAY, Form.of("overtime PAY", FLAT_AMOUNT, "5").paidWhen(PayEvent.EVERY_SHIFT),
                NAME_TAKEN_HERE);
        saveEdit(dailyId, plain, Form.from(plainRow).name("Shift Bonus Pay"));
        saveEdit(dailyId, overtime.componentId(), Form.from(overtime).base(dailyBasic));
        assertThat(api.draftOf(dailyId).checks().blocks()).as("fixed one save at a time").isEmpty();

        // ---- Daily → Piece Rate
        PayStructureDraftResponse intoPiece = api.copy(pieceId, dailyId);
        PayStructureVersionResponse p = intoPiece.draft();
        PayStructureVersionResponse.Component benefit = named(p, "Overtime Benefit");
        assertThat(intoPiece.message()).isEqualTo("Copied Daily into the Piece Rate draft. Review it, then Activate. "
                + "The rule checker found 1 thing to fix first: Activate… lists them.");
        assertThat(intoPiece.warnings()).extracting(RuleProblemResponse::code, RuleProblemResponse::componentId,
                        RuleProblemResponse::detailId, RuleProblemResponse::message)
                .containsExactly(tuple(BASE_OTHER_STRUCTURE, benefit.componentId(), dailyOvertime,
                        "Overtime Benefit: Overtime Pay is not copied into Piece Rate, so it was removed from its base."));
        assertThat(p.checks().blocks()).extracting(RuleProblemResponse::code, RuleProblemResponse::componentId)
                .containsExactly(tuple(BASE_EMPTY, benefit.componentId()));
        assertOneCheckList(pieceId, p.checks(), BASIC_PAY);
        assertActivationCoversCheck(pieceId, today().plusDays(2), p.checks());
        saveEdit(pieceId, benefit.componentId(), Form.from(benefit), BASE_EMPTY);
        saveEdit(pieceId, benefit.componentId(), Form.from(benefit).base(component(p, BASIC_PAY).componentId()));
        assertThat(api.draftOf(pieceId).checks().blocks()).isEmpty();
    }

    // ================================================================================================== Saves only

    /**
     * What only Saves can leave in a draft, on Daily: Food Allowance off, Shift Allowance (10% of Food) moved above
     * it, Food back on (the move was fine while Food was off; switching it on is never refused for this, it only warns,
     * design D23); the Bonus lower limit below the legal minimum; a Festival lower limit below 1× (a negative line);
     * a category that starts later switched on. And on Salary an Earned Leave lower limit below the EL floor.
     */
    @Test
    void savesOnly_baseLaterThroughStatusChanges_andTheActivationOnlyBlocks() {
        UUID dailyId = api.structure(DAILY).id();
        PayStructureVersionResponse daily = api.start(dailyId).draft();
        UUID hra = component(daily, ALLOWANCE).componentId();
        UUID food = api.add(dailyId, PAY_RATE_BREAKUP, Form.of("Food Allowance", PCT_OF_PAY_RATE, "2"))
                .componentId();
        UUID shift = api.add(dailyId, PAY_RATE_BREAKUP, Form.of("Shift Allowance", PCT_OF_COMPONENTS, "10")
                .base(food)).componentId();
        api.status(dailyId, food, false);
        api.order(dailyId, hra, shift, food);
        PayStructureDraftResponse foodOn = api.status(dailyId, food, true);
        assertThat(foodOn.warnings()).extracting(RuleProblemResponse::code, RuleProblemResponse::severity,
                        RuleProblemResponse::componentId, RuleProblemResponse::detailId)
                .contains(tuple(BASE_LATER, RuleProblem.Severity.BLOCK, shift, food));
        saveEdit(dailyId, component(daily, STATUTORY_BONUS).componentId(),
                Form.from(component(daily, STATUTORY_BONUS)).limits("5", "8.33"));
        saveEdit(dailyId, component(daily, FESTIVAL_PAY).componentId(),
                Form.from(component(daily, FESTIVAL_PAY)).limits("0.5", "3"));
        UUID scheduled = newCategory("PARITY_LATER", "Parity Later Law", today().plusDays(10));
        PayStructureDraftResponse last = api.switchRow(dailyId, on(scheduled));

        PayStructureVersionResponse.Checks checks = last.draft().checks();
        assertThat(checks.blocks()).extracting(RuleProblemResponse::code, RuleProblemResponse::componentId,
                        RuleProblemResponse::detailId, RuleProblemResponse::message)
                .containsExactly(tuple(BASE_LATER, shift, food,
                        "Shift Allowance uses Food Allowance, which is worked out after it."));
        assertOneCheckList(dailyId, checks, BASIC_PAY);
        PayStructureActivationCheckResponse activation = assertActivationCoversCheck(dailyId, today().plusDays(1),
                checks);
        assertThat(blockCodes(activation)).containsExactly(BASE_LATER, NEGATIVE_LINE, BONUS_BELOW_MIN,
                CATEGORY_INACTIVE_IN_LAW);

        PayStructureVersionResponse now = api.draftOf(dailyId);
        PayStructureVersionResponse.Component shiftRow = PayStructureTestClient.byId(now, shift);
        saveEdit(dailyId, shift, Form.from(shiftRow), BASE_LATER);
        saveEdit(dailyId, component(now, NIGHT_ALLOWANCE).componentId(),
                Form.from(component(now, NIGHT_ALLOWANCE)).limits("0", "100"));
        PayStructureDraftResponse moved = api.order(dailyId, hra, food, shift);
        assertThat(moved.draft().checks().blocks()).as("the order that fixes it is accepted").isEmpty();

        UUID salaryId = api.structure(SALARY).id();
        PayStructureVersionResponse salary = api.start(salaryId).draft();
        PayStructureVersionResponse.Component el = component(salary, EARNED_LEAVE);
        PayStructureDraftResponse lowEl = api.update(salaryId, el.componentId(), Form.from(el).limits("0", "3"));
        assertThat(lowEl.draft().checks().blocks()).isEmpty();
        PayStructureActivationCheckResponse salaryCheck = assertActivationCoversCheck(salaryId, today().plusDays(1),
                lowEl.draft().checks());
        assertThat(blockCodes(salaryCheck)).containsExactly(EL_BELOW_FLOOR);
    }

    // ================================================================================================== writer built

    /**
     * The groups no endpoint can store (each Save refuses them, and Copy only copies an activated version): written
     * straight into a Daily draft through {@link PayStructureVersionWriter}, as a bad Copy could. The database takes
     * every row; the checker reports one finding per group, and validate, GET and the Activate dialog agree. A clean
     * new component is still accepted; a Save of a broken one is refused with its own problems only.
     */
    @Test
    void writerBuilt_theGroupsNoEndpointCanStore_areReportedTheSameEverywhere() {
        UUID dailyId = api.structure(DAILY).id();
        PayStructureVersionResponse started = api.start(dailyId).draft();
        UUID draftId = started.versionId();
        UUID epf = category(started, "EPF");
        PayStructureSpec spec = loader.loadSpec(draftId, DAILY);
        ComponentSpec basic = spec.builtIn(BASIC_PAY).orElseThrow();
        ComponentSpec hra = spec.components().stream().filter(c -> c.kind() == ALLOWANCE).findFirst().orElseThrow();
        ComponentSpec balance = spec.builtIn(BALANCE_OF_PAY_RATE).orElseThrow();
        ComponentSpec bonus = spec.builtIn(STATUTORY_BONUS).orElseThrow();
        ComponentSpec el = spec.builtIn(EARNED_LEAVE).orElseThrow();
        ComponentSpec overtime = spec.builtIn(OVERTIME_PAY).orElseThrow();
        ComponentSpec night = spec.builtIn(NIGHT_ALLOWANCE).orElseThrow();
        ComponentSpec weekOff = spec.builtIn(WEEK_OFF_WORK_PAY).orElseThrow();
        ComponentSpec festival = spec.builtIn(FESTIVAL_PAY).orElseThrow();
        ComponentSpec cancellation = spec.builtIn(CANCELLATION_COMPENSATION).orElseThrow();
        UUID odd = writer.createIdentity(dailyId, OTHER_EXTRA_PAY);

        PayStructureSpec broken = spec
                // PCT_OVER_100
                .withComponent(changed(basic, basic.name(), basic.method(), "95", null, null, basic.baseComponentIds(),
                        basic.statutoryCategoryIds(), null))
                // NAME_TAKEN_HERE, BASE_IS_BALANCE
                .withComponent(changed(hra, "Basic  pay", hra.method(), "50", null, null,
                        ids(basic.componentId(), balance.componentId()), hra.statutoryCategoryIds(), null))
                // NOT_APPLICABLE
                .withComponent(balance.withBaseComponentIds(ids(basic.componentId())))
                // BASE_OTHER_BENEFIT
                .withComponent(bonus.withBaseComponentIds(ids(basic.componentId(), el.componentId())))
                // METHOD_NOT_ALLOWED
                .withComponent(changed(overtime, overtime.name(), FLAT_AMOUNT, "10", "10", "10", Set.of(),
                        overtime.statutoryCategoryIds(), null))
                // BUILT_IN_MISSING
                .without(night.componentId())
                // BASE_NOT_BREAKUP
                .withComponent(weekOff.withBaseComponentIds(ids(basic.componentId(), bonus.componentId())))
                // BASE_NOT_WAGES
                .withComponent(festival.withBaseComponentIds(ids(basic.componentId(), cancellation.componentId())))
                // NOT_WAGES
                .withComponent(changed(cancellation, cancellation.name(), null, null, null, null, Set.of(), ids(epf),
                        null))
                // VALUE_OUT_OF_RANGE, LIMITS_OUT_OF_RANGE, PAID_WHEN_INVALID
                .withComponent(new ComponentSpec(odd, OTHER_EXTRA_PAY, "Odd Pay", "Odd Pay", true, 6, FLAT_AMOUNT,
                        new BigDecimal("2000000"), false, BigDecimal.ZERO, new BigDecimal("2000000"), false, Set.of(),
                        Set.of(), false, PayEvent.OVERTIME_HOURS, null));
        writer.replaceContent(dailyId, draftId, broken);

        PayStructureVersionResponse draft = api.draftOf(dailyId);
        assertThat(draft.checks().blocks()).extracting(RuleProblemResponse::code, RuleProblemResponse::componentId)
                .containsExactly(
                        tuple(METHOD_NOT_ALLOWED, overtime.componentId()),
                        tuple(BASE_IS_BALANCE, hra.componentId()),
                        tuple(BASE_OTHER_BENEFIT, bonus.componentId()),
                        tuple(BASE_NOT_BREAKUP, weekOff.componentId()),
                        tuple(BASE_NOT_WAGES, festival.componentId()),
                        tuple(PCT_OVER_100, null),
                        tuple(BUILT_IN_MISSING, null),
                        tuple(NAME_TAKEN_HERE, hra.componentId()),
                        tuple(NOT_APPLICABLE, balance.componentId()),
                        tuple(NOT_WAGES, cancellation.componentId()),
                        tuple(VALUE_OUT_OF_RANGE, odd),
                        tuple(LIMITS_OUT_OF_RANGE, odd),
                        tuple(PAID_WHEN_INVALID, odd));
        assertOneCheckList(dailyId, draft.checks(), BASIC_PAY);
        assertOneCheckList(dailyId, draft.checks(), EARNED_LEAVE);
        PayStructureActivationCheckResponse activation = assertActivationCoversCheck(dailyId, today().plusDays(1),
                draft.checks());
        assertThat(activation.items()).contains(
                new PayStructureActivationCheckResponse.Item(ActivationItem.Status.BLOCK,
                        "Needs its built-in Night Allowance", BUILT_IN_MISSING, List.of()),
                // names as stored (design D1 / R19): the writer stored the double space
                new PayStructureActivationCheckResponse.Item(ActivationItem.Status.BLOCK,
                        "Duplicate names: Basic  pay", NAME_TAKEN_HERE,
                        List.of(hra.componentId(), basic.componentId())));

        PayStructureVersionResponse.Component hraRow = PayStructureTestClient.byId(draft, hra.componentId());
        saveEdit(dailyId, hra.componentId(), Form.from(hraRow), NAME_TAKEN_HERE, BASE_IS_BALANCE, PCT_OVER_100);
        saveNew(dailyId, EXTRA_PAY, Form.of("Site Allowance", FLAT_AMOUNT, "50").limits("0", "100")
                .paidWhen(PayEvent.EVERY_SHIFT));
        assertThat(codes(api.draftOf(dailyId).checks().blocks())).as("its old problems stay, nothing new")
                .isEqualTo(codes(draft.checks().blocks()));
    }

    /** {@code c} with another name, method, value, limits, base, ticks and Paid when (the rest as it is). */
    private static ComponentSpec changed(ComponentSpec c, String name, CalculationMethod method, String value,
                                         String min, String max, Set<UUID> base, Set<UUID> ticks, PayEvent paidWhen) {
        return new ComponentSpec(c.componentId(), c.kind(), name, c.payslipName(), c.active(), c.displayOrder(), method,
                value == null ? null : new BigDecimal(value), c.insidePayRate(), min == null ? null : new BigDecimal(min),
                max == null ? null : new BigDecimal(max), c.countsAsWages(), ticks, base, c.applyBonusCeiling(),
                paidWhen, c.startsAfter());
    }

    private static Set<UUID> ids(UUID... ids) {
        return new LinkedHashSet<>(List.of(ids));
    }
}
