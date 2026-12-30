package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentNameHistory;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.EPF;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.ESIC;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.GRATUITY;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.daily;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.hourly;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.id;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.newId;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.pieceRate;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.salary;
import static in.anytimework.atwbackend.payroll.paystructure.application.RuleCodes.*;
import static in.anytimework.atwbackend.payroll.paystructure.application.RulesTestData.*;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.*;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.*;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent.*;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PaySection.*;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Unit tests (no Spring, no database) for {@link PayStructureRules}, the Pay Structure rule checker: the mockup
 * self-tests that belong to the rules (T3, A1, F01-F13, F21-F23), the base rules B1-B10, the save rules V1-V11, and
 * the design's decisions (D1, D5, D6, D9, D10, D11, D17, D18, D23, the activation slot table, plan rule 10,
 * LEGAL_LIMIT_MISSING, SETTING_MISSING, delete and the Try-it preparation). Every message is asserted verbatim.
 */
class PayStructureRulesTest {

    private static final ActivationItem.Status OK = ActivationItem.Status.OK;
    private static final ActivationItem.Status WARN = ActivationItem.Status.WARN;
    private static final ActivationItem.Status BLOCK = ActivationItem.Status.BLOCK;

    private static final UUID D_BASIC = id(DAILY, BASIC_PAY);
    private static final UUID D_HRA = id(DAILY, ALLOWANCE);
    private static final UUID D_BAL = id(DAILY, BALANCE_OF_PAY_RATE);
    private static final UUID D_BONUS = id(DAILY, STATUTORY_BONUS);
    private static final UUID D_EL = id(DAILY, EARNED_LEAVE);
    private static final UUID D_OT = id(DAILY, OVERTIME_PAY);
    private static final UUID D_NIGHT = id(DAILY, NIGHT_ALLOWANCE);
    private static final UUID D_WEEKOFF = id(DAILY, WEEK_OFF_WORK_PAY);
    private static final UUID D_FESTIVAL = id(DAILY, FESTIVAL_PAY);
    private static final UUID D_CANCEL = id(DAILY, CANCELLATION_COMPENSATION);
    private static final UUID SHIFT = newId("Shift Allowance");

    private static final String OVER_100_SAVE = "This save would make the inside of the pay rate 111.665%, so nothing "
            + "would be left for the balance. It must be 100% or less: lower a %, or set a benefit to Not included.";

    // =================================================================================================================
    // T3, A1: the seeds
    // =================================================================================================================

    @Test
    void t3_pctUse_ofTheDailyHourlyAndPieceRateSeeds_is81665() {
        for (PayStructureSpec seed : List.of(daily(), hourly(), pieceRate())) {
            PctUse use = PayStructureRules.pctUse(seed);
            assertThat(use.used()).isEqualByComparingTo("81.665");
            assertThat(use.balance()).isEqualByComparingTo("18.335");
            assertThat(use.over()).isFalse();
            assertThat(use.balanceName()).isEqualTo("Conveyance Allowance");
            assertThat(use.balanceComponentId()).isEqualTo(id(seed.type(), BALANCE_OF_PAY_RATE));
            assertThat(use.barText()).isEqualTo("Used 81.665% · balance gets 18.335% (Conveyance Allowance)");
            assertThat(use.rowsText()).isEqualTo("Basic Pay 50% + 6.665% for the Included benefits on it · "
                    + "House Rent Allowance 25%. Included benefits count at their upper limit.");
            assertThat(use.rows()).extracting(PctUse.Row::name).containsExactly("Basic Pay", "House Rent Allowance");
            assertThat(use.rows().get(0).pct()).isEqualByComparingTo("50");
            assertThat(use.rows().get(0).load()).isEqualByComparingTo("0.1333");
            assertThat(use.rows().get(0).insideShare()).isEqualByComparingTo("6.665");
            assertThat(use.rows().get(1).pct()).isEqualByComparingTo("25");
            assertThat(use.rows().get(1).load()).isEqualByComparingTo("0");
        }
    }

    @Test
    void t3_pctUse_ofTheSalarySeed_is75() {
        PctUse use = PayStructureRules.pctUse(salary());
        assertThat(use.used()).isEqualByComparingTo("75");
        assertThat(use.balance()).isEqualByComparingTo("25");
        assertThat(use.barText()).isEqualTo("Used 75% · balance gets 25% (Conveyance Allowance)");
        assertThat(use.rowsText())
                .isEqualTo("Basic Pay 50% · House Rent Allowance 25%. Included benefits count at their upper limit.");
    }

    @Test
    void seeds_haveNoRuleProblems() {
        for (PayStructureSpec seed : List.of(salary(), daily(), hourly(), pieceRate())) {
            assertThat(PayStructureRules.check(seed, ctx())).as(seed.type().label()).isEmpty();
            assertThat(PayStructureRules.checkCopy(seed, ctx())).isEmpty();
        }
    }

    @Test
    void a1_activationChecks_ofAFreshDailyDraft_areTheMockupsElevenLines() {
        List<ActivationItem> items =
                PayStructureRules.activationChecks(daily(), ctx(), TOMORROW, SampleOutcome.passed());

        assertThat(items).extracting(ActivationItem::status, ActivationItem::text).containsExactly(
                tuple(OK, "Basic Pay is there (built in, always active)"),
                tuple(OK, "Balance of Pay Rate is there (Conveyance Allowance): last, active, no method"),
                tuple(OK, "Each built-in appears once"),
                tuple(OK, "Every method is allowed where it sits (inside the rate: % only)"),
                tuple(OK, "Every “Of which components?” list uses only components worked out before it"),
                tuple(OK, "Inside the pay rate uses 81.665% (100% or less); the balance gets 18.335%"),
                tuple(OK, "No line below 0 at sample pay rates (minimum wage, 1.5×, 3×)"),
                tuple(OK, "Bonus limits respect the legal minimum (8.33%)"),
                tuple(WARN, "Overtime lower limit 1× is below the legal minimum 2×. Allowed, but companies will see "
                        + "a warning (§2.5)."),
                tuple(OK, "Names are unique"),
                tuple(OK, "Effective date 19-Dec-2026 is not in the past"));
        assertThat(items.get(8).code()).isEqualTo(OT_BELOW_MIN);
        assertThat(items.get(8).componentIds()).containsExactly(D_OT);
        assertThat(items.get(0).code()).isNull();
        assertThat(items.get(0).componentIds()).isEmpty();
    }

    @Test
    void a1_activationChecks_ofFreshHourlySalaryAndPieceRateDrafts_areExactToo() {
        List<ActivationItem> hourly =
                PayStructureRules.activationChecks(hourly(), ctx(), TOMORROW, SampleOutcome.passed());
        List<ActivationItem> salary =
                PayStructureRules.activationChecks(salary(), ctx(), TOMORROW, SampleOutcome.passed());
        List<ActivationItem> piece =
                PayStructureRules.activationChecks(pieceRate(), ctx(), TOMORROW, SampleOutcome.passed());
        String seedRateLine = "Inside the pay rate uses 81.665% (100% or less); the balance gets 18.335%";

        assertThat(hourly).extracting(ActivationItem::status, ActivationItem::code, ActivationItem::text)
                .containsExactly(a1Lines(seedRateLine, true));
        // Salary: 75% inside the rate; its Days-of-Pay EL lower limit 1.25 equals the floor, so item 10 lists nothing.
        assertThat(salary).extracting(ActivationItem::status, ActivationItem::code, ActivationItem::text)
                .containsExactly(a1Lines("Inside the pay rate uses 75% (100% or less); the balance gets 25%", true));
        // Piece Rate has no Overtime, so item 11 lists nothing and there is no warning at all.
        assertThat(piece).extracting(ActivationItem::status, ActivationItem::code, ActivationItem::text)
                .containsExactly(a1Lines(seedRateLine, false));

        assertThat(hourly.get(8).componentIds()).containsExactly(id(HOURLY, OVERTIME_PAY));
        assertThat(salary.get(8).componentIds()).containsExactly(id(SALARY, OVERTIME_PAY));
        assertThat(piece).allSatisfy(item -> assertThat(item.componentIds()).isEmpty());
    }

    // =================================================================================================================
    // F01-F13: flows from the mockup self-test
    // =================================================================================================================

    @Test
    void f01_addAllowance_thenADuplicateNameIsRefusedWithOnlyV2() {
        ComponentSaveEvaluation first = add(daily(), PAY_RATE_BREAKUP, SHIFT,
                newDraft("Shift Allowance", PCT_OF_PAY_RATE, "5"));

        assertThat(first.refusals()).isEmpty();
        assertThat(first.spec().kind()).isEqualTo(ALLOWANCE);
        assertThat(first.spec().active()).isTrue();
        assertThat(first.spec().payslipName()).isEqualTo("Shift Allowance");
        assertThat(breakupNames(first.after()))
                .containsExactly("Basic Pay", "House Rent Allowance", "Shift Allowance", "Conveyance Allowance");
        assertThat(first.saveMessage()).isEqualTo("Added Shift Allowance in the draft. ⚠️ It is not in the "
                + "base of Week-off Work Pay, Festival Pay, so that pay goes down (it takes its share from the "
                + "balance). Tick it there if it should count.");
        assertThat(first.warnings()).extracting(RuleProblem::code, RuleProblem::componentId, RuleProblem::message)
                .containsExactly(tuple(GAP, SHIFT, "Shift Allowance is not in the base of Week-off Work Pay, "
                        + "Festival Pay, but Conveyance Allowance is. Shift Allowance takes its share from Conveyance "
                        + "Allowance, so that pay goes down. Tick Shift Allowance there if it should count."));

        ComponentSaveEvaluation second = add(first.after(), PAY_RATE_BREAKUP, newId("duplicate"),
                newDraft("  shift   ALLOWANCE ", PCT_OF_PAY_RATE, "5"));

        assertThat(second.refusals())
                .extracting(RuleProblem::code, RuleProblem::field, RuleProblem::detailId, RuleProblem::message)
                .containsExactly(tuple(NAME_TAKEN_HERE, "name", SHIFT, "“shift ALLOWANCE” already exists in this Pay "
                        + "Structure (names ignore capital letters and spaces)."));
        assertThat(second.ok()).isFalse();
    }

    @Test
    void d1_namesIgnoreCapitalsAndEverySpace_andClashWithEveryStatus() {
        PayStructureSpec draft = dailyWithShift();

        assertThat(messages(add(draft, PAY_RATE_BREAKUP, newId("x"), newDraft("ShiftAllowance", PCT_OF_PAY_RATE,
                "1")).refusals())).containsExactly(
                "“ShiftAllowance” already exists in this Pay Structure (names ignore capital letters and spaces).");

        PayStructureSpec shiftOff = draft.withComponent(comp(draft, SHIFT).withActive(false));
        assertThat(add(shiftOff, PAY_RATE_BREAKUP, newId("x"), newDraft("shift allowance", PCT_OF_PAY_RATE, "1"))
                .refusals()).extracting(RuleProblem::code, RuleProblem::detailId)
                .containsExactly(tuple(NAME_TAKEN_HERE, SHIFT));

        assertThat(add(draft, BENEFITS, newId("y"), newDraft("conveyance  ALLOWANCE", FLAT_AMOUNT, "10"))
                .refusals()).extracting(RuleProblem::detailId, RuleProblem::message)
                .containsExactly(tuple(D_BAL, "“conveyance ALLOWANCE” already exists in this Pay Structure (names "
                        + "ignore capital letters and spaces)."));
    }

    @Test
    void f02_basicPay_cantBeMadeInactive() {
        assertThat(PayStructureRules.canBeInactive(BASIC_PAY)).isFalse();
        assertThat(PayStructureRules.canBeInactive(ALLOWANCE)).isTrue();
        assertThat(PayStructureRules.canBeInactive(STATUTORY_BONUS)).as("plan §18 AJ-4").isFalse();
        assertThat(PayStructureRules.canBeInactive(EARNED_LEAVE)).as("plan §18 AJ-4").isFalse();
        assertThat(PayStructureRules.canBeInactive(NIGHT_ALLOWANCE)).isTrue();

        StatusChangeEvaluation off = PayStructureRules.evaluateStatusChange(daily(), D_BASIC, false, ctx());

        assertThat(off.refusals()).extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(ALWAYS_ACTIVE, "Basic Pay is always needed, so it can’t be made inactive."));
        assertThat(comp(off.after(), D_BASIC).active()).isTrue();
        assertThat(off.warnings()).isEmpty();
        assertThat(off.ok()).isFalse();
    }

    @Test
    void aj4_bonusAndEarnedLeave_cantBeMadeInactive() {
        PayStructureSpec seed = daily();

        StatusChangeEvaluation bonusOff = PayStructureRules.evaluateStatusChange(seed, D_BONUS, false, ctx());
        StatusChangeEvaluation elOff = PayStructureRules.evaluateStatusChange(seed, D_EL, false, ctx());

        assertThat(bonusOff.refusals()).extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(ALWAYS_ACTIVE, comp(seed, D_BONUS).name()
                        + " is always paid, so it can’t be made inactive."));
        assertThat(elOff.refusals()).extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(ALWAYS_ACTIVE, "Earned Leave is always paid, so it can’t be made inactive."));
        assertThat(comp(bonusOff.after(), D_BONUS).active()).isTrue();
        assertThat(comp(elOff.after(), D_EL).active()).isTrue();
        assertThat(PayStructureRules.evaluateStatusChange(seed, D_BONUS, true, ctx()).refusals())
                .as("switching an active Bonus on again is a no-op, not a refusal").isEmpty();
    }

    @Test
    void bb11_cancellationCompensation_cantBeMadeInactive() {
        PayStructureSpec seed = daily();

        StatusChangeEvaluation off = PayStructureRules.evaluateStatusChange(seed, D_CANCEL, false, ctx());

        assertThat(off.refusals()).extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(ALWAYS_ACTIVE, comp(seed, D_CANCEL).name() + " is charged whenever a company "
                        + "cancels or shortens a vacancy late, so it can’t be made inactive."));
        assertThat(comp(off.after(), D_CANCEL).active()).isTrue();
        assertThat(PayStructureRules.canBeInactive(CANCELLATION_COMPENSATION)).as("plan §18 BB-11").isFalse();
    }

    @Test
    void f03_ofWhichComponents_offersOnlyComponentsWorkedOutBefore() {
        PayStructureSpec draft = dailyWithShift();

        assertThat(names(PayStructureRules.baseCandidates(draft, comp(draft, D_HRA)))).containsExactly("Basic Pay");
        List<BaseCandidate> forIncludedBonus = PayStructureRules.baseCandidates(draft, D_BONUS, BENEFITS, true);
        assertThat(names(forIncludedBonus)).containsExactly("Basic Pay", "House Rent Allowance", "Shift Allowance",
                "Overtime Pay", "Night Allowance", "Week-off Work Pay", "Festival Pay");
        assertThat(names(PayStructureRules.baseCandidates(salary(), id(SALARY, STATUTORY_BONUS), BENEFITS, false)))
                .containsExactly("Basic Pay", "House Rent Allowance", "Conveyance Allowance", "Overtime Pay",
                        "Night Allowance", "Week-off Work Pay", "Festival Pay");
        assertThat(names(PayStructureRules.baseCandidates(draft, null, PAY_RATE_BREAKUP, false)))
                .containsExactly("Basic Pay", "House Rent Allowance", "Shift Allowance");

        assertThat(forIncludedBonus).filteredOn(BaseCandidate::extraPay).extracting(BaseCandidate::label)
                .containsExactly("Overtime Pay (Extra Pay)", "Night Allowance (Extra Pay)",
                        "Week-off Work Pay (Extra Pay)", "Festival Pay (Extra Pay)");
        assertThat(forIncludedBonus.get(0).label()).isEqualTo("Basic Pay");
    }

    @Test
    void f03_anInactiveAllowanceKeepsItsPlace_butIsNeverOffered() {
        PayStructureSpec draft = dailyWithShift();
        PayStructureSpec hraOff = draft.withComponent(comp(draft, D_HRA).withActive(false));

        assertThat(names(PayStructureRules.baseCandidates(hraOff, comp(hraOff, SHIFT)))).containsExactly("Basic Pay");
        assertThat(names(PayStructureRules.baseCandidates(hraOff, comp(hraOff, D_HRA)))).containsExactly("Basic Pay");
        assertThat(names(PayStructureRules.baseCandidates(hraOff, comp(hraOff, D_OT))))
                .containsExactly("Basic Pay", "Shift Allowance", "Conveyance Allowance");
    }

    @Test
    void f04_aNameOfAnotherComponentInAnActiveVersion_isRefused_andAComponentMayTakeBackItsOwn() {
        PayStructureSpec seed = daily();
        RulesContext withHistory = ctx(historyV1(seed));

        ComponentSaveEvaluation rename = PayStructureRules.evaluateComponentSave(seed,
                ComponentDraft.from(comp(seed, D_BASIC)).withName("Basic Salary").withPayslipName("Basic salary"),
                D_BASIC, null, null, withHistory);
        assertThat(rename.refusals()).isEmpty();
        assertThat(rename.spec().name()).isEqualTo("Basic Salary");
        assertThat(rename.spec().payslipName()).isEqualTo("Basic salary");

        ComponentSaveEvaluation reuse = PayStructureRules.evaluateComponentSave(rename.after(),
                newDraft("Basic Pay", PCT_OF_PAY_RATE, "1"), null, PAY_RATE_BREAKUP, newId("reuse"), withHistory);
        assertThat(reuse.refusals()).extracting(RuleProblem::code, RuleProblem::detailId, RuleProblem::message)
                .containsExactly(tuple(NAME_TAKEN_OTHER_VERSION, D_BASIC, "“Basic Pay” was the name of another "
                        + "component in v1. A name belongs to one component for good, so reports never mix two "
                        + "components. Pick another name."));

        ComponentSaveEvaluation back = PayStructureRules.evaluateComponentSave(rename.after(),
                ComponentDraft.from(comp(rename.after(), D_BASIC)).withName("Basic Pay"), D_BASIC, null, null,
                withHistory);
        assertThat(back.refusals()).isEmpty();
    }

    @Test
    void v3_namesTheLowestVersion_andCheckSeesOtherVersionsToo() {
        UUID oldFood = newId("old food");
        RulesContext history = ctx(List.of(new HistoricName(oldFood, 3, null, "Food Allowance"),
                new HistoricName(oldFood, 2, null, "Food  allowance")));

        ComponentSaveEvaluation food = PayStructureRules.evaluateComponentSave(daily(),
                newDraft("food allowance", PCT_OF_PAY_RATE, "1"), null, PAY_RATE_BREAKUP, newId("food"), history);
        assertThat(messages(food.refusals())).containsExactly("“food allowance” was the name of another component "
                + "in v2. A name belongs to one component for good, so reports never mix two components. Pick another "
                + "name.");

        PayStructureSpec withFood = daily().withComponent(new ComponentSpec(newId("food"), ALLOWANCE,
                "Food Allowance", "Food", true, 4, PCT_OF_PAY_RATE, dec("1"), true, null, null, false, Set.of(),
                Set.of(), false, null, null));
        assertThat(PayStructureRules.check(withFood, history))
                .filteredOn(p -> NAME_TAKEN_OTHER_VERSION.equals(p.code()))
                .extracting(RuleProblem::componentId, RuleProblem::detailId)
                .containsExactly(tuple(newId("food"), oldFood));
        assertThat(HistoricName.of(new ComponentNameHistory(oldFood, 2, "Food  Allowance")).normalizedName())
                .isEqualTo("foodallowance");
    }

    @Test
    void f06_theBalance_cantBeSwitchedOff_hasNoMethod_andCanBeRenamed() {
        PayStructureSpec seed = hourly();
        UUID balance = id(HOURLY, BALANCE_OF_PAY_RATE);

        assertThat(PayStructureRules.canBeInactive(BALANCE_OF_PAY_RATE)).isFalse();
        assertThat(PayStructureRules.statusChangeProblems(seed, balance, false))
                .extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(ALWAYS_ACTIVE, "Conveyance Allowance is the Balance of Pay Rate. It is always "
                        + "needed, so the parts add up to the rate."));
        assertThat(PayStructureRules.methodsFor(ALLOWANCE, false)).containsExactly(PCT_OF_PAY_RATE, PCT_OF_COMPONENTS);
        assertThat(PayStructureRules.methodsFor(BALANCE_OF_PAY_RATE, false)).isEmpty();

        ComponentSaveEvaluation rename = edit(seed, balance,
                ComponentDraft.from(comp(seed, balance)).withName("Special Allowance").withPayslipName("Special"));

        assertThat(rename.refusals()).isEmpty();
        assertThat(rename.saveMessage()).isEqualTo("Saved changes to Special Allowance in the draft.");
        assertThat(rename.spec().method()).isNull();
        assertThat(rename.spec().value()).isNull();
        assertThat(rename.spec().payslipName()).isEqualTo("Special");
        assertThat(rename.methods()).isEmpty();
        assertThat(rename.effectiveMethod()).isNull();
        assertThat(rename.unitLabel()).isEmpty();
        List<String> order = breakupNames(rename.after());
        assertThat(order.get(order.size() - 1)).isEqualTo("Special Allowance");
        assertThat(rename.pctUseAfter().barText()).isEqualTo("Used 81.665% · balance gets 18.335% (Special Allowance)");
    }

    @Test
    void f07_reorder_refusesAnOrderThatPutsAnAllowanceAboveAComponentItUses() {
        PayStructureSpec seed = hourly();
        UUID hra = id(HOURLY, ALLOWANCE);
        UUID shift = newId("Shift Allowance");
        UUID food = newId("Food Allowance");
        assertThat(names(PayStructureRules.baseCandidates(seed, null, PAY_RATE_BREAKUP, false)))
                .contains("House Rent Allowance");

        ComponentSaveEvaluation addShift = add(seed, PAY_RATE_BREAKUP, shift,
                newDraft("Shift Allowance", PCT_OF_COMPONENTS, "10", hra));
        assertThat(addShift.refusals()).isEmpty();
        assertThat(addShift.pctUseAfter().used()).isEqualByComparingTo("84.165");
        ComponentSaveEvaluation addFood = add(addShift.after(), PAY_RATE_BREAKUP, food,
                newDraft("Food Allowance", PCT_OF_PAY_RATE, "1"));
        assertThat(addFood.refusals()).isEmpty();
        assertThat(addFood.pctUseAfter().used()).isEqualByComparingTo("85.165");
        PayStructureSpec draft = addFood.after();
        assertThat(breakupNames(draft)).containsExactly("Basic Pay", "House Rent Allowance", "Shift Allowance",
                "Food Allowance", "Conveyance Allowance");

        ReorderEvaluation refused = PayStructureRules.evaluateReorder(draft, List.of(shift, hra, food), ctx());
        assertThat(refused.refusals())
                .extracting(RuleProblem::code, RuleProblem::componentId, RuleProblem::detailId, RuleProblem::message)
                .containsExactly(tuple(BASE_LATER, shift, hra, "Can’t use this order: Shift Allowance uses House Rent "
                        + "Allowance, which is worked out after it."));
        assertThat(refused.after()).isEqualTo(draft);

        ReorderEvaluation accepted = PayStructureRules.evaluateReorder(draft, List.of(hra, food, shift), ctx());
        assertThat(accepted.ok()).isTrue();
        assertThat(breakupNames(accepted.after())).containsExactly("Basic Pay", "House Rent Allowance",
                "Food Allowance", "Shift Allowance", "Conveyance Allowance");
        assertThat(accepted.after().breakupInOrder()).extracting(ComponentSpec::displayOrder)
                .containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    void reorder_mustListEveryAllowanceOfTheDraftExactlyOnce_inactiveOnesIncluded() {
        PayStructureSpec draft = dailyWithShift();
        String text = "The order must list every allowance of this draft exactly once.";

        for (List<UUID> order : List.of(List.of(D_HRA), List.of(D_HRA, SHIFT, D_HRA), List.of(D_HRA, SHIFT, D_BAL),
                List.of(D_HRA, D_BASIC))) {
            ReorderEvaluation evaluation = PayStructureRules.evaluateReorder(draft, order, ctx());
            assertThat(evaluation.refusals()).extracting(RuleProblem::code, RuleProblem::field, RuleProblem::message)
                    .containsExactly(tuple(ORDER_INVALID, "allowanceIds", text));
            assertThat(evaluation.after()).isEqualTo(draft);
        }
        assertThat(codes(PayStructureRules.evaluateReorder(draft, null, ctx()).refusals()))
                .containsExactly(ORDER_INVALID);

        PayStructureSpec shiftOff = draft.withComponent(comp(draft, SHIFT).withActive(false));
        assertThat(codes(PayStructureRules.evaluateReorder(shiftOff, List.of(D_HRA), ctx()).refusals()))
                .containsExactly(ORDER_INVALID);
        ReorderEvaluation inactiveFirst = PayStructureRules.evaluateReorder(shiftOff, List.of(SHIFT, D_HRA), ctx());
        assertThat(inactiveFirst.ok()).isTrue();
        assertThat(breakupNames(inactiveFirst.after()))
                .containsExactly("Basic Pay", "Shift Allowance", "House Rent Allowance", "Conveyance Allowance");
    }

    @Test
    void moveCheck_returnsOnlyTheNewBlocks_withTheOrderPrefix() {
        PayStructureSpec draft = dailyWithShift();
        PayStructureSpec after = draft.withComponent(comp(draft, D_HRA).withBaseComponentIds(ids(D_BASIC, SHIFT)));

        assertThat(PayStructureRules.moveCheck(draft, after, ctx()))
                .extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(BASE_LATER, "Can’t use this order: House Rent Allowance uses Shift Allowance, "
                        + "which is worked out after it."));
        assertThat(PayStructureRules.moveCheck(draft, draft, ctx())).isEmpty();
    }

    @Test
    void f09_aThirtyPercentAllowanceIsRefused_fifteenFits() {
        PayStructureSpec seed = hourly();
        UUID site = newId("Site Allowance");

        ComponentSaveEvaluation thirty = add(seed, PAY_RATE_BREAKUP, site,
                newDraft("Site Allowance", PCT_OF_PAY_RATE, "30"));
        assertThat(thirty.pctUseAfter().barText()).isEqualTo("⛔ Used 111.665% · balance gets 0% (Conveyance "
                + "Allowance) · over 100%: Save and Activate are blocked");
        assertThat(thirty.pctUseAfter().over()).isTrue();
        assertThat(thirty.pctUseAfter().balance()).isEqualByComparingTo("-11.665");
        assertThat(thirty.refusals()).extracting(RuleProblem::code, RuleProblem::field, RuleProblem::message)
                .containsExactly(tuple(PCT_OVER_100, "value", OVER_100_SAVE));
        assertThat(thirty.checkAfter()).extracting(RuleProblem::code, RuleProblem::message).contains(tuple(
                PCT_OVER_100, "Inside the pay rate uses 111.665% (each Included benefit counted at its upper limit). "
                        + "It must be 100% or less: lower a %, or set a benefit to Not included."));

        ComponentSaveEvaluation fifteen = add(seed, PAY_RATE_BREAKUP, site,
                newDraft("Site Allowance", PCT_OF_PAY_RATE, "15"));
        assertThat(fifteen.refusals()).isEmpty();
        assertThat(fifteen.pctUseAfter().barText())
                .isEqualTo("Used 96.665% · balance gets 3.335% (Conveyance Allowance)");
        assertThat(fifteen.pctUseAfter().rowsText()).isEqualTo("Basic Pay 50% + 6.665% for the Included benefits on "
                + "it · House Rent Allowance 25% · Site Allowance 15%. Included benefits count at their upper limit.");
    }

    @Test
    void f10_anIncludedBenefitCountsAtItsUpperLimit() {
        PayStructureSpec seed = hourly();
        UUID bonus = id(HOURLY, STATUTORY_BONUS);

        ComponentSaveEvaluation wider = edit(seed, bonus,
                ComponentDraft.from(comp(seed, bonus)).withLimits(dec("8.33"), dec("20")));

        assertThat(wider.refusals()).isEmpty();
        assertThat(wider.pctUseAfter().used()).isEqualByComparingTo("87.5");
        assertThat(PayStructureRules.pctUse(wider.after()).used()).isEqualByComparingTo("87.5");
    }

    @Test
    void f11_methodLists_followTheKindAndTheIncludedChoice() {
        assertThat(PayStructureRules.methodsFor(EARNED_LEAVE, true)).containsExactly(PCT_OF_COMPONENTS);
        assertThat(PayStructureRules.methodsFor(EARNED_LEAVE, false)).containsExactly(PCT_OF_COMPONENTS, DAYS_OF_PAY);
        assertThat(PayStructureRules.methodsFor(OTHER_BENEFIT, false))
                .containsExactly(PCT_OF_COMPONENTS, DAYS_OF_PAY, FLAT_AMOUNT);
        assertThat(PayStructureRules.methodsFor(OTHER_BENEFIT, true)).containsExactly(PCT_OF_COMPONENTS);
        assertThat(PayStructureRules.methodsFor(STATUTORY_BONUS, false)).containsExactly(PCT_OF_COMPONENTS);
        assertThat(PayStructureRules.methodsFor(BASIC_PAY, false)).containsExactly(PCT_OF_PAY_RATE);
        assertThat(PayStructureRules.methodsFor(OVERTIME_PAY, false)).containsExactly(MULTIPLE_OF_RATE);
        assertThat(PayStructureRules.methodsFor(NIGHT_ALLOWANCE, false)).containsExactly(FLAT_AMOUNT, MULTIPLE_OF_RATE);
        assertThat(PayStructureRules.methodsFor(WEEK_OFF_WORK_PAY, false))
                .containsExactly(MULTIPLE_OF_RATE, FLAT_AMOUNT);
        assertThat(PayStructureRules.methodsFor(FESTIVAL_PAY, false)).containsExactly(MULTIPLE_OF_RATE);
        assertThat(PayStructureRules.methodsFor(CANCELLATION_COMPENSATION, false)).isEmpty();
        // "Included" only means something in Benefits.
        assertThat(PayStructureRules.methodsFor(OTHER_EXTRA_PAY, true)).containsExactly(FLAT_AMOUNT, PCT_OF_COMPONENTS);
        assertThat(PayStructureRules.defaultMethod(OTHER_BENEFIT, false)).isEqualTo(PCT_OF_COMPONENTS);
        assertThat(PayStructureRules.defaultMethod(CANCELLATION_COMPENSATION, false)).isNull();
    }

    @Test
    void f11_aFlatBenefitOnHourly_isPaidPerHour_andEmptyLimitsBecomeTheValue() {
        PayStructureSpec seed = hourly();
        UUID tool = newId("Tool Benefit");

        ComponentSaveEvaluation saved = add(seed, BENEFITS, tool, newDraft("Tool Benefit", FLAT_AMOUNT, "2"));

        assertThat(saved.refusals()).isEmpty();
        assertThat(saved.methods()).containsExactly(PCT_OF_COMPONENTS, DAYS_OF_PAY, FLAT_AMOUNT);
        assertThat(saved.effectiveMethod()).isEqualTo(FLAT_AMOUNT);
        assertThat(saved.unitLabel()).isEqualTo("(₹ per hour)");
        assertThat(saved.spec().kind()).isEqualTo(OTHER_BENEFIT);
        assertThat(saved.spec().insidePayRate()).isFalse();
        assertThat(saved.spec().companyMin()).isEqualByComparingTo("2");
        assertThat(saved.spec().companyMax()).isEqualByComparingTo("2");
        assertThat(saved.spec().displayOrder()).isEqualTo(3);
        assertThat(saved.limitsText()).isEqualTo("₹2 · fixed · hidden · per hour");

        ComponentSaveEvaluation included = add(seed, BENEFITS, tool,
                newDraft("Tool Benefit", FLAT_AMOUNT, "2").withInsidePayRate(true));
        assertThat(included.methods()).containsExactly(PCT_OF_COMPONENTS);
        assertThat(included.effectiveMethod()).isEqualTo(PCT_OF_COMPONENTS);
        assertThat(included.refusals()).extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(METHOD_NOT_ALLOWED, "“Flat Amount” is not allowed here. An Included benefit "
                        + "sits inside the pay rate, so it may use % only."));
    }

    @Test
    void f12_example12_includedBonusOnBasicAndHra_neverOnTheBalance() {
        PayStructureSpec seed = hourly();
        UUID bonus = id(HOURLY, STATUTORY_BONUS);
        UUID hra = id(HOURLY, ALLOWANCE);
        ComponentSpec current = comp(seed, bonus);
        assertThat(names(PayStructureRules.baseCandidates(seed, current))).containsExactly("Basic Pay",
                "House Rent Allowance", "Overtime Pay", "Night Allowance", "Week-off Work Pay", "Festival Pay");

        List<UUID> ticked = new ArrayList<>(current.baseComponentIds());
        ticked.add(hra);
        ComponentSaveEvaluation saved = edit(seed, bonus, ComponentDraft.from(current).withBase(ticked));

        assertThat(saved.refusals()).isEmpty();
        assertThat(saved.spec().baseComponentIds()).containsExactly(id(HOURLY, BASIC_PAY), hra,
                id(HOURLY, WEEK_OFF_WORK_PAY), id(HOURLY, FESTIVAL_PAY));
        assertThat(saved.pctUseAfter().used()).isEqualByComparingTo("83.7475");
        assertThat(saved.pctUseAfter().balance()).isEqualByComparingTo("16.2525");
    }

    @Test
    void f13_anOtherExtraPayOnNightShift_warnsAboutItsTwin_andIsPaidPerNightShift() {
        PayStructureSpec seed = hourly();
        UUID meal = newId("Night Meal");
        ComponentDraft draft = newDraft("Night Meal", FLAT_AMOUNT, "30").withPaidWhen(NIGHT_SHIFT);

        ComponentSaveEvaluation saved = add(seed, EXTRA_PAY, meal, draft);

        assertThat(saved.refusals()).isEmpty();
        assertThat(saved.unitLabel()).isEqualTo("(₹ per night shift)");
        assertThat(saved.warnings()).extracting(RuleProblem::code, RuleProblem::severity, RuleProblem::componentId,
                RuleProblem::detailId, RuleProblem::message).containsExactly(tuple(TWIN, RuleProblem.Severity.WARN,
                meal, id(HOURLY, NIGHT_ALLOWANCE), "Night Allowance already pays on “night shift”. Use this item only "
                        + "for a second, separate amount, for example a night meal of ₹30."));
        assertThat(saved.spec().kind()).isEqualTo(OTHER_EXTRA_PAY);
        assertThat(saved.spec().paidWhen()).isEqualTo(NIGHT_SHIFT);
        assertThat(saved.limitsText()).isEqualTo("₹30 · fixed · hidden · per night shift");

        assertThat(add(seed, EXTRA_PAY, meal, draft.withPaidWhen(EVERY_SHIFT)).warnings()).isEmpty();
        PayStructureSpec nightOff = seed.withComponent(comp(seed, id(HOURLY, NIGHT_ALLOWANCE)).withActive(false));
        assertThat(add(nightOff, EXTRA_PAY, meal, draft).warnings()).isEmpty();
        assertThat(PayStructureRules.twinOf(seed, NIGHT_SHIFT)).map(ComponentSpec::name).contains("Night Allowance");
        assertThat(PayStructureRules.twinOf(seed, EVERY_SHIFT)).isEmpty();
    }

    // =================================================================================================================
    // F21-F23: Overtime's base, the empty base at Activate, the gap warning
    // =================================================================================================================

    @Test
    void f21_overtimeBase_isAnOrdinaryTickList_emptyIsRefused_wrongStartsAfterIsRefused() {
        PayStructureSpec seed = daily();
        ComponentDraft overtime = ComponentDraft.from(comp(seed, D_OT));
        assertThat(names(PayStructureRules.baseCandidates(seed, comp(seed, D_OT))))
                .containsExactly("Basic Pay", "House Rent Allowance", "Conveyance Allowance");

        ComponentSaveEvaluation empty = edit(seed, D_OT, overtime.withBase(List.of()));
        assertThat(empty.refusals()).extracting(RuleProblem::code, RuleProblem::field, RuleProblem::message)
                .containsExactly(tuple(BASE_EMPTY, "baseComponentIds", "Tick at least one component under “Of which "
                        + "components?”. Without a base, overtime would pay ₹0 an hour."));

        ComponentSaveEvaluation nine = edit(seed, D_OT, overtime.withBase(List.of(D_BASIC, D_HRA))
                .withStartsAfter(dec("9"), dec("0"), dec("4")));
        assertThat(nine.refusals()).extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(STARTS_AFTER_ORDER, "“Starts after” hours must be: lower ≤ default ≤ upper."));

        ComponentSaveEvaluation saved = edit(seed, D_OT, overtime.withBase(List.of(D_HRA, D_BASIC))
                .withStartsAfter(dec("1"), dec("0"), dec("4")));
        assertThat(saved.refusals()).isEmpty();
        assertThat(saved.spec().baseComponentIds()).containsExactly(D_BASIC, D_HRA);
        assertThat(saved.spec().startsAfter()).isEqualTo(new StartsAfter(1, 0, 4));
        assertThat(saved.limitsText()).isEqualTo("1× – 3× · default 2× · starts after 0–4 h (default 1)");
        assertThat(saved.unitLabel()).isEqualTo("(×)");
        assertThat(saved.saveMessage()).isEqualTo("Saved changes to Overtime Pay in the draft.");
    }

    @Test
    void f22_anEmptyOvertimeBase_isBlockedAtActivate() {
        PayStructureSpec seed = daily();
        PayStructureSpec clone = seed.withComponent(comp(seed, D_OT).withBaseComponentIds(Set.of()));

        List<ActivationItem> items =
                PayStructureRules.activationChecks(clone, ctx(), TOMORROW, SampleOutcome.passed());

        assertThat(items).filteredOn(ActivationItem::isBlock).extracting(ActivationItem::code, ActivationItem::text)
                .containsExactly(tuple(BASE_EMPTY, "Overtime Pay: its base is empty. Tick at least one component under "
                        + "“Of which components?”."));
        assertThat(texts(items))
                .doesNotContain("Every “Of which components?” list uses only components worked out before it");
    }

    @Test
    void f23_theSeedsHaveNoGapWarning() {
        for (PayStructureSpec seed : List.of(salary(), daily(), hourly(), pieceRate())) {
            assertThat(PayStructureRules.baseGapWarnings(seed)).isEmpty();
            assertThat(PayStructureRules.gapMisses(seed)).isEmpty();
        }
    }

    @Test
    void f23_anAllowanceLeftOutOfABaseThatHoldsTheBalance_isWarnedButNeverBlocked() {
        PayStructureSpec seed = daily();
        PayStructureSpec wideOvertime = edited(seed, D_OT,
                ComponentDraft.from(comp(seed, D_OT)).withBase(List.of(D_BASIC, D_HRA, D_BAL)));
        UUID dust = newId("Dust Allowance");

        ComponentSaveEvaluation addDust = add(wideOvertime, PAY_RATE_BREAKUP, dust,
                newDraft("Dust Allowance", PCT_OF_PAY_RATE, "2"));

        assertThat(addDust.refusals()).isEmpty();
        assertThat(addDust.pctUseAfter().used()).isEqualByComparingTo("83.665");
        List<String> miss = List.of("Overtime Pay", "Week-off Work Pay", "Festival Pay");
        assertThat(PayStructureRules.gapMisses(addDust.after())).containsOnlyKeys(dust).containsEntry(dust, miss);
        assertThat(addDust.saveMessage()).isEqualTo("Added Dust Allowance in the draft. ⚠️ It is not in the "
                + "base of Overtime Pay, Week-off Work Pay, Festival Pay, so that pay goes down (it takes its share "
                + "from the balance). Tick it there if it should count.");
        assertThat(PayStructureTexts.gapRowNote(miss)).isEqualTo("⚠️ Not in the base of Overtime Pay, "
                + "Week-off Work Pay, Festival Pay, so that pay goes down. Tick it there if it should count.");
        String warning = "Dust Allowance is not in the base of Overtime Pay, Week-off Work Pay, Festival Pay, but "
                + "Conveyance Allowance is. Dust Allowance takes its share from Conveyance Allowance, so that pay goes "
                + "down. Tick Dust Allowance there if it should count.";
        assertThat(addDust.warnings()).extracting(RuleProblem::code, RuleProblem::severity, RuleProblem::message)
                .containsExactly(tuple(GAP, RuleProblem.Severity.WARN, warning));

        List<ActivationItem> items =
                PayStructureRules.activationChecks(addDust.after(), ctx(), TOMORROW, SampleOutcome.passed());
        assertThat(items).extracting(ActivationItem::status, ActivationItem::text).contains(tuple(WARN, warning));
        assertThat(items).noneMatch(ActivationItem::isBlock);

        PayStructureSpec fixed = addDust.after();
        for (UUID owner : List.of(D_WEEKOFF, D_FESTIVAL, D_OT)) {
            ComponentSpec current = comp(fixed, owner);
            List<UUID> base = new ArrayList<>(current.baseComponentIds());
            base.add(dust);
            fixed = edited(fixed, owner, ComponentDraft.from(current).withBase(base));
        }
        assertThat(PayStructureRules.gapMisses(fixed)).isEmpty();
        assertThat(PayStructureRules.baseGapWarnings(fixed)).isEmpty();
    }

    @Test
    void d24_aSaveThatLeavesAnAllowanceOutOfOneMoreBase_isWarned_evenWhenTheAllowanceAlreadyHadAGap() {
        PayStructureSpec seed = daily();
        ComponentSaveEvaluation weekOff = edit(seed, D_WEEKOFF,
                ComponentDraft.from(comp(seed, D_WEEKOFF)).withBase(List.of(D_BASIC, D_BAL)));
        assertThat(weekOff.refusals()).isEmpty();
        assertThat(weekOff.warnings()).extracting(RuleProblem::code, RuleProblem::componentId, RuleProblem::message)
                .containsExactly(tuple(GAP, D_HRA, dailyGapWarning("House Rent Allowance", "Week-off Work Pay")));
        assertThat(weekOff.saveMessage()).isEqualTo("Saved changes to Week-off Work Pay in the draft.");

        // Cross-check C19: HRA already misses Week-off Work Pay; leaving it out of Festival Pay too is a new gap.
        PayStructureSpec hraGap = weekOff.after();
        ComponentSaveEvaluation festival = edit(hraGap, D_FESTIVAL,
                ComponentDraft.from(comp(hraGap, D_FESTIVAL)).withBase(List.of(D_BASIC, D_BAL)));
        assertThat(festival.refusals()).isEmpty();
        assertThat(festival.warnings()).extracting(RuleProblem::code, RuleProblem::severity, RuleProblem::componentId,
                RuleProblem::message).containsExactly(tuple(GAP, RuleProblem.Severity.WARN, D_HRA,
                "House Rent Allowance is not in the base of Week-off Work Pay, Festival Pay, but Conveyance Allowance "
                        + "is. House Rent Allowance takes its share from Conveyance Allowance, so that pay goes down. "
                        + "Tick House Rent Allowance there if it should count."));

        // A save that closes one of the two gaps adds none, so nothing is warned.
        PayStructureSpec twoGaps = festival.after();
        ComponentSaveEvaluation closing = edit(twoGaps, D_WEEKOFF,
                ComponentDraft.from(comp(twoGaps, D_WEEKOFF)).withBase(List.of(D_BASIC, D_HRA, D_BAL)));
        assertThat(closing.refusals()).isEmpty();
        assertThat(closing.warnings()).isEmpty();

        // A rename changes the warning's text, not the gap, so nothing is warned either.
        ComponentSaveEvaluation renamed = edit(hraGap, D_WEEKOFF,
                ComponentDraft.from(comp(hraGap, D_WEEKOFF)).withName("Week-off Pay"));
        assertThat(renamed.refusals()).isEmpty();
        assertThat(renamed.warnings()).isEmpty();
        assertThat(renamed.checkAfter()).extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(GAP, dailyGapWarning("House Rent Allowance", "Week-off Pay")));
    }

    @Test
    void d24_aWiderOvertimeBase_warnsWithTheLongerGapList_forEveryAllowanceItLeavesOut() {
        PayStructureSpec draft = dailyWithShift();
        assertThat(PayStructureRules.gapMisses(draft)).containsOnlyKeys(SHIFT)
                .containsEntry(SHIFT, List.of("Week-off Work Pay", "Festival Pay"));
        ComponentDraft overtime = ComponentDraft.from(comp(draft, D_OT));

        ComponentSaveEvaluation withHra = edit(draft, D_OT, overtime.withBase(List.of(D_BASIC, D_HRA, D_BAL)));
        assertThat(withHra.refusals()).isEmpty();
        assertThat(withHra.warnings()).extracting(RuleProblem::code, RuleProblem::componentId, RuleProblem::message)
                .containsExactly(tuple(GAP, SHIFT,
                        dailyGapWarning("Shift Allowance", "Overtime Pay, Week-off Work Pay, Festival Pay")));

        ComponentSaveEvaluation withoutHra = edit(draft, D_OT, overtime.withBase(List.of(D_BASIC, D_BAL)));
        assertThat(withoutHra.refusals()).isEmpty();
        assertThat(withoutHra.warnings()).extracting(RuleProblem::code, RuleProblem::componentId, RuleProblem::message)
                .containsExactly(
                        tuple(GAP, D_HRA, dailyGapWarning("House Rent Allowance", "Overtime Pay")),
                        tuple(GAP, SHIFT,
                                dailyGapWarning("Shift Allowance", "Overtime Pay, Week-off Work Pay, Festival Pay")));
    }

    @Test
    void d24_switchingABaseThatHoldsTheBalanceBackOn_warnsWithTheLongerGapList() {
        PayStructureSpec draft = dailyWithShift();
        PayStructureSpec wideOvertime = edited(draft, D_OT,
                ComponentDraft.from(comp(draft, D_OT)).withBase(List.of(D_BASIC, D_HRA, D_BAL)));
        PayStructureSpec overtimeOff = wideOvertime.withComponent(comp(wideOvertime, D_OT).withActive(false));

        StatusChangeEvaluation on = PayStructureRules.evaluateStatusChange(overtimeOff, D_OT, true, ctx());

        assertThat(on.refusals()).isEmpty();
        assertThat(on.warnings()).extracting(RuleProblem::code, RuleProblem::severity, RuleProblem::componentId,
                RuleProblem::message).containsExactly(tuple(GAP, RuleProblem.Severity.WARN, SHIFT,
                dailyGapWarning("Shift Allowance", "Overtime Pay, Week-off Work Pay, Festival Pay")));

        // Switching it off again shortens the gap list: nothing new, so nothing is warned.
        StatusChangeEvaluation off = PayStructureRules.evaluateStatusChange(wideOvertime, D_OT, false, ctx());
        assertThat(off.refusals()).isEmpty();
        assertThat(off.warnings()).isEmpty();
    }

    // =================================================================================================================
    // B1-B10: base problems of a stored version
    // =================================================================================================================

    @Test
    void b1ToB10_baseProblems_withTheMockupsTexts() {
        PayStructureSpec seed = daily();
        UUID ghost = newId("ghost");

        assertThat(problems(seed, D_OT, Set.of())).containsExactly(tuple(BASE_EMPTY, RuleProblem.Severity.BLOCK, null,
                "Overtime Pay: its base is empty. Tick at least one component under “Of which components?”."));
        assertThat(problems(seed, D_OT, ids(D_BASIC, ghost))).containsExactly(tuple(BASE_MISSING,
                RuleProblem.Severity.BLOCK, ghost, "Overtime Pay: a component in its base no longer exists."));
        assertThat(problems(seed, D_BONUS, ids(D_BASIC, D_CANCEL))).containsExactly(tuple(BASE_NOT_WAGES,
                RuleProblem.Severity.BLOCK, D_CANCEL, "Bonus uses Cancellation Compensation, which is not wages."));
        assertThat(problems(seed, D_HRA, ids(D_BASIC, D_OT))).containsExactly(tuple(BASE_NOT_BREAKUP,
                RuleProblem.Severity.BLOCK, D_OT,
                "House Rent Allowance uses Overtime Pay, which is not in the Pay Rate Breakup."));
        assertThat(problems(seed, D_HRA, ids(D_BASIC, D_BAL))).containsExactly(tuple(BASE_IS_BALANCE,
                RuleProblem.Severity.BLOCK, D_BAL,
                "House Rent Allowance uses Conveyance Allowance, which is the balance, so it is worked out last."));
        assertThat(problems(dailyWithShift(), D_HRA, ids(D_BASIC, SHIFT))).containsExactly(tuple(BASE_LATER,
                RuleProblem.Severity.BLOCK, SHIFT,
                "House Rent Allowance uses Shift Allowance, which is worked out after it."));
        assertThat(problems(seed, D_EL, ids(D_BASIC, D_BONUS))).containsExactly(tuple(BASE_OTHER_BENEFIT,
                RuleProblem.Severity.BLOCK, D_BONUS, "Earned Leave uses Bonus, which is another benefit."));
        assertThat(problems(seed, D_BONUS, ids(D_BASIC, D_BAL))).containsExactly(tuple(BASE_IS_BALANCE,
                RuleProblem.Severity.BLOCK, D_BAL, "Bonus uses Conveyance Allowance, which is the balance: an Included "
                        + "benefit sits inside the rate, so it can’t use the balance (that would go round in a "
                        + "circle)."));
        assertThat(problems(seed, D_WEEKOFF, ids(D_BASIC, D_EL))).containsExactly(tuple(BASE_NOT_BREAKUP,
                RuleProblem.Severity.BLOCK, D_EL,
                "Week-off Work Pay uses Earned Leave, which is not in the Pay Rate Breakup."));
    }

    @Test
    void b3_anInactiveBaseItemIsAWarning_andAllowedCombinationsGiveNothing() {
        PayStructureSpec seed = daily();
        PayStructureSpec hraOff = seed.withComponent(comp(seed, D_HRA).withActive(false));

        assertThat(PayStructureRules.baseProblems(hraOff))
                .extracting(RuleProblem::code, RuleProblem::severity, RuleProblem::componentId, RuleProblem::message)
                .containsExactly(
                        tuple(BASE_INACTIVE, RuleProblem.Severity.WARN, D_WEEKOFF, "Week-off Work Pay uses House Rent "
                                + "Allowance, which is inactive, so that part counts as ₹0."),
                        tuple(BASE_INACTIVE, RuleProblem.Severity.WARN, D_FESTIVAL, "Festival Pay uses House Rent "
                                + "Allowance, which is inactive, so that part counts as ₹0."));

        PayStructureSpec salary = salary();
        UUID salaryBonus = id(SALARY, STATUTORY_BONUS);
        PayStructureSpec notIncludedOnBalanceAndNight = salary.withComponent(comp(salary, salaryBonus)
                .withBaseComponentIds(ids(id(SALARY, BASIC_PAY), id(SALARY, BALANCE_OF_PAY_RATE),
                        id(SALARY, NIGHT_ALLOWANCE))));
        assertThat(PayStructureRules.baseProblems(notIncludedOnBalanceAndNight)).isEmpty();

        PayStructureSpec inactiveEmpty = seed.withComponent(comp(seed, D_OT).withActive(false)
                .withBaseComponentIds(Set.of()));
        assertThat(PayStructureRules.baseProblems(inactiveEmpty)).isEmpty();
    }

    // =================================================================================================================
    // V1-V11 and the design's own-problem rules (D11, D17, D18)
    // =================================================================================================================

    @Test
    void v1_v4_v6_anEmptyForm_getsEveryFailureInTheMockupsOrder() {
        ComponentSaveEvaluation empty = add(daily(), PAY_RATE_BREAKUP, newId("empty"), new ComponentDraft(
                "   ", null, null, null, null, null, null, null, null, null, null, null, null, null, null));

        assertThat(empty.refusals()).extracting(RuleProblem::code, RuleProblem::field, RuleProblem::message)
                .containsExactly(
                        tuple(NAME_REQUIRED, "name", "Name is required."),
                        tuple(METHOD_REQUIRED, "calculationMethod", "Pick a method."),
                        tuple(VALUE_INVALID, "value", "Enter a value of 0 or more."));
        assertThat(PayStructureRules.validateComponentSave(daily(), new ComponentDraft("   ", null, null, null, null,
                null, null, null, null, null, null, null, null, null, null), null, PAY_RATE_BREAKUP, newId("empty"),
                ctx())).isEqualTo(empty.refusals());
        assertThat(empty.effectiveMethod()).isEqualTo(PCT_OF_PAY_RATE);
    }

    @Test
    void v5_aMethodThatIsNotAllowedHere() {
        PayStructureSpec seed = daily();

        assertThat(messages(edit(seed, D_EL, ComponentDraft.from(comp(seed, D_EL)).withMethod(DAYS_OF_PAY))
                .refusals())).containsExactly("“Days of Pay” is not allowed here. An Included benefit sits inside the "
                + "pay rate, so it may use % only.");
        assertThat(messages(edit(seed, D_NIGHT, ComponentDraft.from(comp(seed, D_NIGHT)).withMethod(PCT_OF_PAY_RATE))
                .refusals())).containsExactly("“% of Pay Rate” is not allowed here.");
    }

    @Test
    void v6_v7_v8_valueBaseAndLimits() {
        PayStructureSpec seed = daily();
        ComponentDraft hra = ComponentDraft.from(comp(seed, D_HRA));
        ComponentDraft festival = ComponentDraft.from(comp(seed, D_FESTIVAL));

        assertThat(edit(seed, D_HRA, hra.withValue(dec("-1"))).refusals())
                .extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(VALUE_INVALID, "Enter a value of 0 or more."));
        assertThat(edit(seed, D_HRA, hra.withValue(dec("0"))).refusals()).isEmpty();
        assertThat(edit(seed, D_HRA, hra.withBase(List.of())).refusals())
                .extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(BASE_EMPTY, "Tick at least one component under “Of which components?”."));
        assertThat(edit(seed, D_FESTIVAL, festival.withValue(dec("5"))).refusals())
                .extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(LIMITS_ORDER, "Company limits must be: lower ≤ default ≤ upper (all in the "
                        + "same unit)."));

        ComponentSaveEvaluation fixed = edit(seed, D_FESTIVAL, festival.withValue(dec("5")).withLimits(null, null));
        assertThat(fixed.refusals()).isEmpty();
        assertThat(fixed.spec().companyMin()).isEqualByComparingTo("5");
        assertThat(fixed.spec().companyMax()).isEqualByComparingTo("5");
        assertThat(fixed.limitsText()).isEqualTo("5× – 5× · set per festival by the company");
    }

    @Test
    void v9_anOtherExtraPay_needsAPickableEvent() {
        ComponentDraft site = newDraft("Site Allowance", FLAT_AMOUNT, "50");

        for (ComponentDraft draft : List.of(site, site.withPaidWhen(OVERTIME_HOURS))) {
            ComponentSaveEvaluation evaluation = add(hourly(), EXTRA_PAY, newId("site"), draft);
            assertThat(evaluation.refusals()).extracting(RuleProblem::code, RuleProblem::field, RuleProblem::message)
                    .containsExactly(tuple(PAID_WHEN_INVALID, "paidWhen", "Pick when it is paid."));
            assertThat(evaluation.warnings()).isEmpty();
        }
        assertThat(add(hourly(), EXTRA_PAY, newId("site"), site).unitLabel()).isEqualTo("(₹ per shift)");
    }

    @Test
    void d11_valueAndLimitBounds_andAtMostFourDecimals() {
        PayStructureSpec seed = daily();

        assertThat(add(seed, PAY_RATE_BREAKUP, newId("a"), newDraft("Dust Allowance", PCT_OF_PAY_RATE, "1.12345"))
                .refusals()).extracting(RuleProblem::code, RuleProblem::field, RuleProblem::message)
                .containsExactly(tuple(VALUE_OUT_OF_RANGE, "value", "Value can have at most 4 decimals."));
        assertThat(add(seed, PAY_RATE_BREAKUP, newId("a"), newDraft("Dust Allowance", PCT_OF_PAY_RATE, "1.123400"))
                .refusals()).isEmpty();
        assertThat(messages(add(seed, EXTRA_PAY, newId("b"), newDraft("Site", FLAT_AMOUNT, "1000001")
                .withPaidWhen(EVERY_SHIFT)).refusals()))
                .containsExactly("Value must be between 0 and 10,00,000 for “Flat Amount”.");
        assertThat(messages(add(seed, BENEFITS, newId("c"), newDraft("Leave", DAYS_OF_PAY, "32")).refusals()))
                .containsExactly("Value must be between 0 and 31 for “Days of Pay”.");

        ComponentDraft overtime = ComponentDraft.from(comp(seed, D_OT));
        assertThat(edit(seed, D_OT, overtime.withValue(dec("11")).withLimits(dec("1"), dec("11"))).refusals())
                .extracting(RuleProblem::code, RuleProblem::field, RuleProblem::message).containsExactly(
                        tuple(VALUE_OUT_OF_RANGE, "value", "Value must be between 0 and 10 for “Multiple of Rate”."),
                        tuple(LIMITS_OUT_OF_RANGE, "companyMax",
                                "Company limits must be between 0 and 10 for “Multiple of Rate”."));
        assertThat(edit(seed, D_NIGHT, ComponentDraft.from(comp(seed, D_NIGHT)).withLimits(dec("-1"), dec("0")))
                .refusals()).extracting(RuleProblem::code, RuleProblem::field, RuleProblem::message)
                .containsExactly(tuple(COMPANY_MIN_NEGATIVE, "companyMin", "Company limits must be 0 or more."));

        PayStructureSpec salary = salary();
        UUID salaryBonus = id(SALARY, STATUTORY_BONUS);
        assertThat(edit(salary, salaryBonus, ComponentDraft.from(comp(salary, salaryBonus))
                .withLimits(dec("8.33"), dec("20.12345"))).refusals())
                .extracting(RuleProblem::code, RuleProblem::field, RuleProblem::message)
                .containsExactly(tuple(LIMITS_OUT_OF_RANGE, "companyMax",
                        "Company limits can have at most 4 decimals."));
    }

    @Test
    void d11_startsAfter_mustBeThreeWholeHoursFrom0To24_elseNoSpecIsBuilt() {
        PayStructureSpec seed = daily();
        ComponentDraft overtime = ComponentDraft.from(comp(seed, D_OT));

        ComponentSaveEvaluation half = edit(seed, D_OT, overtime.withStartsAfter(dec("1.5"), dec("0"), dec("4")));
        assertThat(half.refusals()).extracting(RuleProblem::code, RuleProblem::field, RuleProblem::message)
                .containsExactly(tuple(STARTS_AFTER_NOT_WHOLE, "startsAfterHours.defaultHours",
                        "“Starts after” hours must be whole hours from 0 to 24."));
        assertThat(half.spec()).isNull();
        assertThat(half.after()).isEqualTo(seed);
        assertThat(half.limitsText()).isNull();

        ComponentSaveEvaluation missing = edit(seed, D_OT, overtime.withStartsAfter(null, dec("0"), dec("4")));
        assertThat(missing.refusals()).extracting(RuleProblem::code, RuleProblem::field, RuleProblem::message)
                .containsExactly(tuple(STARTS_AFTER_REQUIRED, "startsAfterHours.defaultHours",
                        "Enter the “Starts after” hours: default, lower and upper."));
        assertThat(missing.spec()).isNull();

        ComponentSaveEvaluation tooLate = edit(seed, D_OT, overtime.withStartsAfter(dec("1"), dec("0"), dec("25")));
        assertThat(tooLate.refusals()).extracting(RuleProblem::code, RuleProblem::field)
                .containsExactly(tuple(STARTS_AFTER_NOT_WHOLE, "startsAfterHours.maxHours"));

        ComponentSaveEvaluation two = edit(seed, D_OT, overtime.withStartsAfter(dec("2.0"), dec("0"), dec("4")));
        assertThat(two.refusals()).isEmpty();
        assertThat(two.spec().startsAfter()).isEqualTo(new StartsAfter(2, 0, 4));
    }

    @Test
    void d11_unknownCategories_andNameLengths() {
        PayStructureSpec seed = daily();
        UUID unknown = newId("unknown category");

        assertThat(edit(seed, D_HRA, ComponentDraft.from(comp(seed, D_HRA)).withTicks(List.of(EPF, unknown), false))
                .refusals()).extracting(RuleProblem::code, RuleProblem::field, RuleProblem::detailId,
                        RuleProblem::message)
                .containsExactly(tuple(CATEGORY_UNKNOWN, "statutoryCategoryIds", unknown,
                        "Unknown statutory category."));

        assertThat(add(seed, PAY_RATE_BREAKUP, newId("long"), newDraft("A".repeat(101), PCT_OF_PAY_RATE, "1"))
                .refusals()).extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(NAME_TOO_LONG, "Name can be at most 100 characters."));
        assertThat(add(seed, PAY_RATE_BREAKUP, newId("long"), newDraft("A".repeat(100), PCT_OF_PAY_RATE, "1"))
                .refusals()).isEmpty();
        assertThat(add(seed, PAY_RATE_BREAKUP, newId("long"), newDraft("Dust Allowance", PCT_OF_PAY_RATE, "1")
                .withPayslipName("B".repeat(101))).refusals()).extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(PAYSLIP_NAME_TOO_LONG, "Payslip name can be at most 100 characters."));
    }

    @Test
    void d17_fieldsThatDontApply_areIgnoredAndNormalized() {
        PayStructureSpec seed = daily();

        ComponentSaveEvaluation hra = edit(seed, D_HRA, ComponentDraft.from(comp(seed, D_HRA))
                .withLimits(dec("1"), dec("2")).withInsidePayRate(false)
                .withName("  House   Rent Allowance ").withPayslipName("  "));
        assertThat(hra.refusals()).isEmpty();
        assertThat(hra.spec().companyMin()).isNull();
        assertThat(hra.spec().companyMax()).isNull();
        assertThat(hra.spec().insidePayRate()).isTrue();
        assertThat(hra.spec().name()).isEqualTo("House Rent Allowance");
        assertThat(hra.spec().payslipName()).isEqualTo("House Rent Allowance");

        ComponentSaveEvaluation night = edit(seed, D_NIGHT, ComponentDraft.from(comp(seed, D_NIGHT))
                .withApplyBonusCeiling(true).withPaidWhen(EVERY_SHIFT).withInsidePayRate(true)
                .withStartsAfter(dec("1"), dec("0"), dec("4")));
        assertThat(night.refusals()).isEmpty();
        assertThat(night.spec().applyBonusCeiling()).isFalse();
        assertThat(night.spec().paidWhen()).isNull();
        assertThat(night.spec().startsAfter()).isNull();
        assertThat(night.spec().insidePayRate()).isFalse();

        assertThat(edit(seed, D_BONUS, ComponentDraft.from(comp(seed, D_BONUS)).withApplyBonusCeiling(true))
                .spec().applyBonusCeiling()).isTrue();

        PayStructureSpec salary = salary();
        UUID salaryEl = id(SALARY, EARNED_LEAVE);
        ComponentSaveEvaluation el = edit(salary, salaryEl,
                ComponentDraft.from(comp(salary, salaryEl)).withBase(List.of(id(SALARY, BASIC_PAY))));
        assertThat(el.refusals()).isEmpty();
        assertThat(el.spec().baseComponentIds()).isEmpty();
    }

    @Test
    void d17_theBalanceAndCancellation_acceptOnlyNamePayslipTicksAndWages() {
        PayStructureSpec seed = daily();
        ComponentDraft balance = ComponentDraft.from(comp(seed, D_BAL));
        ComponentDraft cancellation = ComponentDraft.from(comp(seed, D_CANCEL));

        assertThat(edit(seed, D_BAL, balance.withMethod(PCT_OF_PAY_RATE)).refusals())
                .extracting(RuleProblem::code, RuleProblem::field, RuleProblem::message)
                .containsExactly(tuple(NOT_APPLICABLE, "calculationMethod",
                        "Conveyance Allowance has no method or value."));
        assertThat(edit(seed, D_BAL, balance.withValue(dec("5"))).refusals()).extracting(RuleProblem::field)
                .containsExactly("value");
        assertThat(edit(seed, D_BAL, balance.withBase(List.of(D_BASIC))).refusals()).extracting(RuleProblem::field)
                .containsExactly("baseComponentIds");
        assertThat(edit(seed, D_BAL, balance.withBase(List.of())).refusals()).isEmpty();
        ComponentSaveEvaluation ticked = edit(seed, D_BAL, balance.withTicks(List.of(EPF), true));
        assertThat(ticked.refusals()).isEmpty();
        assertThat(ticked.spec().statutoryCategoryIds()).containsExactly(EPF);
        assertThat(ticked.spec().countsAsWages()).isTrue();

        String notWages = "Cancellation Compensation is not wages, so it can’t be ticked or count as wages.";
        assertThat(edit(seed, D_CANCEL, cancellation.withTicks(List.of(ESIC), false)).refusals())
                .extracting(RuleProblem::code, RuleProblem::field, RuleProblem::message)
                .containsExactly(tuple(NOT_WAGES, "statutoryCategoryIds", notWages));
        assertThat(edit(seed, D_CANCEL, cancellation.withTicks(List.of(), true)).refusals())
                .extracting(RuleProblem::code, RuleProblem::field).containsExactly(tuple(NOT_WAGES, "countsAsWages"));
        assertThat(edit(seed, D_CANCEL, cancellation.withValue(dec("1"))).refusals())
                .extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(NOT_APPLICABLE, "Cancellation Compensation has no method or value."));
        ComponentSaveEvaluation renamed = edit(seed, D_CANCEL, cancellation.withName("Late cancellation pay"));
        assertThat(renamed.refusals()).isEmpty();
        assertThat(renamed.saveMessage()).isEqualTo("Saved changes to Late cancellation pay in the draft.");
        assertThat(renamed.limitsText()).isEqualTo("From Payroll Settings → Cancellation");
    }

    @Test
    void d18_aSentBaseItemThatIsNotOffered_isRefused_andWhatTheUiSendsSavesWithANotice() {
        PayStructureSpec draft = dailyWithShift();
        PayStructureSpec hraOff = draft.withComponent(comp(draft, D_HRA).withActive(false));
        ComponentDraft weekOff = ComponentDraft.from(comp(hraOff, D_WEEKOFF));
        String notice = "Not offered here (not allowed, or inactive), so saving removes them: House Rent Allowance.";

        ComponentSaveEvaluation refused = edit(hraOff, D_WEEKOFF, weekOff);
        assertThat(refused.refusals())
                .extracting(RuleProblem::code, RuleProblem::severity, RuleProblem::detailId, RuleProblem::message)
                .containsExactly(tuple(BASE_INACTIVE, RuleProblem.Severity.BLOCK, D_HRA, "Week-off Work Pay uses House "
                        + "Rent Allowance, which is inactive. Make House Rent Allowance active first, or untick it."));
        assertThat(names(refused.droppedBaseItems())).containsExactly("House Rent Allowance");
        assertThat(refused.warnings()).extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(BASE_NOT_OFFERED, notice));

        ComponentSaveEvaluation uiSave = edit(hraOff, D_WEEKOFF, weekOff.withBase(List.of(D_BASIC, D_BAL)));
        assertThat(uiSave.refusals()).isEmpty();
        assertThat(uiSave.spec().baseComponentIds()).containsExactly(D_BASIC, D_BAL);
        assertThat(uiSave.warnings()).extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(BASE_NOT_OFFERED, notice));
    }

    @Test
    void d18_ownBaseItems_getTheMatchingBRuleMessage() {
        PayStructureSpec seed = daily();
        ComponentDraft hra = ComponentDraft.from(comp(seed, D_HRA));
        ComponentDraft bonus = ComponentDraft.from(comp(seed, D_BONUS));
        ComponentDraft overtime = ComponentDraft.from(comp(seed, D_OT));
        UUID ghost = newId("ghost");

        assertThat(messages(edit(seed, D_HRA, hra.withBase(List.of(D_BASIC, D_BAL))).refusals())).containsExactly(
                "House Rent Allowance uses Conveyance Allowance, which is the balance, so it is worked out last.");
        assertThat(messages(edit(seed, D_HRA, hra.withBase(List.of(D_HRA))).refusals())).containsExactly(
                "House Rent Allowance uses House Rent Allowance, which is worked out after it.");
        assertThat(messages(add(seed, PAY_RATE_BREAKUP, newId("x"),
                newDraft("Dust Allowance", PCT_OF_COMPONENTS, "10", D_OT)).refusals())).containsExactly(
                "Dust Allowance uses Overtime Pay, which is not in the Pay Rate Breakup.");
        assertThat(messages(edit(seed, D_BONUS, bonus.withBase(List.of(D_BASIC, D_BAL))).refusals())).containsExactly(
                "Bonus uses Conveyance Allowance, which is the balance: an Included benefit sits inside the rate, so "
                        + "it can’t use the balance (that would go round in a circle).");
        assertThat(messages(edit(seed, D_BONUS, bonus.withBase(List.of(D_BASIC, D_EL))).refusals())).containsExactly(
                "Bonus uses Earned Leave, which is another benefit.");
        assertThat(messages(edit(seed, D_OT, overtime.withBase(List.of(D_BASIC, D_CANCEL))).refusals()))
                .containsExactly("Overtime Pay uses Cancellation Compensation, which is not wages.");
        assertThat(messages(edit(seed, D_OT, overtime.withBase(List.of(D_BASIC, D_BONUS))).refusals()))
                .containsExactly("Overtime Pay uses Bonus, which is not in the Pay Rate Breakup.");
        assertThat(edit(seed, D_OT, overtime.withBase(List.of(D_BASIC, ghost))).refusals())
                .extracting(RuleProblem::code, RuleProblem::detailId, RuleProblem::message)
                .containsExactly(tuple(BASE_MISSING, ghost, "Overtime Pay: a component in its base no longer exists."));
    }

    @Test
    void d24_switchingABenefitToIncluded_dropsTheBalanceFromItsBase_withANotice() {
        PayStructureSpec salary = salary();
        UUID bonus = id(SALARY, STATUTORY_BONUS);
        UUID basic = id(SALARY, BASIC_PAY);
        UUID balance = id(SALARY, BALANCE_OF_PAY_RATE);
        PayStructureSpec onBalance = edited(salary, bonus,
                ComponentDraft.from(comp(salary, bonus)).withBase(List.of(basic, balance)));

        ComponentSaveEvaluation included = edit(onBalance, bonus, ComponentDraft.from(comp(onBalance, bonus))
                .withInsidePayRate(true).withBase(List.of(basic)));

        assertThat(included.refusals()).isEmpty();
        assertThat(names(included.droppedBaseItems())).containsExactly("Conveyance Allowance");
        assertThat(included.warnings()).extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(BASE_NOT_OFFERED, "Not offered here (not allowed, or inactive), so saving "
                        + "removes them: Conveyance Allowance."));
        assertThat(included.pctUseAfter().used()).isEqualByComparingTo("85");

        PayStructureSpec seed = daily();
        UUID ghost = newId("ghost");
        PayStructureSpec dangling = seed.withComponent(comp(seed, D_OT).withBaseComponentIds(ids(D_BASIC, ghost)));
        assertThat(names(edit(dangling, D_OT, ComponentDraft.from(comp(dangling, D_OT)).withBase(List.of(D_BASIC)))
                .droppedBaseItems())).containsExactly("(missing component)");
    }

    @Test
    void d6_refusals_areOwnPlusNewBlocksOnOtherComponents_byKey() {
        UUID saved = newId("saved");
        UUID other = newId("other");
        UUID baseX = newId("base x");
        UUID baseY = newId("base y");
        RuleProblem own = RuleProblem.block(NAME_REQUIRED, saved, "name", null, "Name is required.");
        List<RuleProblem> before = List.of(RuleProblem.block(BASE_LATER, other, "baseComponentIds", baseX, "old"));
        List<RuleProblem> after = List.of(
                RuleProblem.block(BASE_LATER, other, "baseComponentIds", baseX, "old, after a rename"),
                RuleProblem.block(BASE_NOT_BREAKUP, other, "baseComponentIds", baseY, "new on another component"),
                RuleProblem.warn(GAP, other, null, null, "a new warning"),
                RuleProblem.block(BASE_EMPTY, saved, "baseComponentIds", null, "about the saved component"),
                RuleProblem.block(PCT_OVER_100, null, null, null, "covered by V11"),
                RuleProblem.block(NAME_TAKEN_HERE, other, "name", saved, "covered by V2"),
                RuleProblem.block(NAME_TAKEN_OTHER_VERSION, other, "name", baseX, "covered by V3"),
                RuleProblem.block(BASE_NOT_BREAKUP, other, "baseComponentIds", baseY, "the same key again"));

        assertThat(PayStructureRules.refusals(List.of(own), before, after, saved)).extracting(RuleProblem::message)
                .containsExactly("Name is required.", "new on another component");
    }

    // =================================================================================================================
    // Status (D23), switch row (D9), delete (D8), Try it
    // =================================================================================================================

    @Test
    void d23_switchingOff_isNeverRefused_andItsNewProblemsComeBackAsWarnings() {
        StatusChangeEvaluation off = PayStructureRules.evaluateStatusChange(daily(), D_HRA, false, ctx());

        assertThat(off.refusals()).isEmpty();
        assertThat(comp(off.after(), D_HRA).active()).isFalse();
        assertThat(off.warnings()).extracting(RuleProblem::code, RuleProblem::severity, RuleProblem::componentId,
                RuleProblem::message).containsExactly(
                tuple(BASE_INACTIVE, RuleProblem.Severity.WARN, D_WEEKOFF, "Week-off Work Pay uses House Rent "
                        + "Allowance, which is inactive, so that part counts as ₹0."),
                tuple(BASE_INACTIVE, RuleProblem.Severity.WARN, D_FESTIVAL, "Festival Pay uses House Rent Allowance, "
                        + "which is inactive, so that part counts as ₹0."));
    }

    @Test
    void d23_switchingBackOn_isRefusedOver100_andOtherNewBlocksAreOnlyWarnings() {
        PayStructureSpec seed = hourly();
        UUID site = newId("Site Allowance");
        PayStructureSpec withSite = seed.withComponent(new ComponentSpec(site, ALLOWANCE, "Site Allowance", "Site",
                false, 4, PCT_OF_PAY_RATE, dec("30"), true, null, null, false, Set.of(), Set.of(), false, null, null));

        StatusChangeEvaluation on = PayStructureRules.evaluateStatusChange(withSite, site, true, ctx());
        assertThat(on.refusals()).extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(PCT_OVER_100, "Switching Site Allowance back on would make the inside of the "
                        + "pay rate 111.665%. Lower a % first: it must be 100% or less."));
        assertThat(on.after()).isEqualTo(withSite);
        assertThat(on.warnings()).isEmpty();

        PayStructureSpec emptyBase = seed.withComponent(new ComponentSpec(site, ALLOWANCE, "Site Allowance", "Site",
                false, 4, PCT_OF_COMPONENTS, dec("10"), true, null, null, false, Set.of(), Set.of(), false, null,
                null));
        StatusChangeEvaluation warned = PayStructureRules.evaluateStatusChange(emptyBase, site, true, ctx());
        assertThat(warned.refusals()).isEmpty();
        assertThat(comp(warned.after(), site).active()).isTrue();
        assertThat(warned.warnings()).extracting(RuleProblem::code, RuleProblem::severity).containsExactly(
                tuple(BASE_EMPTY, RuleProblem.Severity.BLOCK), tuple(GAP, RuleProblem.Severity.WARN));

        UUID overtime = id(HOURLY, OVERTIME_PAY);
        PayStructureSpec overtimeOff = seed.withComponent(comp(seed, overtime).withActive(false));
        assertThat(PayStructureRules.statusChangeProblems(overtimeOff, overtime, true)).isEmpty();
    }

    @Test
    void d9_theSwitchRow_refusesOnlyACategoryInactiveInLawWithNothingScheduled() {
        RulesContext context = ctx(List.of(
                new CategoryRef(EPF, "EPF", "EPF", 1, true, true),
                new CategoryRef(ESIC, "ESIC", "ESIC", 2, false, false),
                new CategoryRef(GRATUITY, "GRATUITY", "Gratuity", 3, false, true)), LATEST);
        PayStructureSpec allOn = daily();
        PayStructureSpec allOff = allOn.withCategorySwitches(Map.of(EPF, false, ESIC, false, GRATUITY, false));

        SwitchRowEvaluation refused = PayStructureRules.evaluateSwitchRow(allOff, Map.of(ESIC, true), context);
        assertThat(refused.refusals())
                .extracting(RuleProblem::code, RuleProblem::field, RuleProblem::detailId, RuleProblem::message)
                .containsExactly(tuple(CATEGORY_INACTIVE_IN_LAW, "categories", ESIC,
                        "ESIC is inactive in the law, so it can’t be switched on."));
        assertThat(refused.after()).isEqualTo(allOff);

        SwitchRowEvaluation scheduled = PayStructureRules.evaluateSwitchRow(allOff, Map.of(GRATUITY, true), context);
        assertThat(scheduled.ok()).isTrue();
        assertThat(scheduled.after().switchedOn(GRATUITY)).isTrue();
        assertThat(scheduled.after().switchedOn(EPF)).isFalse();

        Map<UUID, Boolean> keepAndOff = new LinkedHashMap<>();
        keepAndOff.put(ESIC, true);
        keepAndOff.put(EPF, null);
        SwitchRowEvaluation kept = PayStructureRules.evaluateSwitchRow(allOn, keepAndOff, context);
        assertThat(kept.ok()).isTrue();
        assertThat(kept.after().switchedOn(ESIC)).isTrue();
        assertThat(kept.after().switchedOn(EPF)).isFalse();
        assertThat(kept.after().switchedOn(GRATUITY)).isTrue();

        UUID unknown = newId("professional tax");
        Map<UUID, Boolean> withUnknown = new HashMap<>();
        withUnknown.put(unknown, true);
        assertThat(PayStructureRules.evaluateSwitchRow(allOn, withUnknown, context).refusals())
                .extracting(RuleProblem::code, RuleProblem::detailId, RuleProblem::message)
                .containsExactly(tuple(CATEGORY_UNKNOWN, unknown, "Unknown statutory category."));
    }

    @Test
    void d8_delete_onlyAPlainComponentInNoActiveVersionAndNoBase() {
        PayStructureSpec seed = daily();

        DeleteEvaluation builtIn = PayStructureRules.evaluateDelete(seed, D_BASIC, false);
        assertThat(builtIn.refusals()).extracting(RuleProblem::code, RuleProblem::message).containsExactly(
                tuple(DELETE_BUILT_IN, "Basic Pay is a built-in, so it can’t be deleted."));
        assertThat(builtIn.after()).isEqualTo(seed);
        // "Make it inactive instead" only where that is possible: never for Basic Pay, the balance, Bonus or EL.
        assertThat(PayStructureRules.evaluateDelete(seed, D_BONUS, false).refusals())
                .extracting(RuleProblem::code, RuleProblem::message)
                .containsExactly(tuple(DELETE_BUILT_IN, comp(seed, D_BONUS).name() + " is a built-in, so it can’t be deleted."));
        assertThat(PayStructureRules.evaluateDelete(seed, D_EL, false).refusals())
                .extracting(RuleProblem::message)
                .containsExactly(comp(seed, D_EL).name() + " is a built-in, so it can’t be deleted.");
        assertThat(PayStructureRules.evaluateDelete(seed, D_OT, false).refusals())
                .extracting(RuleProblem::message)
                .containsExactly(comp(seed, D_OT).name() + " is a built-in, so it can’t be deleted. Make it inactive instead.");

        DeleteEvaluation hra = PayStructureRules.evaluateDelete(seed, D_HRA, true);
        assertThat(hra.refusals()).extracting(RuleProblem::code, RuleProblem::message).containsExactly(
                tuple(DELETE_IN_ACTIVE_VERSION, "House Rent Allowance is in an activated version, so it can’t be "
                        + "deleted. Make it inactive instead."),
                tuple(DELETE_IN_BASE, "House Rent Allowance is in the base of Week-off Work Pay, Festival Pay. Untick "
                        + "it there first."));

        PayStructureSpec draft = dailyWithShift();
        DeleteEvaluation shift = PayStructureRules.evaluateDelete(draft, SHIFT, false);
        assertThat(shift.ok()).isTrue();
        assertThat(shift.after().byId(SHIFT)).isEmpty();
        assertThatThrownBy(() -> PayStructureRules.evaluateDelete(seed, newId("nothing"), false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tryIt_prepareForEngine_removesBlockedBaseItems_andTurnsEveryBaseProblemIntoANote() {
        PayStructureSpec seed = daily();
        PayStructureSpec messy = seed.withComponent(comp(seed, D_OT).withBaseComponentIds(ids(D_BASIC, D_BONUS)))
                .withComponent(comp(seed, D_HRA).withActive(false));

        EnginePreparation prepared = PayStructureRules.prepareForEngine(messy);

        assertThat(prepared.structureNotes()).containsExactly(
                "Overtime Pay uses Bonus, which is not in the Pay Rate Breakup. That part counts as ₹0 here, and "
                        + "Activate will block it.",
                "Week-off Work Pay uses House Rent Allowance, which is inactive, so that part counts as ₹0.",
                "Festival Pay uses House Rent Allowance, which is inactive, so that part counts as ₹0.");
        assertThat(comp(prepared.sanitizedSpec(), D_OT).baseComponentIds()).containsExactly(D_BASIC);
        assertThat(comp(prepared.sanitizedSpec(), D_WEEKOFF).baseComponentIds()).containsExactly(D_BASIC, D_HRA, D_BAL);

        EnginePreparation clean = PayStructureRules.prepareForEngine(seed);
        assertThat(clean.structureNotes()).isEmpty();
        assertThat(clean.sanitizedSpec()).isEqualTo(seed);
    }

    @Test
    void tryIt_companyChoices_areActiveBenefitsAndExtraPayWithALowerBelowTheUpperLimit() {
        assertThat(PayStructureRules.companyChoices(daily())).extracting(ComponentSpec::name)
                .containsExactly("Overtime Pay", "Festival Pay");
        assertThat(PayStructureRules.companyChoices(salary())).extracting(ComponentSpec::name)
                .containsExactly("Bonus", "Earned Leave", "Overtime Pay", "Festival Pay");
    }

    // =================================================================================================================
    // check(): the plan's rules the mockup lacks
    // =================================================================================================================

    @Test
    void check_methodGroup_saysWhatIsWrongPlainly() {
        PayStructureSpec seed = daily();
        PayStructureSpec bad = seed.withComponent(withMethod(comp(seed, D_BASIC), FLAT_AMOUNT))
                .withComponent(withMethod(comp(seed, D_EL), DAYS_OF_PAY))
                .withComponent(withMethod(comp(seed, D_NIGHT), PCT_OF_PAY_RATE))
                .withComponent(withMethod(comp(seed, D_OT), null));

        assertThat(PayStructureRules.check(bad, ctx())).extracting(RuleProblem::code, RuleProblem::componentId,
                RuleProblem::message).containsExactly(
                tuple(METHOD_NOT_ALLOWED, D_BASIC,
                        "Basic Pay: “Flat Amount” is not allowed here (the Pay Rate Breakup is % only)."),
                tuple(METHOD_NOT_ALLOWED, D_EL,
                        "Earned Leave: “Days of Pay” is not allowed here (an Included benefit may use % only)."),
                tuple(METHOD_REQUIRED, D_OT, "Overtime Pay: pick a method."),
                tuple(METHOD_NOT_ALLOWED, D_NIGHT, "Night Allowance: “% of Pay Rate” is not allowed here."));
    }

    @Test
    void check_fieldRules_onStoredSpecs() {
        PayStructureSpec seed = daily();
        UUID site = newId("Site");
        UUID unknown = newId("unknown category");
        PayStructureSpec bad = seed
                .withComponent(new ComponentSpec(site, OTHER_EXTRA_PAY, "Site", "Site", true, 6, FLAT_AMOUNT,
                        dec("50"), false, dec("0"), dec("100"), false, Set.of(), Set.of(), false, OVERTIME_HOURS, null))
                .withComponent(withCeiling(comp(seed, D_NIGHT)))
                .withComponent(withStartsAfter(comp(seed, D_OT), new StartsAfter(5, 0, 4)))
                .withComponent(withTicks(comp(seed, D_HRA), ids(EPF, unknown), false))
                .withComponent(withTicks(comp(seed, D_CANCEL), Set.of(), true));

        assertThat(PayStructureRules.check(bad, ctx())).extracting(RuleProblem::code, RuleProblem::componentId,
                RuleProblem::message).containsExactly(
                tuple(CATEGORY_UNKNOWN, D_HRA, "House Rent Allowance: unknown statutory category."),
                tuple(STARTS_AFTER_ORDER, D_OT, "Overtime Pay: “Starts after” hours must be: lower ≤ default ≤ upper."),
                tuple(CEILING_NOT_BONUS, D_NIGHT,
                        "Night Allowance: only Statutory Bonus can apply the government ceiling."),
                tuple(NOT_WAGES, D_CANCEL,
                        "Cancellation Compensation is not wages, so it can’t be ticked or count as wages."),
                tuple(PAID_WHEN_INVALID, site, "Site: pick when it is paid."));

        PayStructureSpec noHours = seed.withComponent(withStartsAfter(comp(seed, D_OT), null));
        assertThat(messages(PayStructureRules.check(noHours, ctx())))
                .containsExactly("Overtime Pay: enter the “Starts after” hours: default, lower and upper.");
        PayStructureSpec lateHours = seed.withComponent(withStartsAfter(comp(seed, D_OT), new StartsAfter(1, 0, 30)));
        assertThat(messages(PayStructureRules.check(lateHours, ctx())))
                .containsExactly("Overtime Pay: “Starts after” hours must be whole hours from 0 to 24.");
        PayStructureSpec balanceWithValue = seed.withComponent(withNumbers(comp(seed, D_BAL), "5", null, null));
        assertThat(messages(PayStructureRules.check(balanceWithValue, ctx())))
                .containsExactly("Conveyance Allowance has no method or value.");
    }

    @Test
    void check_valueAndLimitBounds_onStoredSpecs() {
        PayStructureSpec seed = daily();
        PayStructureSpec bad = seed.withComponent(withNumbers(comp(seed, D_FESTIVAL), "2.12345", "1", "3"))
                .withComponent(withNumbers(comp(seed, D_NIGHT), "0", "-1", "0"))
                .withComponent(withNumbers(comp(seed, D_OT), "2", "1", "11"))
                .withComponent(withNumbers(comp(seed, D_HRA), "-1", null, null));

        assertThat(PayStructureRules.check(bad, ctx())).extracting(RuleProblem::code, RuleProblem::componentId,
                RuleProblem::field, RuleProblem::message).containsExactly(
                tuple(VALUE_INVALID, D_HRA, "value", "House Rent Allowance: enter a value of 0 or more."),
                tuple(LIMITS_OUT_OF_RANGE, D_OT, "companyMax",
                        "Overtime Pay: company limits must be between 0 and 10 for “Multiple of Rate”."),
                tuple(COMPANY_MIN_NEGATIVE, D_NIGHT, "companyMin",
                        "Night Allowance: company limits must be 0 or more."),
                tuple(VALUE_OUT_OF_RANGE, D_FESTIVAL, "value", "Festival Pay: value can have at most 4 decimals."));
    }

    @Test
    void check_builtInsPresentActiveAndOnce_andNamesAcrossEveryStatus() {
        PayStructureSpec seed = daily();

        PayStructureSpec noBasic = seed.withComponent(comp(seed, D_BASIC).withActive(false)).without(D_NIGHT);
        assertThat(PayStructureRules.check(noBasic, ctx())).filteredOn(p -> BUILT_IN_MISSING.equals(p.code()))
                .extracting(RuleProblem::componentId, RuleProblem::message).containsExactly(
                        tuple(D_BASIC, "Needs its built-in Basic Pay"),
                        tuple(null, "Needs its built-in Night Allowance"));

        UUID secondNight = newId("Night Allowance 2");
        PayStructureSpec twoNights = seed.withComponent(new ComponentSpec(secondNight, NIGHT_ALLOWANCE,
                "Night Allowance 2", "Night 2", false, 9, FLAT_AMOUNT, dec("0"), false, dec("0"), dec("0"), false,
                Set.of(), Set.of(), false, null, null));
        assertThat(PayStructureRules.check(twoNights, ctx()))
                .extracting(RuleProblem::code, RuleProblem::componentId, RuleProblem::detailId, RuleProblem::message)
                .containsExactly(tuple(BUILT_IN_DUPLICATE, secondNight, D_NIGHT,
                        "A built-in can appear only once: Night Allowance"));

        UUID duplicate = newId("duplicate");
        PayStructureSpec inactiveDuplicate = seed.withComponent(new ComponentSpec(duplicate, ALLOWANCE,
                "house rent allowance", "HRA 2", false, 5, PCT_OF_PAY_RATE, dec("1"), true, null, null, false,
                Set.of(), Set.of(), false, null, null));
        assertThat(PayStructureRules.check(inactiveDuplicate, ctx()))
                .extracting(RuleProblem::code, RuleProblem::componentId, RuleProblem::detailId, RuleProblem::message)
                .containsExactly(tuple(NAME_TAKEN_HERE, duplicate, D_HRA, "“house rent allowance” already exists in "
                        + "this Pay Structure (names ignore capital letters and spaces)."));
    }

    // =================================================================================================================
    // Activate: slot table, D5, D10, rule 10, legal limits, items 9-14
    // =================================================================================================================

    @Test
    void activation_slotTable_putsEveryProblemInItsSlot() {
        PayStructureSpec seed = daily();
        UUID secondNight = newId("Night Allowance 2");
        UUID duplicate = newId("House Rent allowance");
        PayStructureSpec messy = seed.without(D_EL)
                .withComponent(new ComponentSpec(secondNight, NIGHT_ALLOWANCE, "Night Allowance 2", "Night 2", true,
                        9, FLAT_AMOUNT, dec("0"), false, dec("0"), dec("0"), false, Set.of(), Set.of(), false, null,
                        null))
                .withComponent(new ComponentSpec(duplicate, ALLOWANCE, "House Rent allowance", "HRA 2", true, 4,
                        PCT_OF_PAY_RATE, dec("1"), true, null, null, false, Set.of(), Set.of(), false, null, null))
                .withComponent(withNumbers(comp(seed, D_FESTIVAL), "5", "1", "3"))
                .withComponent(withTicks(comp(seed, D_CANCEL), Set.of(), true));
        RulesContext context = ctx(List.of(
                new CategoryRef(EPF, "EPF", "EPF", 1, true, true),
                new CategoryRef(ESIC, "ESIC", "ESIC", 2, false, false),
                new CategoryRef(GRATUITY, "GRATUITY", "Gratuity", 3, true, true)), new LatestActive(1, TOMORROW));

        List<ActivationItem> items = PayStructureRules.activationChecks(messy, context, TOMORROW,
                SampleOutcome.passed());

        assertThat(items).extracting(ActivationItem::status, ActivationItem::code, ActivationItem::text)
                .containsExactly(
                        tuple(OK, null, "Basic Pay is there (built in, always active)"),
                        tuple(OK, null, "Balance of Pay Rate is there (Conveyance Allowance): last, active, no method"),
                        tuple(BLOCK, BUILT_IN_MISSING, "Needs its built-in Earned Leave"),
                        tuple(BLOCK, BUILT_IN_DUPLICATE, "A built-in can appear only once: Night Allowance"),
                        tuple(WARN, GAP, "House Rent allowance is not in the base of Week-off Work Pay, Festival Pay, "
                                + "but Conveyance Allowance is. House Rent allowance takes its share from Conveyance "
                                + "Allowance, so that pay goes down. Tick House Rent allowance there if it should "
                                + "count."),
                        tuple(BLOCK, NOT_WAGES,
                                "Cancellation Compensation is not wages, so it can’t be ticked or count as wages."),
                        tuple(OK, null, "Every method is allowed where it sits (inside the rate: % only)"),
                        tuple(OK, null, "Every “Of which components?” list uses only components worked out before it"),
                        tuple(OK, null, "Inside the pay rate uses 80.165% (100% or less); the balance gets 19.835%"),
                        tuple(OK, null, "No line below 0 at sample pay rates (minimum wage, 1.5×, 3×)"),
                        tuple(OK, null, "Bonus limits respect the legal minimum (8.33%)"),
                        tuple(BLOCK, EL_INACTIVE, "Earned Leave is inactive. Make it active: every vacancy pays "
                                + "Earned Leave."),
                        tuple(WARN, OT_BELOW_MIN, "Overtime lower limit 1× is below the legal minimum 2×. Allowed, but "
                                + "companies will see a warning (§2.5)."),
                        tuple(BLOCK, LIMITS_ORDER, "Default outside the company limits: Festival Pay"),
                        tuple(BLOCK, NAME_TAKEN_HERE, "Duplicate names: House Rent allowance"),
                        tuple(OK, null, "Effective date 19-Dec-2026 is not in the past"),
                        tuple(BLOCK, DATE_NOT_AFTER_LATEST,
                                "Effective date must be after 19-Dec-2026, when v1 starts."),
                        tuple(BLOCK, CATEGORY_INACTIVE_IN_LAW, "ESIC is switched on, but it is inactive in the law on "
                                + "19-Dec-2026. Switch it off in this draft, or pick a date when it is active."));
        assertThat(items.get(2).componentIds()).isEmpty();
        assertThat(items.get(3).componentIds()).containsExactly(D_NIGHT, secondNight);
        assertThat(items.get(13).componentIds()).containsExactly(D_FESTIVAL);
        assertThat(items.get(14).componentIds()).containsExactly(duplicate, D_HRA);
    }

    @Test
    void activation_items1And2_blockWhenBasicIsInactiveOrTheBalanceIsMissing() {
        PayStructureSpec seed = daily();
        List<ActivationItem> items = PayStructureRules.activationChecks(
                seed.withComponent(comp(seed, D_BASIC).withActive(false)).without(D_BAL), ctx(), TOMORROW,
                SampleOutcome.passed());

        assertThat(items.subList(0, 2)).extracting(ActivationItem::status, ActivationItem::code, ActivationItem::text,
                ActivationItem::componentIds).containsExactly(
                tuple(BLOCK, BUILT_IN_MISSING, "Needs its built-in Basic Pay", List.of(D_BASIC)),
                tuple(BLOCK, BUILT_IN_MISSING, "Needs its built-in Balance of Pay Rate", List.of()));
    }

    @Test
    void d5_theEffectiveDateMustBeAfterTheLatestActiveVersion() {
        RulesContext context = ctx(categories(), new LatestActive(1, TOMORROW));

        List<ActivationItem> sameDay = PayStructureRules.activationChecks(daily(), context, TOMORROW,
                SampleOutcome.passed());
        assertThat(sameDay.get(sameDay.size() - 2).text()).isEqualTo("Effective date 19-Dec-2026 is not in the past");
        assertThat(sameDay.get(sameDay.size() - 1)).extracting(ActivationItem::status, ActivationItem::code,
                ActivationItem::text).containsExactly(BLOCK, DATE_NOT_AFTER_LATEST,
                "Effective date must be after 19-Dec-2026, when v1 starts.");

        assertThat(PayStructureRules.activationChecks(daily(), context, TOMORROW.plusDays(1), SampleOutcome.passed()))
                .noneMatch(ActivationItem::isBlock);
        assertThat(PayStructureRules.activationChecks(daily(), ctx(categories(), null), TOMORROW,
                SampleOutcome.passed())).noneMatch(ActivationItem::isBlock);
    }

    @Test
    void item14_aMissingOrPastDateBlocks_todayIsFine() {
        for (java.time.LocalDate date : java.util.Arrays.asList(TODAY.minusDays(1), null)) {
            List<ActivationItem> items =
                    PayStructureRules.activationChecks(daily(), ctx(), date, SampleOutcome.passed());
            assertThat(items).filteredOn(ActivationItem::isBlock).extracting(ActivationItem::code, ActivationItem::text)
                    .containsExactly(tuple(DATE_PAST, "Effective date must be today or later"));
        }
        assertThat(texts(PayStructureRules.activationChecks(daily(), ctx(), TODAY, SampleOutcome.passed())))
                .contains("Effective date 18-Dec-2026 is not in the past");
    }

    @Test
    void d10_theSampleLine_negativeBlocks_anEngineErrorOmitsIt_aMissingSettingBlocks() {
        List<ActivationItem> negative =
                PayStructureRules.activationChecks(daily(), ctx(), TOMORROW, SampleOutcome.negative());
        assertThat(negative.get(6)).extracting(ActivationItem::status, ActivationItem::code, ActivationItem::text)
                .containsExactly(BLOCK, NEGATIVE_LINE, "Some line goes below 0 at sample pay rates");

        List<ActivationItem> failed =
                PayStructureRules.activationChecks(daily(), ctx(), TOMORROW, SampleOutcome.engineFailed());
        assertThat(failed).hasSize(10).noneMatch(i -> i.text().contains("sample pay rates"));

        SampleOutcome missing = SampleOutcome.settingsMissing(List.of(PayStructureTexts.NORMAL_WORKING_DAY_HOURS));
        assertThat(missing.sampleOmitted()).isTrue();
        List<ActivationItem> noSetting = PayStructureRules.activationChecks(daily(), ctx(), TOMORROW, missing);
        assertThat(noSetting.get(6)).extracting(ActivationItem::status, ActivationItem::code, ActivationItem::text)
                .containsExactly(BLOCK, SETTING_MISSING, "No value for “Normal working-day hours” on 19-Dec-2026.");
        assertThat(noSetting).hasSize(11).noneMatch(i -> i.text().contains("sample pay rates"));
    }

    /** Review S1: with no date chosen the values are read as of today, so the texts name today, never "—". */
    @Test
    void noDateChosen_theDatedTextsNameToday_theDayTheValuesWereReadFor() {
        SampleOutcome missing = SampleOutcome.settingsMissing(List.of(PayStructureTexts.NORMAL_WORKING_DAY_HOURS));
        List<ActivationItem> items = PayStructureRules.activationChecks(daily(), ctx(), null, missing);

        assertThat(items.get(6)).extracting(ActivationItem::code, ActivationItem::text)
                .containsExactly(SETTING_MISSING, "No value for “Normal working-day hours” on 18-Dec-2026.");
        assertThat(items).noneMatch(i -> i.text().contains("—."));
        assertThat(items).filteredOn(i -> DATE_PAST.equals(i.code())).extracting(ActivationItem::text)
                .containsExactly("Effective date must be today or later");
    }

    @Test
    void rule10_aSwitchedOnCategoryMustBeActiveInLawOnTheDate() {
        RulesContext context = ctx(List.of(
                new CategoryRef(GRATUITY, "GRATUITY", "Gratuity", 3, false, true),
                new CategoryRef(EPF, "EPF", "EPF", 1, true, true),
                new CategoryRef(ESIC, "ESIC", "ESIC", 2, false, false)), LATEST);

        assertThat(PayStructureRules.activationChecks(daily(), context, TOMORROW, SampleOutcome.passed()))
                .filteredOn(i -> CATEGORY_INACTIVE_IN_LAW.equals(i.code())).extracting(ActivationItem::text)
                .containsExactly(
                        "ESIC is switched on, but it is inactive in the law on 19-Dec-2026. Switch it off in this "
                                + "draft, or pick a date when it is active.",
                        "Gratuity is switched on, but it is inactive in the law on 19-Dec-2026. Switch it off in this "
                                + "draft, or pick a date when it is active.");

        PayStructureSpec switchedOff = daily().withCategorySwitches(Map.of(EPF, true, ESIC, false, GRATUITY, false));
        assertThat(PayStructureRules.activationChecks(switchedOff, context, TOMORROW, SampleOutcome.passed()))
                .noneMatch(ActivationItem::isBlock);
    }

    @Test
    void legalLimitMissing_takesTheSlotOfTheLimitItCantCompare() {
        List<ActivationItem> daily =
                PayStructureRules.activationChecks(daily(), ctx(LegalLimits.none()), TOMORROW, SampleOutcome.passed());
        assertThat(daily).filteredOn(i -> LEGAL_LIMIT_MISSING.equals(i.code())).extracting(ActivationItem::text)
                .containsExactly("The legal limit “Bonus legal minimum” has no value on 19-Dec-2026.",
                        "The legal limit “Overtime legal minimum multiplier” has no value on 19-Dec-2026.");
        assertThat(daily.get(7).code()).isEqualTo(LEGAL_LIMIT_MISSING);
        assertThat(daily.get(7).componentIds()).containsExactly(D_BONUS);

        List<ActivationItem> salary =
                PayStructureRules.activationChecks(salary(), ctx(LegalLimits.none()), TOMORROW, SampleOutcome.passed());
        assertThat(salary).filteredOn(i -> LEGAL_LIMIT_MISSING.equals(i.code())).extracting(ActivationItem::text)
                .containsExactly("The legal limit “Bonus legal minimum” has no value on 19-Dec-2026.",
                        "The legal limit “EL floor (Salary)” has no value on 19-Dec-2026.",
                        "The legal limit “Overtime legal minimum multiplier” has no value on 19-Dec-2026.");

        PayStructureSpec seed = daily();
        PayStructureSpec noLimits = seed.withComponent(withNumbers(comp(seed, D_BONUS), "8.33", null, null));
        assertThat(texts(PayStructureRules.activationChecks(noLimits, ctx(LegalLimits.none()), TOMORROW,
                SampleOutcome.passed()))).contains("Bonus limits respect the legal minimum (not set)");
    }

    @Test
    void items9to11_bonusEarnedLeaveAndOvertime() {
        PayStructureSpec salary = salary();
        UUID bonus = id(SALARY, STATUTORY_BONUS);
        UUID el = id(SALARY, EARNED_LEAVE);
        PayStructureSpec low = salary.withComponent(withNumbers(comp(salary, bonus), "8.33", "5", "20"))
                .withComponent(withNumbers(comp(salary, el), "1.25", "1", "3"));

        assertThat(PayStructureRules.activationChecks(low, ctx(), TOMORROW, SampleOutcome.passed()))
                .filteredOn(ActivationItem::isBlock)
                .extracting(ActivationItem::code, ActivationItem::text, ActivationItem::componentIds).containsExactly(
                        tuple(BONUS_BELOW_MIN, "Bonus lower limit 5% is below the legal minimum 8.33%", List.of(bonus)),
                        tuple(EL_BELOW_FLOOR, "EL lower limit 1 days is below the EL floor 1.25 days", List.of(el)));

        PayStructureSpec seed = daily();
        PayStructureSpec inactive = seed.withComponent(comp(seed, D_BONUS).withActive(false))
                .withComponent(comp(seed, D_EL).withActive(false));
        assertThat(PayStructureRules.activationChecks(inactive, ctx(), TOMORROW, SampleOutcome.passed()))
                .filteredOn(i -> BONUS_INACTIVE.equals(i.code()) || EL_INACTIVE.equals(i.code()))
                .extracting(ActivationItem::status, ActivationItem::text, ActivationItem::componentIds)
                .containsExactly(
                        tuple(BLOCK, "Bonus is inactive. Make it active: every vacancy pays Bonus.", List.of(D_BONUS)),
                        tuple(BLOCK, "Earned Leave is inactive. Make it active: every vacancy pays Earned Leave.",
                                List.of(D_EL)));

        PayStructureSpec atMinimum = seed.withComponent(withNumbers(comp(seed, D_OT), "2", "2", "3"));
        assertThat(PayStructureRules.activationChecks(atMinimum, ctx(), TOMORROW, SampleOutcome.passed()))
                .noneMatch(i -> OT_BELOW_MIN.equals(i.code()));
    }

    // =================================================================================================================
    // Small API facts
    // =================================================================================================================

    @Test
    void valueMax_perMethod_isAnInputSanityLimit() {
        assertThat(PayStructureRules.valueMax(PCT_OF_PAY_RATE)).isEqualByComparingTo("100");
        assertThat(PayStructureRules.valueMax(PCT_OF_COMPONENTS)).isEqualByComparingTo("1000");
        assertThat(PayStructureRules.valueMax(MULTIPLE_OF_RATE)).isEqualByComparingTo("10");
        assertThat(PayStructureRules.valueMax(FLAT_AMOUNT)).isEqualByComparingTo("1000000");
        assertThat(PayStructureRules.valueMax(DAYS_OF_PAY)).isEqualByComparingTo("31");
    }

    @Test
    void evaluators_refuseUnknownComponentsAndIncompleteNewOnes() {
        PayStructureSpec seed = daily();
        ComponentDraft draft = newDraft("Dust Allowance", PCT_OF_PAY_RATE, "1");

        assertThatThrownBy(() -> edit(seed, newId("nothing"), draft)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PayStructureRules.evaluateComponentSave(seed, draft, null, null, newId("n"), ctx()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> add(seed, PAY_RATE_BREAKUP, D_HRA, draft))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PayStructureRules.statusChangeProblems(seed, newId("nothing"), true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // =================================================================================================================

    private static PayStructureSpec dailyWithShift() {
        return added(daily(), PAY_RATE_BREAKUP, SHIFT, newDraft("Shift Allowance", PCT_OF_PAY_RATE, "5"));
    }

    /**
     * Selftest A1's exact activation list of a fresh draft (mockup-selftests §2.4) as (status, code, text): the
     * Daily table with the type's 100% line, and without the Overtime warning when the type has no Overtime.
     */
    private static Tuple[] a1Lines(String insideTheRateLine, boolean overtimeWarning) {
        List<Tuple> lines = new ArrayList<>(List.of(
                tuple(OK, null, "Basic Pay is there (built in, always active)"),
                tuple(OK, null, "Balance of Pay Rate is there (Conveyance Allowance): last, active, no method"),
                tuple(OK, null, "Each built-in appears once"),
                tuple(OK, null, "Every method is allowed where it sits (inside the rate: % only)"),
                tuple(OK, null, "Every “Of which components?” list uses only components worked out before it"),
                tuple(OK, null, insideTheRateLine),
                tuple(OK, null, "No line below 0 at sample pay rates (minimum wage, 1.5×, 3×)"),
                tuple(OK, null, "Bonus limits respect the legal minimum (8.33%)")));
        if (overtimeWarning) {
            lines.add(tuple(WARN, OT_BELOW_MIN, "Overtime lower limit 1× is below the legal minimum 2×. Allowed, but "
                    + "companies will see a warning (§2.5)."));
        }
        lines.add(tuple(OK, null, "Names are unique"));
        lines.add(tuple(OK, null, "Effective date 19-Dec-2026 is not in the past"));
        return lines.toArray(Tuple[]::new);
    }

    /** The gap warning of rules §3.6, verbatim, on a Daily draft (its balance is Conveyance Allowance). */
    private static String dailyGapWarning(String allowance, String missingFrom) {
        return allowance + " is not in the base of " + missingFrom + ", but Conveyance Allowance is. " + allowance
                + " takes its share from Conveyance Allowance, so that pay goes down. Tick " + allowance
                + " there if it should count.";
    }

    /** The base problems of {@code seed} after giving one component another base, as (code, severity, item, text). */
    private static List<Tuple> problems(PayStructureSpec seed, UUID componentId, Set<UUID> base) {
        PayStructureSpec spec = seed.withComponent(comp(seed, componentId).withBaseComponentIds(base));
        return PayStructureRules.baseProblems(spec).stream()
                .map(p -> tuple(p.code(), p.severity(), p.detailId(), p.message())).toList();
    }

    private static Set<UUID> ids(UUID... ids) {
        return new LinkedHashSet<>(List.of(ids));
    }

    private static ComponentSpec withMethod(ComponentSpec c, CalculationMethod method) {
        return new ComponentSpec(c.componentId(), c.kind(), c.name(), c.payslipName(), c.active(), c.displayOrder(),
                method, c.value(), c.insidePayRate(), c.companyMin(), c.companyMax(), c.countsAsWages(),
                c.statutoryCategoryIds(), c.baseComponentIds(), c.applyBonusCeiling(), c.paidWhen(), c.startsAfter());
    }

    private static ComponentSpec withNumbers(ComponentSpec c, String value, String min, String max) {
        return new ComponentSpec(c.componentId(), c.kind(), c.name(), c.payslipName(), c.active(), c.displayOrder(),
                c.method(), value == null ? null : dec(value), c.insidePayRate(), min == null ? null : dec(min),
                max == null ? null : dec(max), c.countsAsWages(), c.statutoryCategoryIds(), c.baseComponentIds(),
                c.applyBonusCeiling(), c.paidWhen(), c.startsAfter());
    }

    private static ComponentSpec withTicks(ComponentSpec c, Set<UUID> ticks, boolean wages) {
        return new ComponentSpec(c.componentId(), c.kind(), c.name(), c.payslipName(), c.active(), c.displayOrder(),
                c.method(), c.value(), c.insidePayRate(), c.companyMin(), c.companyMax(), wages, ticks,
                c.baseComponentIds(), c.applyBonusCeiling(), c.paidWhen(), c.startsAfter());
    }

    private static ComponentSpec withCeiling(ComponentSpec c) {
        return new ComponentSpec(c.componentId(), c.kind(), c.name(), c.payslipName(), c.active(), c.displayOrder(),
                c.method(), c.value(), c.insidePayRate(), c.companyMin(), c.companyMax(), c.countsAsWages(),
                c.statutoryCategoryIds(), c.baseComponentIds(), true, c.paidWhen(), c.startsAfter());
    }

    private static ComponentSpec withStartsAfter(ComponentSpec c, StartsAfter startsAfter) {
        return new ComponentSpec(c.componentId(), c.kind(), c.name(), c.payslipName(), c.active(), c.displayOrder(),
                c.method(), c.value(), c.insidePayRate(), c.companyMin(), c.companyMax(), c.countsAsWages(),
                c.statutoryCategoryIds(), c.baseComponentIds(), c.applyBonusCeiling(), c.paidWhen(), startsAfter);
    }
}
