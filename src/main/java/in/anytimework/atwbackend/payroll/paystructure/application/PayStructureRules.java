package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.engine.PayUnits;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.paystructure.application.RuleCodes.*;

/**
 * THE Pay Structure rule checker (design §6): one pure class that decides every accept / refuse / warn of the Pay
 * Structures screen, ported from the approved mockup (rules §1.5, §3.1-§3.9, §4.3-§4.4, §5, §7.7) with the design's
 * decisions applied (D1, D5, D6, D9, D10, D11, D17, D18, D23, D27).
 *
 * <p><b>Why one pure class.</b> Save, validate, Copy, the version detail and Activate must agree, so they all call
 * the same methods here. The class has no Spring annotations, no repositories and no clock: the services load the
 * version into a {@link PayStructureSpec}, gather the outside facts into a {@link RulesContext}, call one method, and
 * persist or respond. That also makes every rule testable with plain JUnit.</p>
 *
 * <p><b>Where to start reading.</b> {@link #check} is the whole-version checker (Activate, Copy, the detail view);
 * {@link #evaluateComponentSave} is what validate and Save call; the other {@code evaluate…} methods serve the other
 * draft actions; {@link #activationChecks} builds the Activate dialog's list.</p>
 *
 * <p>Numbers are {@link BigDecimal} compared with {@code compareTo}; texts go through {@link PayText},
 * {@link PayUnits} and {@link PayStructureTexts}.</p>
 */
public final class PayStructureRules {

    /** Name and payslip name: 1-100 characters after cleaning (design D11). */
    public static final int NAME_MAX_LENGTH = 100;
    /** Values and company limits: at most 4 decimals, the stored scale (design D11, D21). */
    public static final int VALUE_MAX_DECIMALS = 4;
    /** "Starts after" hours: whole hours from 0 ... */
    public static final int STARTS_AFTER_MIN_HOURS = 0;
    /** ... to 24 (design D11, R23). */
    public static final int STARTS_AFTER_MAX_HOURS = 24;

    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final String REORDER_PREFIX = "Can’t use this order: ";
    private static final String ENGINE_BLOCK_SUFFIX = " That part counts as ₹0 here, and Activate will block it.";

    /**
     * Blocks that a component save never refuses through the "added" half of D6: only the saved component's name
     * can change, so V2 / V3 already cover the name codes, and V11 covers the 100% check.
     */
    private static final Set<String> NOT_REFUSED_AS_ADDED = Set.of(PCT_OVER_100, NAME_TAKEN_HERE,
            NAME_TAKEN_OTHER_VERSION);

    // Request property names, as the DTO spells them (design D25: "field paths match the DTO properties").
    private static final String F_NAME = "name";
    private static final String F_PAYSLIP_NAME = "payslipName";
    private static final String F_METHOD = "calculationMethod";
    private static final String F_VALUE = "value";
    private static final String F_COMPANY_MIN = "companyMin";
    private static final String F_COMPANY_MAX = "companyMax";
    private static final String F_WAGES = "countsAsWages";
    private static final String F_TICKS = "statutoryCategoryIds";
    private static final String F_BASE = "baseComponentIds";
    private static final String F_CEILING = "applyBonusCeiling";
    private static final String F_PAID_WHEN = "paidWhen";
    private static final String F_SA_DEFAULT = "startsAfterHours.defaultHours";
    private static final String F_SA_MIN = "startsAfterHours.minHours";
    private static final String F_SA_MAX = "startsAfterHours.maxHours";
    private static final String F_ALLOWANCE_IDS = "allowanceIds";
    private static final String F_CATEGORIES = "categories";

    private PayStructureRules() {
    }

    // =================================================================================================================
    // Methods and base candidates (rules §1.5, §3.2)
    // =================================================================================================================

    /**
     * The methods a kind may use (rules §1.5). The order matters: a new component starts on the first one. An
     * Included benefit sits inside the pay rate, so it keeps only the % methods (design D17: {@code included} is true
     * only for a Benefits component set to Included; it changes nothing elsewhere). The balance and Cancellation
     * Compensation have no method at all.
     */
    public static List<CalculationMethod> methodsFor(ComponentKind kind, boolean included) {
        Objects.requireNonNull(kind, "kind");
        List<CalculationMethod> all = switch (kind) {
            case BASIC_PAY -> List.of(CalculationMethod.PCT_OF_PAY_RATE);
            case BALANCE_OF_PAY_RATE, CANCELLATION_COMPENSATION -> List.of();
            case ALLOWANCE -> List.of(CalculationMethod.PCT_OF_PAY_RATE, CalculationMethod.PCT_OF_COMPONENTS);
            case STATUTORY_BONUS -> List.of(CalculationMethod.PCT_OF_COMPONENTS);
            case EARNED_LEAVE -> List.of(CalculationMethod.PCT_OF_COMPONENTS, CalculationMethod.DAYS_OF_PAY);
            case OTHER_BENEFIT -> List.of(CalculationMethod.PCT_OF_COMPONENTS, CalculationMethod.DAYS_OF_PAY,
                    CalculationMethod.FLAT_AMOUNT);
            case OVERTIME_PAY -> List.of(CalculationMethod.MULTIPLE_OF_RATE);
            case NIGHT_ALLOWANCE -> List.of(CalculationMethod.FLAT_AMOUNT, CalculationMethod.MULTIPLE_OF_RATE);
            case WEEK_OFF_WORK_PAY -> List.of(CalculationMethod.MULTIPLE_OF_RATE, CalculationMethod.FLAT_AMOUNT);
            case FESTIVAL_PAY -> List.of(CalculationMethod.MULTIPLE_OF_RATE);
            case OTHER_EXTRA_PAY -> List.of(CalculationMethod.FLAT_AMOUNT, CalculationMethod.PCT_OF_COMPONENTS);
        };
        if (included && kind.section() == PaySection.BENEFITS) {
            return all.stream().filter(CalculationMethod::isPercent).toList();
        }
        return all;
    }

    /** The method a new component of this kind starts on ({@code methodsFor(kind, included).get(0)}), or null. */
    public static CalculationMethod defaultMethod(ComponentKind kind, boolean included) {
        List<CalculationMethod> methods = methodsFor(kind, included);
        return methods.isEmpty() ? null : methods.get(0);
    }

    /**
     * Whether a kind may be made inactive: everything except Basic Pay and the balance (rules §7.7), since step 1g
     * Statutory Bonus and Earned Leave (plan §18 AJ-4: every vacancy pays them; CA to confirm, §17 item 29) and, since
     * step 2h, Cancellation Compensation (plan §18 BB-11: it is charged whenever a company cancels late).
     */
    public static boolean canBeInactive(ComponentKind kind) {
        return switch (kind) {
            case BASIC_PAY, BALANCE_OF_PAY_RATE, STATUTORY_BONUS, EARNED_LEAVE, CANCELLATION_COMPENSATION -> false;
            default -> true;
        };
    }

    /**
     * The upper bound of a value (and of its company limits) for a method (design D11): an input sanity limit, not
     * a law. {@code % of Pay Rate} 100, {@code % of Other Components} 1000, {@code Multiple of Rate} 10,
     * {@code Flat Amount} 10,00,000, {@code Days of Pay} 31. The lower bound is always 0.
     */
    public static BigDecimal valueMax(CalculationMethod method) {
        return switch (Objects.requireNonNull(method, "method")) {
            case PCT_OF_PAY_RATE -> new BigDecimal("100");
            case PCT_OF_COMPONENTS -> new BigDecimal("1000");
            case MULTIPLE_OF_RATE -> new BigDecimal("10");
            case FLAT_AMOUNT -> new BigDecimal("1000000");
            case DAYS_OF_PAY -> new BigDecimal("31");
        };
    }

    /**
     * "Of which components?" for a saved component (rules §3.2), using its own section and Included choice.
     */
    public static List<BaseCandidate> baseCandidates(PayStructureSpec spec, ComponentSpec target) {
        Objects.requireNonNull(target, "target");
        return baseCandidates(spec, target.componentId(), target.section(), target.included());
    }

    /**
     * "Of which components?" (rules §3.2): only components worked out before this one are offered.
     * <ul>
     *   <li>An allowance gets Basic Pay plus the Active allowances above it. It keeps its own place while inactive;
     *       a new one ({@code componentId == null}) goes last, so it gets every Active allowance. The balance and
     *       inactive rows are never offered.</li>
     *   <li>A benefit gets the Active Breakup rows (an Included one without the balance, which would go round in a
     *       circle) plus the Active Extra Pay items except Cancellation Compensation.</li>
     *   <li>An Extra Pay item gets every Active Breakup row, the balance too.</li>
     * </ul>
     * The order is the one the tests assert and the one base items are stored in (R26): Breakup rows in calculation
     * order, then Extra Pay by display order.
     *
     * @param componentId the component the list is for, or {@code null} for a new one
     * @param section     its section
     * @param included    for Benefits: the Included choice as currently picked in the form (ignored elsewhere)
     */
    public static List<BaseCandidate> baseCandidates(PayStructureSpec spec, UUID componentId, PaySection section,
                                                     boolean included) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(section, "section");
        List<ComponentSpec> activeBreakup = spec.breakupInOrder().stream().filter(ComponentSpec::active).toList();
        List<ComponentSpec> picked = new ArrayList<>();
        switch (section) {
            case PAY_RATE_BREAKUP -> {
                List<ComponentSpec> seq = spec.breakupInOrder().stream()
                        .filter(c -> c.active() || c.componentId().equals(componentId))
                        .filter(c -> !isBalance(c))
                        .toList();
                int self = componentId == null ? -1 : indexOf(seq, componentId);
                List<ComponentSpec> before = self >= 0 ? seq.subList(0, self) : seq;
                before.stream().filter(c -> c.active() && !c.componentId().equals(componentId)).forEach(picked::add);
            }
            case BENEFITS -> {
                activeBreakup.stream().filter(c -> !(included && isBalance(c))).forEach(picked::add);
                spec.section(PaySection.EXTRA_PAY).stream()
                        .filter(c -> c.active() && c.kind() != ComponentKind.CANCELLATION_COMPENSATION
                                && !c.componentId().equals(componentId))
                        .forEach(picked::add);
            }
            case EXTRA_PAY -> picked.addAll(activeBreakup);
        }
        return picked.stream().map(c -> toCandidate(c, section)).toList();
    }

    // =================================================================================================================
    // The 100% check (rules §3.4)
    // =================================================================================================================

    /**
     * THE 100% check (rules §3.4). Pass over the Active Breakup rows in calculation order, skipping the balance:
     * {@code % of Pay Rate} reserves its value; {@code % of Other Components} reserves its value of the rows already
     * passed; anything else reserves 0. Each row also carries the Included benefits worked out on it, each counted at
     * its upper limit ({@code max ?? value ?? 0}), because a company may pick up to that. {@code used} is the sum of
     * {@code pct × (1 + load)}; the balance gets the rest.
     *
     * <p>Exact: every step is a multiplication or a ÷100 ({@code movePointLeft(2)}), so {@code over} compares with
     * 100 and no tolerance. Seeds: Daily / Hourly / Piece Rate 81.665 (balance 18.335), Salary 75 (25).</p>
     */
    public static PctUse pctUse(PayStructureSpec spec) {
        Objects.requireNonNull(spec, "spec");
        List<ComponentSpec> loading = spec.section(PaySection.BENEFITS).stream()
                .filter(b -> b.active() && b.included() && b.method() != null && b.method().isPercent())
                .toList();
        Map<UUID, BigDecimal> shares = new HashMap<>();
        List<PctUse.Row> rows = new ArrayList<>();
        BigDecimal used = BigDecimal.ZERO;
        for (ComponentSpec c : spec.breakupInOrder()) {
            if (!c.active() || isBalance(c)) {
                continue;
            }
            BigDecimal x = BigDecimal.ZERO;
            if (c.method() == CalculationMethod.PCT_OF_PAY_RATE) {
                x = orZero(c.value());
            } else if (c.method() == CalculationMethod.PCT_OF_COMPONENTS) {
                BigDecimal sum = BigDecimal.ZERO;
                for (UUID id : c.baseComponentIds()) {
                    sum = sum.add(shares.getOrDefault(id, BigDecimal.ZERO));
                }
                x = sum.multiply(orZero(c.value())).movePointLeft(2);
            }
            shares.put(c.componentId(), x);
            BigDecimal load = BigDecimal.ZERO;
            for (ComponentSpec b : loading) {
                if (b.baseComponentIds().contains(c.componentId())) {
                    load = load.add(top(b).movePointLeft(2));
                }
            }
            BigDecimal insideShare = x.multiply(load);
            rows.add(new PctUse.Row(c.componentId(), c.name(), x, load, insideShare));
            used = used.add(x.multiply(BigDecimal.ONE.add(load)));
        }
        BigDecimal balance = HUNDRED.subtract(used);
        boolean over = used.compareTo(HUNDRED) > 0;
        Optional<ComponentSpec> balanceRow = spec.breakupInOrder().stream().filter(PayStructureRules::isBalance)
                .findFirst();
        String balanceName = balanceRow.map(ComponentSpec::name)
                .orElse(ComponentKind.BALANCE_OF_PAY_RATE.label());
        return new PctUse(used, balance, over, balanceRow.map(ComponentSpec::componentId).orElse(null),
                balanceName, rows, PayStructureTexts.barText(used, balance, balanceName),
                PayStructureTexts.rowsText(rows));
    }

    // =================================================================================================================
    // The whole-version checker
    // =================================================================================================================

    /**
     * Checks a whole version (design §6.1): what Activate blocks on, what Copy reports and what the detail view shows.
     * The order is the mockup's (rules §3.5): the method group, the base group, the 100% check, the gap warnings;
     * then the rules the plan requires and the mockup lacks: built-ins present (Basic and the balance active) and
     * once, then per component in calculation order its name rules (unique in the version, never another
     * identity's name in an ACTIVE version) and its field rules (design D11, D17, paidWhen, the ceiling,
     * "starts after", ticks).
     *
     * <p>Names and field rules check every status; the method and base groups check Active components only, as the
     * mockup does; {@code LIMITS_ORDER} checks Active components only, as activation item 12 does.</p>
     */
    public static List<RuleProblem> check(PayStructureSpec spec, RulesContext ctx) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(ctx, "ctx");
        List<RuleProblem> out = new ArrayList<>();
        List<ComponentSpec> ordered = spec.calculationOrder();

        // 1. method group (Active components that have a method)
        for (ComponentSpec c : ordered) {
            if (!c.active() || !c.kind().hasMethod()) {
                continue;
            }
            if (c.method() == null) {
                out.add(RuleProblem.block(METHOD_REQUIRED, c.componentId(), F_METHOD, null,
                        c.name() + ": pick a method."));
            } else if (!methodsFor(c.kind(), c.included()).contains(c.method())) {
                out.add(RuleProblem.block(METHOD_NOT_ALLOWED, c.componentId(), F_METHOD, null,
                        c.name() + ": “" + c.method().label() + "” is not allowed here"
                                + (c.included() ? " (an Included benefit may use % only)"
                                : c.section() == PaySection.PAY_RATE_BREAKUP ? " (the Pay Rate Breakup is % only)" : "")
                                + "."));
            }
        }

        // 2. base group, 3. the 100% check, 4. gap warnings
        out.addAll(baseProblems(spec));
        PctUse use = pctUse(spec);
        if (use.over()) {
            out.add(RuleProblem.block(PCT_OVER_100, null, null, null, pctOverText(use.used())));
        }
        out.addAll(baseGapWarnings(spec));

        // 5. built-ins: present (Basic and the balance active) and once
        for (ComponentKind kind : missingBuiltIns(spec)) {
            UUID inactiveRow = spec.components().stream().filter(c -> c.kind() == kind)
                    .map(ComponentSpec::componentId).findFirst().orElse(null);
            out.add(RuleProblem.block(BUILT_IN_MISSING, inactiveRow, null, null, "Needs its built-in " + kind.label()));
        }
        for (ComponentKind kind : builtInKinds()) {
            List<ComponentSpec> rows = ordered.stream().filter(c -> c.kind() == kind).toList();
            for (int i = 1; i < rows.size(); i++) {
                out.add(RuleProblem.block(BUILT_IN_DUPLICATE, rows.get(i).componentId(), null,
                        rows.get(0).componentId(), "A built-in can appear only once: " + kind.label()));
            }
        }

        // 6. per component: names, then field rules
        Map<String, ComponentSpec> firstWithName = new HashMap<>();
        for (ComponentSpec c : ordered) {
            checkNames(c, ctx, firstWithName, out);
            checkFields(c, ctx, out);
        }
        return List.copyOf(out);
    }

    /** Copy never refuses (design D7): it returns the full check of the copied draft. */
    public static List<RuleProblem> checkCopy(PayStructureSpec after, RulesContext ctx) {
        return check(after, ctx);
    }

    /**
     * The base problems of a version (rules §3.3, mockup {@code baseProblems}): only Active components whose method
     * needs a base are checked. B1 (empty base) skips that component's other checks; B3 (an inactive item) is a
     * warning — the item counts as ₹0 — and skips that item's other checks. Every other problem blocks.
     */
    public static List<RuleProblem> baseProblems(PayStructureSpec spec) {
        Objects.requireNonNull(spec, "spec");
        List<RuleProblem> out = new ArrayList<>();
        Map<UUID, Integer> pos = positions(spec.breakupInOrder().stream().filter(ComponentSpec::active).toList());
        for (ComponentSpec c : spec.calculationOrder()) {
            if (!c.active() || c.method() == null || !c.method().needsBase()) {
                continue;
            }
            if (c.baseComponentIds().isEmpty()) {
                out.add(RuleProblem.block(BASE_EMPTY, c.componentId(), F_BASE, null, c.name()
                        + ": its base is empty. Tick at least one component under “Of which components?”."));
                continue;
            }
            for (UUID baseId : c.baseComponentIds()) {
                Optional<ComponentSpec> found = spec.byId(baseId);
                if (found.isEmpty()) {
                    out.add(RuleProblem.block(BASE_MISSING, c.componentId(), F_BASE, baseId,
                            c.name() + ": a component in its base no longer exists."));
                    continue;
                }
                ComponentSpec b = found.get();
                if (!b.active()) {
                    out.add(RuleProblem.warn(BASE_INACTIVE, c.componentId(), F_BASE, baseId,
                            c.name() + " uses " + b.name() + ", which is inactive, so that part counts as ₹0."));
                    continue;
                }
                Reason reason = whyNotAllowed(c, b, pos);
                if (reason != null) {
                    out.add(RuleProblem.block(reason.code(), c.componentId(), F_BASE, baseId,
                            c.name() + " uses " + b.name() + ", which " + reason.why() + "."));
                }
            }
        }
        return List.copyOf(out);
    }

    /**
     * The new-allowance gap warnings (rules §3.6, plan §18 Z): an allowance takes its share from the balance, so a
     * base that holds the balance but not the allowance shrinks when the allowance is added. A warning, never a block:
     * the admin decides.
     */
    public static List<RuleProblem> baseGapWarnings(PayStructureSpec spec) {
        Objects.requireNonNull(spec, "spec");
        Map<UUID, List<String>> misses = gapMisses(spec);
        if (misses.isEmpty()) {
            return List.of();
        }
        String balanceName = spec.breakupInOrder().stream().filter(PayStructureRules::isBalance)
                .map(ComponentSpec::name).findFirst().orElse(ComponentKind.BALANCE_OF_PAY_RATE.label());
        List<RuleProblem> out = new ArrayList<>();
        misses.forEach((allowanceId, miss) -> {
            String name = spec.byId(allowanceId).map(ComponentSpec::name).orElse("");
            out.add(RuleProblem.warn(GAP, allowanceId, null, null,
                    PayStructureTexts.gapWarning(name, miss, balanceName)));
        });
        return List.copyOf(out);
    }

    /**
     * For each Active allowance with a gap, the names of the bases it is missing from (rules §3.6), in base-list order
     * (Breakup → Benefits → Extra Pay, display order inside each). Empty when the balance is missing or inactive. The
     * services use it for the row note ({@link PayStructureTexts#gapRowNote}).
     */
    public static Map<UUID, List<String>> gapMisses(PayStructureSpec spec) {
        Objects.requireNonNull(spec, "spec");
        Map<UUID, List<String>> out = new LinkedHashMap<>();
        gapLists(spec).forEach((allowanceId, lists) ->
                out.put(allowanceId, lists.stream().map(ComponentSpec::name).toList()));
        return out;
    }

    /** The Active built-in Extra Pay item paid on this event, if any: the "twin" an Other Extra Pay would copy. */
    public static Optional<ComponentSpec> twinOf(PayStructureSpec spec, PayEvent event) {
        if (event == null) {
            return Optional.empty();
        }
        return spec.section(PaySection.EXTRA_PAY).stream()
                .filter(c -> c.active() && c.kind().builtIn() && c.kind().fixedEvent() == event)
                .findFirst();
    }

    /**
     * The values a company may choose (rules §10): every Active Benefit or Extra Pay item with a lower limit below its
     * upper limit, Benefits first, then Extra Pay, each by display order.
     */
    public static List<ComponentSpec> companyChoices(PayStructureSpec spec) {
        List<ComponentSpec> rows = new ArrayList<>(spec.section(PaySection.BENEFITS));
        rows.addAll(spec.section(PaySection.EXTRA_PAY));
        return rows.stream()
                .filter(c -> c.active() && c.companyMin() != null && c.companyMax() != null
                        && c.companyMin().compareTo(c.companyMax()) < 0)
                .toList();
    }

    // =================================================================================================================
    // Component save: validate and Save (rules §4.4, design D6, D11, D17, D18, D24)
    // =================================================================================================================

    /**
     * Evaluates one component save; validate and Save both call this, so they can't differ (design §6.4).
     *
     * @param before      the draft as it is now
     * @param draft       the form as sent
     * @param componentId the component being edited, or {@code null} for a new one
     * @param section     the section of a new component (it decides the plain kind); ignored for an edit
     * @param newId       the identity id a new component gets (validate passes a temporary one); ignored for an edit
     * @throws IllegalArgumentException when {@code componentId} is not in the draft, or a new component lacks
     *                                  {@code section} / {@code newId} (the services answer 404 / 400 first)
     */
    public static ComponentSaveEvaluation evaluateComponentSave(PayStructureSpec before, ComponentDraft draft,
                                                                UUID componentId, PaySection section, UUID newId,
                                                                RulesContext ctx) {
        Objects.requireNonNull(ctx, "ctx");
        Prepared p = prepare(before, draft, componentId, section, newId);
        List<RuleProblem> own = ownProblems(p, ctx);
        List<RuleProblem> checkBefore = check(before, ctx);
        List<RuleProblem> checkAfter = check(p.after(), ctx);
        List<RuleProblem> refusals = refusals(own, checkBefore, checkAfter, p.selfId());

        Set<UUID> candidateIds = idsOf(p.candidates());
        List<BaseCandidate> dropped = new ArrayList<>();
        if (p.existing() != null && p.effectiveMethod() != null && p.effectiveMethod().needsBase()) {
            for (UUID baseId : p.existing().baseComponentIds()) {
                if (!candidateIds.contains(baseId)) {
                    dropped.add(droppedItem(before, baseId, p.kind().section()));
                }
            }
        }

        // Design D24: every gap the save adds, whichever component was saved (see added(): a longer gap list counts).
        List<RuleProblem> warnings = new ArrayList<>();
        added(before, p.after(), checkBefore, checkAfter).stream().filter(w -> GAP.equals(w.code()))
                .forEach(warnings::add);
        checkAfter.stream().filter(w -> BASE_INACTIVE.equals(w.code()) && !w.isBlock()
                && p.selfId().equals(w.componentId())).forEach(warnings::add);
        if (p.kind() == ComponentKind.OTHER_EXTRA_PAY) {
            PayEvent event = PayUnits.eventOf(p.kind(), draft.paidWhen());
            if (event.pickable()) {
                twinOf(before, event).ifPresent(twin -> warnings.add(RuleProblem.warn(TWIN, p.selfId(), F_PAID_WHEN,
                        twin.componentId(), PayStructureTexts.twinHint(twin.name(), event))));
            }
        }
        if (!dropped.isEmpty()) {
            warnings.add(RuleProblem.warn(BASE_NOT_OFFERED, p.selfId(), F_BASE, null,
                    PayStructureTexts.notOfferedWarning(dropped.stream().map(BaseCandidate::name).toList())));
        }
        // A warning is not repeated when the same problem (same key) already refuses the save, e.g. the B3 warning
        // for an inactive base item that design D18 refuses.
        Set<RuleProblem.Key> refusalKeys = keys(refusals);
        warnings.removeIf(w -> refusalKeys.contains(w.key()));

        PayStructureType type = before.type();
        String limitsText = p.spec() == null ? null : PayStructureTexts.limitsText(p.spec(), type);
        String unitLabel = PayUnits.unitLabel(p.kind(),
                p.kind() == ComponentKind.OTHER_EXTRA_PAY ? draft.paidWhen() : null, p.effectiveMethod(), type);
        List<String> gap = p.kind() == ComponentKind.ALLOWANCE ? gapMisses(p.after()).get(p.selfId()) : null;
        String saveMessage = PayStructureTexts.saveMessage(p.existing() == null, p.displayName(), gap);
        return new ComponentSaveEvaluation(p.spec(), p.after(), refusals, warnings, checkAfter, pctUse(p.after()),
                p.methods(), p.effectiveMethod(), p.candidates(), dropped, limitsText, unitLabel, saveMessage);
    }

    /**
     * The saved component's own problems (rules §4.4 V1-V11 plus design D11, D17, D18), every one of them, in the
     * mockup's order (the dialog shows the first). This is the "own" half of design D6.
     */
    public static List<RuleProblem> validateComponentSave(PayStructureSpec before, ComponentDraft draft,
                                                          UUID componentId, PaySection section, UUID newId,
                                                          RulesContext ctx) {
        Objects.requireNonNull(ctx, "ctx");
        return ownProblems(prepare(before, draft, componentId, section, newId), ctx);
    }

    /**
     * Design D6's refusal set for a component save: {@code own ∪ added}, own first. {@code added} = every BLOCK of
     * {@code checkAfter} whose key (code, component, detail) was not in {@code checkBefore}, that is not about the
     * saved component (its own problems already cover it) and is not a 100% or name problem (only the saved
     * component's name and numbers can change, so V2 / V3 / V11 already cover those). Other components' old problems
     * never refuse a save, so a draft that Copy left with several problems can be fixed one save at a time.
     */
    public static List<RuleProblem> refusals(List<RuleProblem> own, List<RuleProblem> checkBefore,
                                             List<RuleProblem> checkAfter, UUID savedComponentId) {
        List<RuleProblem> out = new ArrayList<>(own);
        Set<RuleProblem.Key> seen = new HashSet<>(keys(own));
        Set<RuleProblem.Key> beforeKeys = keys(checkBefore);
        for (RuleProblem b : checkAfter) {
            if (b.isBlock() && !beforeKeys.contains(b.key()) && !Objects.equals(b.componentId(), savedComponentId)
                    && !NOT_REFUSED_AS_ADDED.contains(b.code()) && seen.add(b.key())) {
                out.add(b);
            }
        }
        return List.copyOf(out);
    }

    // =================================================================================================================
    // Status, order, switch row, delete (rules §3.8, §7.7; design D6, D8, D9, D23)
    // =================================================================================================================

    /**
     * The refusals of a status change (design D23, rules §7.7): Basic Pay, the balance, Bonus and Earned Leave (plan
     * §18 AJ-4) can't be switched off, and
     * switching a Breakup or Benefits row back on is refused when the inside of the rate would go over 100% (Extra Pay
     * is never inside the rate, so it switches on unchecked). Switching off is never refused otherwise.
     */
    public static List<RuleProblem> statusChangeProblems(PayStructureSpec spec, UUID componentId, boolean active) {
        ComponentSpec c = require(spec, componentId);
        if (!active && c.kind() == ComponentKind.BASIC_PAY) {
            return List.of(RuleProblem.block(ALWAYS_ACTIVE, c.componentId(), null, null,
                    PayStructureTexts.basicAlwaysNeeded()));
        }
        if (!active && c.kind() == ComponentKind.BALANCE_OF_PAY_RATE) {
            return List.of(RuleProblem.block(ALWAYS_ACTIVE, c.componentId(), null, null,
                    PayStructureTexts.balanceAlwaysNeeded(c.name())));
        }
        if (!active && (c.kind() == ComponentKind.STATUTORY_BONUS || c.kind() == ComponentKind.EARNED_LEAVE)) {
            return List.of(RuleProblem.block(ALWAYS_ACTIVE, c.componentId(), null, null,
                    PayStructureTexts.alwaysPaid(c.name())));
        }
        if (!active && c.kind() == ComponentKind.CANCELLATION_COMPENSATION) {
            return List.of(RuleProblem.block(ALWAYS_ACTIVE, c.componentId(), null, null,
                    PayStructureTexts.cancellationAlwaysCharged(c.name())));
        }
        if (active && !c.active() && c.section() != PaySection.EXTRA_PAY) {
            PctUse use = pctUse(spec.withComponent(c.withActive(true)));
            if (use.over()) {
                return List.of(RuleProblem.block(PCT_OVER_100, c.componentId(), null, null,
                        PayStructureTexts.switchingBackOnOver100(c.name(), use.used())));
            }
        }
        return List.of();
    }

    /**
     * Makes a component active or inactive (design D23). Every other problem the change adds comes back in
     * {@code warnings} with its own severity, as the mockup allows the change and Activate blocks later. A gap counts
     * as added when an allowance now misses a base it did not miss before (design D24), e.g. when a base that holds
     * the balance is switched back on.
     */
    public static StatusChangeEvaluation evaluateStatusChange(PayStructureSpec before, UUID componentId,
                                                              boolean active, RulesContext ctx) {
        Objects.requireNonNull(ctx, "ctx");
        ComponentSpec c = require(before, componentId);
        List<RuleProblem> refusals = statusChangeProblems(before, componentId, active);
        if (!refusals.isEmpty()) {
            return new StatusChangeEvaluation(before, refusals, List.of());
        }
        PayStructureSpec after = before.withComponent(c.withActive(active));
        return new StatusChangeEvaluation(after, List.of(),
                added(before, after, check(before, ctx), check(after, ctx)));
    }

    /**
     * Every BLOCK a reorder adds (rules §3.8 adapted per design D6), each prefixed {@code Can’t use this order: }.
     * An order change can't change names or percentages, so nothing is excluded.
     */
    public static List<RuleProblem> moveCheck(PayStructureSpec before, PayStructureSpec after, RulesContext ctx) {
        return added(before, after, check(before, ctx), check(after, ctx)).stream()
                .filter(RuleProblem::isBlock)
                .map(p -> p.withMessage(REORDER_PREFIX + p.message()))
                .toList();
    }

    /**
     * A new allowance order (design §6.4): the list must hold every allowance of the draft exactly once, inactive
     * ones included; then the Pay Rate Breakup is renumbered 1..n (Basic first, the balance last) and
     * {@link #moveCheck} refuses any block the order adds.
     */
    public static ReorderEvaluation evaluateReorder(PayStructureSpec before, List<UUID> allowanceIds,
                                                    RulesContext ctx) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(ctx, "ctx");
        Set<UUID> expected = new HashSet<>();
        before.components().stream().filter(c -> c.kind() == ComponentKind.ALLOWANCE)
                .forEach(c -> expected.add(c.componentId()));
        // anyMatch, not contains(null): an immutable List.of(...) throws on contains(null) instead of answering.
        boolean exact = allowanceIds != null && allowanceIds.stream().noneMatch(Objects::isNull)
                && allowanceIds.size() == expected.size() && new HashSet<>(allowanceIds).equals(expected);
        if (!exact) {
            return new ReorderEvaluation(before, List.of(RuleProblem.block(ORDER_INVALID, null, F_ALLOWANCE_IDS, null,
                    "The order must list every allowance of this draft exactly once.")));
        }
        int order = 1;
        List<ComponentSpec> renumbered = new ArrayList<>();
        for (ComponentSpec c : before.breakupInOrder()) {
            if (c.kind() == ComponentKind.BASIC_PAY) {
                renumbered.add(c.withDisplayOrder(order++));
            }
        }
        for (UUID id : allowanceIds) {
            renumbered.add(require(before, id).withDisplayOrder(order++));
        }
        for (ComponentSpec c : before.breakupInOrder()) {
            if (isBalance(c)) {
                renumbered.add(c.withDisplayOrder(order++));
            }
        }
        PayStructureSpec after = before;
        for (ComponentSpec c : renumbered) {
            after = after.withComponent(c);
        }
        List<RuleProblem> refusals = moveCheck(before, after, ctx);
        return new ReorderEvaluation(refusals.isEmpty() ? after : before, refusals);
    }

    /**
     * Changes the statutory switch row (design D9, plan §11 rule 10). Switching ON is refused for a category that is
     * inactive in law today and has no scheduled version that makes it active (a category whose first version is in
     * the future CAN be switched on, to prepare a draft); an already-on category stays allowed. Switching OFF is
     * always allowed. An unknown category id is refused. Unlisted categories keep their value.
     *
     * @param changes category id → on/off ({@code null} counts as off), in the order to report problems
     */
    public static SwitchRowEvaluation evaluateSwitchRow(PayStructureSpec before, Map<UUID, Boolean> changes,
                                                        RulesContext ctx) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(changes, "changes");
        Objects.requireNonNull(ctx, "ctx");
        List<RuleProblem> refusals = new ArrayList<>();
        Map<UUID, Boolean> next = new LinkedHashMap<>(before.categorySwitches());
        for (Map.Entry<UUID, Boolean> change : changes.entrySet()) {
            UUID id = change.getKey();
            boolean on = Boolean.TRUE.equals(change.getValue());
            Optional<CategoryRef> ref = id == null ? Optional.empty() : ctx.category(id);
            if (ref.isEmpty()) {
                refusals.add(RuleProblem.block(CATEGORY_UNKNOWN, null, F_CATEGORIES, id,
                        "Unknown statutory category."));
                continue;
            }
            if (on && !before.switchedOn(id) && !ref.get().activeNowOrScheduled()) {
                refusals.add(RuleProblem.block(CATEGORY_INACTIVE_IN_LAW, null, F_CATEGORIES, id,
                        ref.get().name() + " is inactive in the law, so it can’t be switched on."));
                continue;
            }
            next.put(id, on);
        }
        return new SwitchRowEvaluation(refusals.isEmpty() ? before.withCategorySwitches(next) : before, refusals);
    }

    /**
     * Deletes a component from the draft (design D8): only a plain component that is in no activated version and in
     * no other component's base. A built-in is refused outright, with "make it inactive instead" only when it can be
     * made inactive ({@link #canBeInactive}: not Basic Pay, the balance, Bonus, Earned Leave or Cancellation
     * Compensation); otherwise every reason is reported.
     *
     * @param inActiveVersion the component's identity has a row in an ACTIVE version (the service knows this)
     */
    public static DeleteEvaluation evaluateDelete(PayStructureSpec before, UUID componentId, boolean inActiveVersion) {
        ComponentSpec c = require(before, componentId);
        List<RuleProblem> refusals = new ArrayList<>();
        if (c.kind().builtIn()) {
            refusals.add(RuleProblem.block(DELETE_BUILT_IN, c.componentId(), null, null,
                    c.name() + " is a built-in, so it can’t be deleted."
                            + (canBeInactive(c.kind()) ? " Make it inactive instead." : "")));
        } else {
            if (inActiveVersion) {
                refusals.add(RuleProblem.block(DELETE_IN_ACTIVE_VERSION, c.componentId(), null, null,
                        c.name() + " is in an activated version, so it can’t be deleted. Make it inactive instead."));
            }
            List<String> owners = before.calculationOrder().stream()
                    .filter(o -> !o.componentId().equals(c.componentId())
                            && o.baseComponentIds().contains(c.componentId()))
                    .map(ComponentSpec::name)
                    .toList();
            if (!owners.isEmpty()) {
                refusals.add(RuleProblem.block(DELETE_IN_BASE, c.componentId(), null, null,
                        c.name() + " is in the base of " + PayText.join(owners, PayText.COMMA)
                                + ". Untick it there first."));
            }
        }
        return new DeleteEvaluation(refusals.isEmpty() ? before.without(componentId) : before, refusals);
    }

    // =================================================================================================================
    // Try it and Activate
    // =================================================================================================================

    /**
     * Prepares a version for the engine in Try it (design §6.4, §8.4 step 2): blocked base items are removed, so they
     * count as ₹0, and every base problem becomes a note — {@code {message}}, plus
     * {@code  That part counts as ₹0 here, and Activate will block it.} for a block (mockup calc L611).
     */
    public static EnginePreparation prepareForEngine(PayStructureSpec spec) {
        Objects.requireNonNull(spec, "spec");
        List<RuleProblem> problems = baseProblems(spec);
        List<String> notes = new ArrayList<>();
        Map<UUID, Set<UUID>> blocked = new LinkedHashMap<>();
        for (RuleProblem p : problems) {
            notes.add(p.message() + (p.isBlock() ? ENGINE_BLOCK_SUFFIX : ""));
            if (p.isBlock() && p.componentId() != null && p.detailId() != null) {
                blocked.computeIfAbsent(p.componentId(), k -> new HashSet<>()).add(p.detailId());
            }
        }
        PayStructureSpec sanitized = spec;
        for (Map.Entry<UUID, Set<UUID>> entry : blocked.entrySet()) {
            ComponentSpec c = require(spec, entry.getKey());
            Set<UUID> kept = new LinkedHashSet<>(c.baseComponentIds());
            kept.removeAll(entry.getValue());
            sanitized = sanitized.withComponent(c.withBaseComponentIds(kept));
        }
        return new EnginePreparation(sanitized, notes);
    }

    /**
     * The Activate dialog's checks (rules §5, design §6.1), in the mockup's order: (1) Basic Pay, (2) the balance and
     * any other missing built-in, (3) built-ins once, (4) every other {@link #check} problem in its order, (5-7) the
     * ✅ lines of the method, base and 100% groups, (8) the engine sample, (9) Bonus, (10) Earned Leave, (11)
     * Overtime, (12) limits, (13) duplicate names, (14) the effective date; then design D5 (after the latest ACTIVE
     * date) and D9 (switched-on categories active in law on the date).
     *
     * @param ctx           its legal limits and categories must be read as of {@code effectiveFrom}, or as of
     *                      {@code ctx.today()} when it is {@code null}
     * @param effectiveFrom the chosen date; {@code null} = not chosen yet (item 14 blocks, and the dated texts name
     *                      today, the date the values were read for)
     * @param sampleOutcome the rule-5 engine sample, run by the service (design D10)
     */
    public static List<ActivationItem> activationChecks(PayStructureSpec spec, RulesContext ctx,
                                                        LocalDate effectiveFrom, SampleOutcome sampleOutcome) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(sampleOutcome, "sampleOutcome");
        List<ActivationItem> items = new ArrayList<>();
        List<RuleProblem> checks = check(spec, ctx);
        List<ComponentSpec> all = spec.calculationOrder().stream().filter(ComponentSpec::active).toList();
        List<ComponentKind> missing = missingBuiltIns(spec);
        // The date the settings, limits and law were read for: with no date chosen the service reads them as of
        // today, so the texts name today rather than "—" (design D3's {dd-MMM-yyyy}).
        String date = PayText.date(effectiveFrom != null ? effectiveFrom : ctx.today());

        // 1-2: Basic Pay and the balance, then any other missing built-in
        if (missing.contains(ComponentKind.BASIC_PAY)) {
            items.add(ActivationItem.block(BUILT_IN_MISSING, "Needs its built-in Basic Pay",
                    idsOfKind(spec, ComponentKind.BASIC_PAY)));
        } else {
            items.add(ActivationItem.ok("Basic Pay is there (built in, always active)"));
        }
        if (missing.contains(ComponentKind.BALANCE_OF_PAY_RATE)) {
            items.add(ActivationItem.block(BUILT_IN_MISSING, "Needs its built-in Balance of Pay Rate",
                    idsOfKind(spec, ComponentKind.BALANCE_OF_PAY_RATE)));
        } else {
            String balanceName = all.stream().filter(PayStructureRules::isBalance).map(ComponentSpec::name)
                    .findFirst().orElse("");
            items.add(ActivationItem.ok("Balance of Pay Rate is there (" + balanceName
                    + "): last, active, no method"));
        }
        for (ComponentKind kind : missing) {
            if (kind != ComponentKind.BASIC_PAY && kind != ComponentKind.BALANCE_OF_PAY_RATE) {
                items.add(ActivationItem.block(BUILT_IN_MISSING, "Needs its built-in " + kind.label(), List.of()));
            }
        }

        // 3: each built-in once
        List<RuleProblem> duplicates = withCode(checks, BUILT_IN_DUPLICATE);
        if (duplicates.isEmpty()) {
            items.add(ActivationItem.ok("Each built-in appears once"));
        } else {
            Set<ComponentKind> kinds = new HashSet<>();
            duplicates.forEach(d -> spec.byId(d.componentId()).ifPresent(c -> kinds.add(c.kind())));
            List<ComponentKind> sortedKinds = kinds.stream()
                    .sorted(Comparator.comparingInt(ComponentKind::builtInOrder)).toList();
            List<UUID> ids = new ArrayList<>();
            spec.calculationOrder().stream().filter(c -> kinds.contains(c.kind()))
                    .forEach(c -> ids.add(c.componentId()));
            items.add(ActivationItem.block(BUILT_IN_DUPLICATE, "A built-in can appear only once: "
                    + PayText.join(sortedKinds.stream().map(ComponentKind::label).toList(), PayText.COMMA), ids));
        }

        // 4: every other check() problem, in check() order (method, base, pct, gap; then the plan's extra rules)
        Set<String> slotted = Set.of(BUILT_IN_MISSING, BUILT_IN_DUPLICATE, NAME_TAKEN_HERE, LIMITS_ORDER);
        checks.stream().filter(p -> !slotted.contains(p.code())).map(ActivationItem::of).forEach(items::add);

        // 5-7: the ✅ lines of the mockup's groups
        boolean methodBlock = checks.stream().anyMatch(p -> p.isBlock()
                && (METHOD_REQUIRED.equals(p.code()) || METHOD_NOT_ALLOWED.equals(p.code())));
        boolean baseBlock = checks.stream().anyMatch(p -> p.isBlock() && p.code().startsWith("BASE_"));
        boolean pctBlock = checks.stream().anyMatch(p -> PCT_OVER_100.equals(p.code()));
        if (!methodBlock) {
            items.add(ActivationItem.ok("Every method is allowed where it sits (inside the rate: % only)"));
        }
        if (!baseBlock) {
            items.add(ActivationItem.ok("Every “Of which components?” list uses only components worked out before it"));
        }
        if (!pctBlock) {
            PctUse use = pctUse(spec);
            items.add(ActivationItem.ok("Inside the pay rate uses " + PayText.fmtv(use.used())
                    + "% (100% or less); the balance gets " + PayText.fmtv(use.balance()) + "%"));
        }

        // 8: the engine sample (design D10), or the missing settings that stopped it (design D3)
        if (!sampleOutcome.missingSettings().isEmpty()) {
            for (String label : sampleOutcome.missingSettings()) {
                items.add(ActivationItem.block(SETTING_MISSING, "No value for “" + label + "” on " + date + ".",
                        List.of()));
            }
        } else if (!sampleOutcome.engineError()) {
            items.add(sampleOutcome.negativeLine()
                    ? ActivationItem.block(NEGATIVE_LINE, "Some line goes below 0 at sample pay rates", List.of())
                    : ActivationItem.ok("No line below 0 at sample pay rates (minimum wage, 1.5×, 3×)"));
        }

        LegalLimits limits = ctx.limits();
        // 9: Statutory Bonus
        Optional<ComponentSpec> bonus = firstActive(all, ComponentKind.STATUTORY_BONUS);
        if (bonus.isEmpty()) {
            // Only an old version's Copy can bring an inactive Bonus: the status change refuses it (plan §18 AJ-4).
            items.add(ActivationItem.block(BONUS_INACTIVE,
                    "Bonus is inactive. Make it active: every vacancy pays Bonus.",
                    idsOfKind(spec, ComponentKind.STATUTORY_BONUS)));
        } else if (bonus.get().companyMin() != null && limits.bonusMinPercent() == null) {
            items.add(legalLimitMissing(PayStructureTexts.BONUS_LEGAL_MINIMUM, date, bonus.get()));
        } else if (bonus.get().companyMin() != null
                && bonus.get().companyMin().compareTo(limits.bonusMinPercent()) < 0) {
            items.add(ActivationItem.block(BONUS_BELOW_MIN, "Bonus lower limit "
                            + PayText.fmtv(bonus.get().companyMin()) + "% is below the legal minimum "
                            + PayText.fmtv(limits.bonusMinPercent()) + "%",
                    List.of(bonus.get().componentId())));
        } else {
            items.add(ActivationItem.ok("Bonus limits respect the legal minimum "
                    + (limits.bonusMinPercent() == null ? PayStructureTexts.NOT_SET
                    : "(" + PayText.fmtv(limits.bonusMinPercent()) + "%)")));
        }

        // 10: Earned Leave (only a Salary Days-of-Pay EL is compared with the floor; nothing else is listed)
        // TODO(1b-question): O3 - is there a floor for a % Earned Leave (Daily, Hourly, Piece Rate, or a Salary EL
        //  switched to %)? The mockup compares only a Salary Days-of-Pay EL with "EL floor (Salary)"; kept as is.
        Optional<ComponentSpec> el = firstActive(all, ComponentKind.EARNED_LEAVE);
        if (el.isEmpty()) {
            items.add(ActivationItem.block(EL_INACTIVE,
                    "Earned Leave is inactive. Make it active: every vacancy pays Earned Leave.",
                    idsOfKind(spec, ComponentKind.EARNED_LEAVE)));
        } else if (el.get().method() == CalculationMethod.DAYS_OF_PAY && spec.type() == PayStructureType.SALARY
                && el.get().companyMin() != null) {
            if (limits.earnedLeaveMinDays() == null) {
                items.add(legalLimitMissing(PayStructureTexts.EL_FLOOR_SALARY, date, el.get()));
            } else if (el.get().companyMin().compareTo(limits.earnedLeaveMinDays()) < 0) {
                items.add(ActivationItem.block(EL_BELOW_FLOOR, "EL lower limit " + PayText.fmtv(el.get().companyMin())
                                + " days is below the EL floor " + PayText.fmtv(limits.earnedLeaveMinDays()) + " days",
                        List.of(el.get().componentId())));
            }
        }

        // 11: Overtime below the legal minimum multiplier (a warning; no ✅ line)
        // TODO(1b-question): the mockup has no legal-minimum check for Festival Pay's lower limit (say, below 1×);
        //  none is invented here, so only the company limits (item 12) and the D10 sample look at it.
        Optional<ComponentSpec> overtime = firstActive(all, ComponentKind.OVERTIME_PAY);
        if (overtime.isPresent() && overtime.get().companyMin() != null) {
            BigDecimal minimum = limits.overtimeMinMultiplier();
            if (minimum == null) {
                items.add(legalLimitMissing(PayStructureTexts.OVERTIME_LEGAL_MINIMUM_MULTIPLIER, date, overtime.get()));
            } else if (overtime.get().companyMin().compareTo(minimum) < 0) {
                items.add(ActivationItem.warn(OT_BELOW_MIN, "Overtime lower limit "
                                + PayText.fmtv(overtime.get().companyMin()) + "× is below the legal minimum "
                                + PayText.fmtv(minimum) + "×. Allowed, but companies will see a warning (§2.5).",
                        List.of(overtime.get().componentId())));
            }
        }

        // 12: defaults outside the company limits (merged; no ✅ line)
        List<RuleProblem> limitProblems = withCode(checks, LIMITS_ORDER);
        if (!limitProblems.isEmpty()) {
            List<UUID> ids = limitProblems.stream().map(RuleProblem::componentId).toList();
            items.add(ActivationItem.block(LIMITS_ORDER, "Default outside the company limits: "
                    + PayText.join(namesOf(spec, ids), PayText.COMMA), ids));
        }

        // 13: duplicate names (merged; names as stored, design D1 / R19)
        List<RuleProblem> nameProblems = withCode(checks, NAME_TAKEN_HERE);
        if (nameProblems.isEmpty()) {
            items.add(ActivationItem.ok("Names are unique"));
        } else {
            List<UUID> flagged = nameProblems.stream().map(RuleProblem::componentId).toList();
            Set<UUID> ids = new LinkedHashSet<>();
            nameProblems.forEach(p -> {
                ids.add(p.componentId());
                if (p.detailId() != null) {
                    ids.add(p.detailId());
                }
            });
            items.add(ActivationItem.block(NAME_TAKEN_HERE, "Duplicate names: "
                    + PayText.join(namesOf(spec, flagged), PayText.COMMA), new ArrayList<>(ids)));
        }

        // 14: the effective date, then design D5 and D9
        if (effectiveFrom == null || effectiveFrom.isBefore(ctx.today())) {
            items.add(ActivationItem.block(DATE_PAST, "Effective date must be today or later", List.of()));
        } else {
            items.add(ActivationItem.ok("Effective date " + date + " is not in the past"));
        }
        LatestActive latest = ctx.latestActive();
        if (latest != null && effectiveFrom != null && !effectiveFrom.isAfter(latest.effectiveFrom())) {
            items.add(ActivationItem.block(DATE_NOT_AFTER_LATEST, "Effective date must be after "
                    + PayText.date(latest.effectiveFrom()) + ", when v" + latest.versionNo() + " starts.", List.of()));
        }
        ctx.categories().stream()
                .sorted(Comparator.comparingInt(CategoryRef::displayOrder))
                .filter(cat -> spec.switchedOn(cat.id()) && !cat.activeInLaw())
                .forEach(cat -> items.add(ActivationItem.block(CATEGORY_INACTIVE_IN_LAW, cat.name()
                        + " is switched on, but it is inactive in the law on " + date
                        + ". Switch it off in this draft, or pick a date when it is active.", List.of())));
        return List.copyOf(items);
    }

    // =================================================================================================================
    // Internals: the component-save normaliser (design D17) and own problems
    // =================================================================================================================

    /** Everything one component save needs, worked out once so validate and Save share it. */
    private record Prepared(PayStructureSpec before, ComponentDraft draft, ComponentSpec existing, ComponentKind kind,
                            UUID selfId, boolean included, List<CalculationMethod> methods,
                            CalculationMethod effectiveMethod, List<BaseCandidate> candidates, ComponentSpec probe,
                            ComponentSpec spec, PayStructureSpec probeAfter, PayStructureSpec after,
                            String displayName) {
    }

    private static Prepared prepare(PayStructureSpec before, ComponentDraft draft, UUID componentId,
                                    PaySection section, UUID newId) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(draft, "draft");
        ComponentSpec existing = null;
        if (componentId != null) {
            existing = require(before, componentId);
        } else {
            Objects.requireNonNull(section, "section");
            Objects.requireNonNull(newId, "newId");
            if (before.byId(newId).isPresent()) {
                throw new IllegalArgumentException("Component " + newId + " is already in this version");
            }
        }
        ComponentKind kind = existing != null ? existing.kind() : section.plainKind();
        PaySection sec = kind.section();
        UUID selfId = existing != null ? existing.componentId() : newId;
        boolean included = sec == PaySection.BENEFITS && Boolean.TRUE.equals(draft.insidePayRate());
        List<CalculationMethod> methods = methodsFor(kind, included);
        // Null-safe on purpose: List.of(...).contains(null) throws instead of answering false.
        CalculationMethod typedMethod = draft.calculationMethod();
        CalculationMethod effective = typedMethod != null && methods.contains(typedMethod) ? typedMethod
                : (methods.isEmpty() ? null : methods.get(0));
        List<BaseCandidate> candidates = baseCandidates(before, existing != null ? selfId : null, sec, included);
        ComponentSpec probe = normalize(before, draft, existing, kind, selfId, included, candidates);
        boolean representable = kind != ComponentKind.OVERTIME_PAY || startsAfterOf(draft) != null;
        ComponentSpec spec = representable ? probe : null;
        PayStructureSpec probeAfter = before.withComponent(probe);
        PayStructureSpec after = spec != null ? before.withComponent(spec) : before;
        String typed = PayText.cleanName(draft.name());
        String displayName = !typed.isEmpty() ? typed : existing != null ? existing.name() : kind.label();
        return new Prepared(before, draft, existing, kind, selfId, included, methods, effective, candidates, probe,
                spec, probeAfter, after, displayName);
    }

    /**
     * Design D17's normaliser: builds the component as it would be saved, in ONE place. {@code insidePayRate} follows
     * the section (the record does that); limits are dropped in the Pay Rate Breakup and an empty limit becomes the
     * value; the ceiling only stays on Statutory Bonus, "Paid when" only on Other Extra Pay, "starts after" only on
     * Overtime; the base is emptied when the method needs none and is stored in candidate order (R26); an empty
     * payslip name becomes the name. The balance and Cancellation Compensation keep only name, payslip name, ticks
     * and wages (Cancellation: never ticks or wages); anything else sent for them is refused by
     * {@code NOT_APPLICABLE} / {@code NOT_WAGES}, not saved.
     *
     * <p>A value the rules refuse (say, a negative one) is kept, so the after-state shows the problem too.</p>
     */
    private static ComponentSpec normalize(PayStructureSpec before, ComponentDraft draft, ComponentSpec existing,
                                           ComponentKind kind, UUID selfId, boolean included,
                                           List<BaseCandidate> candidates) {
        String name = PayText.cleanName(draft.name());
        String payslip = PayText.cleanName(draft.payslipName());
        if (payslip.isEmpty()) {
            payslip = name;
        }
        boolean active = existing == null || existing.active();
        int displayOrder = existing != null ? existing.displayOrder() : nextDisplayOrder(before, kind.section());
        Set<UUID> ticks = orderedIds(draft.statutoryCategoryIds());
        boolean wages = Boolean.TRUE.equals(draft.countsAsWages());
        if (!kind.hasMethod()) {
            boolean cancellation = kind == ComponentKind.CANCELLATION_COMPENSATION;
            return new ComponentSpec(selfId, kind, name, payslip, active, displayOrder, null, null, included, null,
                    null, !cancellation && wages, cancellation ? Set.of() : ticks, Set.of(), false, null, null);
        }
        CalculationMethod method = draft.calculationMethod();
        BigDecimal value = draft.value();
        boolean breakup = kind.section() == PaySection.PAY_RATE_BREAKUP;
        BigDecimal min = breakup ? null : (draft.companyMin() != null ? draft.companyMin() : value);
        BigDecimal max = breakup ? null : (draft.companyMax() != null ? draft.companyMax() : value);
        Set<UUID> base = method != null && method.needsBase()
                ? candidateOrder(draft.baseComponentIds(), candidates) : Set.of();
        boolean ceiling = kind == ComponentKind.STATUTORY_BONUS && Boolean.TRUE.equals(draft.applyBonusCeiling());
        PayEvent paidWhen = kind == ComponentKind.OTHER_EXTRA_PAY ? draft.paidWhen() : null;
        StartsAfter startsAfter = kind == ComponentKind.OVERTIME_PAY ? startsAfterOf(draft) : null;
        return new ComponentSpec(selfId, kind, name, payslip, active, displayOrder, method, value, included, min, max,
                wages, ticks, base, ceiling, paidWhen, startsAfter);
    }

    /** V1-V11 plus design D11, D17 and D18 for the saved component, every failure, in the mockup's order. */
    private static List<RuleProblem> ownProblems(Prepared p, RulesContext ctx) {
        List<RuleProblem> own = new ArrayList<>();
        ComponentDraft d = p.draft();
        UUID id = p.selfId();
        ComponentKind kind = p.kind();
        PaySection sec = kind.section();
        String nm = p.displayName();

        // V1-V3 and the name lengths
        String typed = PayText.cleanName(d.name());
        if (typed.isEmpty()) {
            own.add(RuleProblem.block(NAME_REQUIRED, id, F_NAME, null, "Name is required."));
        } else {
            if (typed.length() > NAME_MAX_LENGTH) {
                own.add(RuleProblem.block(NAME_TOO_LONG, id, F_NAME, null,
                        "Name can be at most " + NAME_MAX_LENGTH + " characters."));
            }
            String key = PayText.normalizeName(typed);
            Optional<ComponentSpec> clash = p.before().calculationOrder().stream()
                    .filter(c -> !c.componentId().equals(id) && PayText.normalizeName(c.name()).equals(key))
                    .findFirst();
            if (clash.isPresent()) {
                own.add(RuleProblem.block(NAME_TAKEN_HERE, id, F_NAME, clash.get().componentId(),
                        takenHereText(typed)));
            } else {
                historyClash(ctx, id, key).ifPresent(h -> own.add(RuleProblem.block(NAME_TAKEN_OTHER_VERSION, id,
                        F_NAME, h.componentId(), takenElsewhereText(typed, h.versionNo()))));
            }
        }
        if (PayText.cleanName(d.payslipName()).length() > NAME_MAX_LENGTH) {
            own.add(RuleProblem.block(PAYSLIP_NAME_TOO_LONG, id, F_PAYSLIP_NAME, null,
                    "Payslip name can be at most " + NAME_MAX_LENGTH + " characters."));
        }

        // The balance and Cancellation Compensation stop here (rules §4.4), with design D17's refusals.
        if (!kind.hasMethod()) {
            String sent = firstSentMethodField(d);
            if (sent != null) {
                own.add(RuleProblem.block(NOT_APPLICABLE, id, sent, null, nm + " has no method or value."));
            }
            if (kind == ComponentKind.CANCELLATION_COMPENSATION) {
                boolean ticked = !orderedIds(d.statutoryCategoryIds()).isEmpty();
                if (ticked || Boolean.TRUE.equals(d.countsAsWages())) {
                    own.add(RuleProblem.block(NOT_WAGES, id, ticked ? F_TICKS : F_WAGES, null,
                            "Cancellation Compensation is not wages, so it can’t be ticked or count as wages."));
                }
            } else {
                addUnknownCategories(d, id, ctx, own);
            }
            return own;
        }

        // V4-V5
        CalculationMethod method = d.calculationMethod();
        if (method == null) {
            own.add(RuleProblem.block(METHOD_REQUIRED, id, F_METHOD, null, "Pick a method."));
        } else if (!p.methods().contains(method)) {
            own.add(RuleProblem.block(METHOD_NOT_ALLOWED, id, F_METHOD, null, "“" + method.label()
                    + "” is not allowed here."
                    + (p.included() ? " An Included benefit sits inside the pay rate, so it may use % only." : "")));
        }

        // V6 and the value's field limits (D11)
        BigDecimal value = d.value();
        if (value == null || value.signum() < 0) {
            own.add(RuleProblem.block(VALUE_INVALID, id, F_VALUE, null, "Enter a value of 0 or more."));
        } else if (method != null) {
            String problem = valueLimitText(value, method, "Value");
            if (problem != null) {
                own.add(RuleProblem.block(VALUE_OUT_OF_RANGE, id, F_VALUE, null, problem));
            }
        }

        // V7 and the validity of the component's own base items (D18)
        if (method != null && method.needsBase()) {
            if (orderedIds(d.baseComponentIds()).isEmpty()) {
                own.add(RuleProblem.block(BASE_EMPTY, id, F_BASE, null,
                        "Tick at least one component under “Of which components?”."
                                + (kind == ComponentKind.OVERTIME_PAY
                                ? " Without a base, overtime would pay ₹0 an hour." : "")));
            }
            Set<UUID> candidateIds = idsOf(p.candidates());
            for (UUID baseId : p.probe().baseComponentIds()) {
                if (!candidateIds.contains(baseId)) {
                    own.add(ownBaseProblem(p, baseId, nm));
                }
            }
        }

        // D11 company limits, then V8
        if (sec != PaySection.PAY_RATE_BREAKUP) {
            if (isNegative(d.companyMin()) || isNegative(d.companyMax())) {
                own.add(RuleProblem.block(COMPANY_MIN_NEGATIVE, id,
                        isNegative(d.companyMin()) ? F_COMPANY_MIN : F_COMPANY_MAX, null,
                        "Company limits must be 0 or more."));
            }
            if (method != null) {
                String minProblem = limitText(d.companyMin(), method, "Company limits");
                String maxProblem = limitText(d.companyMax(), method, "Company limits");
                if (minProblem != null || maxProblem != null) {
                    own.add(RuleProblem.block(LIMITS_OUT_OF_RANGE, id, minProblem != null ? F_COMPANY_MIN
                            : F_COMPANY_MAX, null, minProblem != null ? minProblem : maxProblem));
                }
            }
            if (value != null) {
                BigDecimal min = d.companyMin() != null ? d.companyMin() : value;
                BigDecimal max = d.companyMax() != null ? d.companyMax() : value;
                if (min.compareTo(value) > 0 || value.compareTo(max) > 0) {
                    own.add(RuleProblem.block(LIMITS_ORDER, id, F_COMPANY_MIN, null,
                            "Company limits must be: lower ≤ default ≤ upper (all in the same unit)."));
                }
            }
        }

        // V9
        if (kind == ComponentKind.OTHER_EXTRA_PAY && (d.paidWhen() == null || !d.paidWhen().pickable())) {
            own.add(RuleProblem.block(PAID_WHEN_INVALID, id, F_PAID_WHEN, null, "Pick when it is paid."));
        }

        // V10 and the "starts after" field limits (D11)
        if (kind == ComponentKind.OVERTIME_PAY) {
            addStartsAfterProblems(d, id, own);
        }

        // D11: unknown categories
        addUnknownCategories(d, id, ctx, own);

        // V11 (absolute: the draft after the save must be 100% or less)
        if (sec != PaySection.EXTRA_PAY) {
            PctUse use = pctUse(p.probeAfter());
            if (use.over()) {
                own.add(RuleProblem.block(PCT_OVER_100, id, F_VALUE, null, "This save would make the inside of the "
                        + "pay rate " + PayText.fmtv(use.used()) + "%, so nothing would be left for the balance. It "
                        + "must be 100% or less: lower a %, or set a benefit to Not included."));
            }
        }
        return own;
    }

    /** Design D18: why one sent base item is not offered, with the matching B-rule (or the inactive) message. */
    private static RuleProblem ownBaseProblem(Prepared p, UUID baseId, String name) {
        PayStructureSpec after = p.probeAfter();
        ComponentSpec self = p.probe();
        Optional<ComponentSpec> found = after.byId(baseId);
        if (found.isEmpty()) {
            return RuleProblem.block(BASE_MISSING, self.componentId(), F_BASE, baseId,
                    name + ": a component in its base no longer exists.");
        }
        ComponentSpec b = found.get();
        boolean isSelf = b.componentId().equals(self.componentId());
        if (!isSelf && !b.active()) {
            return RuleProblem.block(BASE_INACTIVE, self.componentId(), F_BASE, baseId, name + " uses " + b.name()
                    + ", which is inactive. Make " + b.name() + " active first, or untick it.");
        }
        Map<UUID, Integer> pos = positions(after.breakupInOrder().stream()
                .filter(c -> c.active() || c.componentId().equals(self.componentId())).toList());
        Reason reason = whyNotAllowed(self, b, pos);
        if (reason != null) {
            return RuleProblem.block(reason.code(), self.componentId(), F_BASE, baseId,
                    name + " uses " + (isSelf ? name : b.name()) + ", which " + reason.why() + ".");
        }
        // Defensive: by construction every non-candidate has a B-rule reason above.
        return RuleProblem.block(BASE_NOT_OFFERED, self.componentId(), F_BASE, baseId,
                name + " uses " + b.name() + ", which is not offered here.");
    }

    private static void addStartsAfterProblems(ComponentDraft d, UUID id, List<RuleProblem> own) {
        BigDecimal def = d.startsAfterDefault();
        BigDecimal min = d.startsAfterMin();
        BigDecimal max = d.startsAfterMax();
        if (def == null || min == null || max == null) {
            String field = def == null ? F_SA_DEFAULT : min == null ? F_SA_MIN : F_SA_MAX;
            own.add(RuleProblem.block(STARTS_AFTER_REQUIRED, id, field, null,
                    "Enter the “Starts after” hours: default, lower and upper."));
            return;
        }
        String notWhole = !wholeHours(def) ? F_SA_DEFAULT : !wholeHours(min) ? F_SA_MIN : !wholeHours(max) ? F_SA_MAX
                : null;
        if (notWhole != null) {
            own.add(RuleProblem.block(STARTS_AFTER_NOT_WHOLE, id, notWhole, null,
                    "“Starts after” hours must be whole hours from 0 to 24."));
        }
        if (min.compareTo(def) > 0 || def.compareTo(max) > 0) {
            own.add(RuleProblem.block(STARTS_AFTER_ORDER, id, F_SA_DEFAULT, null,
                    "“Starts after” hours must be: lower ≤ default ≤ upper."));
        }
    }

    private static void addUnknownCategories(ComponentDraft d, UUID id, RulesContext ctx, List<RuleProblem> own) {
        for (UUID tick : orderedIds(d.statutoryCategoryIds())) {
            if (!ctx.knowsCategory(tick)) {
                own.add(RuleProblem.block(CATEGORY_UNKNOWN, id, F_TICKS, tick, "Unknown statutory category."));
            }
        }
    }

    /** The first method-like property sent for the balance / Cancellation (design D17: non-null, non-empty). */
    private static String firstSentMethodField(ComponentDraft d) {
        if (d.calculationMethod() != null) {
            return F_METHOD;
        }
        if (d.value() != null) {
            return F_VALUE;
        }
        if (d.companyMin() != null) {
            return F_COMPANY_MIN;
        }
        if (d.companyMax() != null) {
            return F_COMPANY_MAX;
        }
        if (!orderedIds(d.baseComponentIds()).isEmpty()) {
            return F_BASE;
        }
        return null;
    }

    // =================================================================================================================
    // Internals: per-component checks of check()
    // =================================================================================================================

    private static void checkNames(ComponentSpec c, RulesContext ctx, Map<String, ComponentSpec> firstWithName,
                                   List<RuleProblem> out) {
        String clean = PayText.cleanName(c.name());
        if (clean.isEmpty()) {
            out.add(RuleProblem.block(NAME_REQUIRED, c.componentId(), F_NAME, null,
                    c.kind().label() + ": name is required."));
        } else {
            if (clean.length() > NAME_MAX_LENGTH) {
                out.add(RuleProblem.block(NAME_TOO_LONG, c.componentId(), F_NAME, null,
                        c.name() + ": name can be at most " + NAME_MAX_LENGTH + " characters."));
            }
            String key = PayText.normalizeName(c.name());
            ComponentSpec first = firstWithName.putIfAbsent(key, c);
            if (first != null) {
                out.add(RuleProblem.block(NAME_TAKEN_HERE, c.componentId(), F_NAME, first.componentId(),
                        takenHereText(clean)));
            } else {
                historyClash(ctx, c.componentId(), key).ifPresent(h -> out.add(RuleProblem.block(
                        NAME_TAKEN_OTHER_VERSION, c.componentId(), F_NAME, h.componentId(),
                        takenElsewhereText(clean, h.versionNo()))));
            }
        }
        if (PayText.cleanName(c.payslipName()).length() > NAME_MAX_LENGTH) {
            out.add(RuleProblem.block(PAYSLIP_NAME_TOO_LONG, c.componentId(), F_PAYSLIP_NAME, null,
                    c.name() + ": payslip name can be at most " + NAME_MAX_LENGTH + " characters."));
        }
    }

    private static void checkFields(ComponentSpec c, RulesContext ctx, List<RuleProblem> out) {
        UUID id = c.componentId();
        String name = c.name();
        if (c.kind().hasMethod()) {
            BigDecimal value = c.value();
            if (value == null || value.signum() < 0) {
                out.add(RuleProblem.block(VALUE_INVALID, id, F_VALUE, null, name + ": enter a value of 0 or more."));
            } else if (c.method() != null) {
                String problem = valueLimitText(value, c.method(), "value");
                if (problem != null) {
                    out.add(RuleProblem.block(VALUE_OUT_OF_RANGE, id, F_VALUE, null, name + ": " + problem));
                }
            }
            if (isNegative(c.companyMin()) || isNegative(c.companyMax())) {
                out.add(RuleProblem.block(COMPANY_MIN_NEGATIVE, id,
                        isNegative(c.companyMin()) ? F_COMPANY_MIN : F_COMPANY_MAX, null,
                        name + ": company limits must be 0 or more."));
            }
            if (c.method() != null) {
                String minProblem = limitText(c.companyMin(), c.method(), "company limits");
                String maxProblem = limitText(c.companyMax(), c.method(), "company limits");
                if (minProblem != null || maxProblem != null) {
                    out.add(RuleProblem.block(LIMITS_OUT_OF_RANGE, id, minProblem != null ? F_COMPANY_MIN
                            : F_COMPANY_MAX, null, name + ": " + (minProblem != null ? minProblem : maxProblem)));
                }
            }
            if (c.active() && c.companyMin() != null && c.companyMax() != null && value != null
                    && (c.companyMin().compareTo(value) > 0 || value.compareTo(c.companyMax()) > 0)) {
                out.add(RuleProblem.block(LIMITS_ORDER, id, F_COMPANY_MIN, null,
                        "Default outside the company limits: " + name));
            }
        } else {
            if (c.method() != null || c.value() != null || c.companyMin() != null || c.companyMax() != null
                    || !c.baseComponentIds().isEmpty()) {
                out.add(RuleProblem.block(NOT_APPLICABLE, id, null, null, name + " has no method or value."));
            }
            if (c.kind() == ComponentKind.CANCELLATION_COMPENSATION
                    && (!c.statutoryCategoryIds().isEmpty() || c.countsAsWages())) {
                out.add(RuleProblem.block(NOT_WAGES, id, c.statutoryCategoryIds().isEmpty() ? F_WAGES : F_TICKS, null,
                        "Cancellation Compensation is not wages, so it can’t be ticked or count as wages."));
            }
        }
        if (c.kind() == ComponentKind.OTHER_EXTRA_PAY && (c.paidWhen() == null || !c.paidWhen().pickable())) {
            out.add(RuleProblem.block(PAID_WHEN_INVALID, id, F_PAID_WHEN, null, name + ": pick when it is paid."));
        }
        if (c.applyBonusCeiling() && c.kind() != ComponentKind.STATUTORY_BONUS) {
            out.add(RuleProblem.block(CEILING_NOT_BONUS, id, F_CEILING, null,
                    name + ": only Statutory Bonus can apply the government ceiling."));
        }
        if (c.kind() == ComponentKind.OVERTIME_PAY) {
            StartsAfter sa = c.startsAfter();
            if (sa == null) {
                out.add(RuleProblem.block(STARTS_AFTER_REQUIRED, id, F_SA_DEFAULT, null,
                        name + ": enter the “Starts after” hours: default, lower and upper."));
            } else {
                if (!inHourRange(sa.defaultHours()) || !inHourRange(sa.minHours()) || !inHourRange(sa.maxHours())) {
                    out.add(RuleProblem.block(STARTS_AFTER_NOT_WHOLE, id, F_SA_DEFAULT, null,
                            name + ": “Starts after” hours must be whole hours from 0 to 24."));
                }
                if (sa.minHours() > sa.defaultHours() || sa.defaultHours() > sa.maxHours()) {
                    out.add(RuleProblem.block(STARTS_AFTER_ORDER, id, F_SA_DEFAULT, null,
                            name + ": “Starts after” hours must be: lower ≤ default ≤ upper."));
                }
            }
        }
        for (UUID tick : c.statutoryCategoryIds()) {
            if (!ctx.knowsCategory(tick)) {
                out.add(RuleProblem.block(CATEGORY_UNKNOWN, id, F_TICKS, tick, name + ": unknown statutory category."));
            }
        }
    }

    // =================================================================================================================
    // Small helpers
    // =================================================================================================================

    /** A B-rule reason: its code and the words after {@code which}. */
    private record Reason(String code, String why) {
    }

    /**
     * The B4-B10 reason why component {@code c} may not use base item {@code b} (rules §3.3), or {@code null} when it
     * may. {@code pos} gives the calculation positions of the Breakup rows that count.
     */
    private static Reason whyNotAllowed(ComponentSpec c, ComponentSpec b, Map<UUID, Integer> pos) {
        if (b.kind() == ComponentKind.CANCELLATION_COMPENSATION) {
            return new Reason(BASE_NOT_WAGES, "is not wages");
        }
        switch (c.section()) {
            case PAY_RATE_BREAKUP -> {
                if (b.section() != PaySection.PAY_RATE_BREAKUP) {
                    return new Reason(BASE_NOT_BREAKUP, "is not in the Pay Rate Breakup");
                }
                if (isBalance(b)) {
                    return new Reason(BASE_IS_BALANCE, "is the balance, so it is worked out last");
                }
                Integer pb = pos.get(b.componentId());
                Integer pc = pos.get(c.componentId());
                if (pb == null || pc == null || pb >= pc) {
                    return new Reason(BASE_LATER, "is worked out after it");
                }
            }
            case BENEFITS -> {
                if (b.section() == PaySection.BENEFITS) {
                    return new Reason(BASE_OTHER_BENEFIT, "is another benefit");
                }
                if (c.included() && isBalance(b)) {
                    return new Reason(BASE_IS_BALANCE, "is the balance: an Included benefit sits inside the rate, so "
                            + "it can’t use the balance (that would go round in a circle)");
                }
            }
            case EXTRA_PAY -> {
                if (b.section() != PaySection.PAY_RATE_BREAKUP) {
                    return new Reason(BASE_NOT_BREAKUP, "is not in the Pay Rate Breakup");
                }
            }
        }
        return null;
    }

    /**
     * Every BLOCK or WARN of {@code checkAfter} that a change adds, in {@code checkAfter}'s order (design D6, D23,
     * D24). {@code checkBefore} / {@code checkAfter} are {@link #check} of {@code before} / {@code after}.
     *
     * <p>A problem is new when its key (code, component, detail) was not in {@code checkBefore}, so a rename, which
     * only changes texts, adds nothing. GAP is the one exception: its key names only the allowance, whatever bases it
     * misses, so a GAP warning is new when its allowance now misses a base it did not miss before, compared by
     * component id ({@link #gapMissIds}). A change that leaves an allowance out of one more base lowers that pay
     * too, so it is reported even when the allowance already had a gap (design D24, cross-check C19); a gap that only
     * got shorter, or whose names changed, is not.</p>
     */
    private static List<RuleProblem> added(PayStructureSpec before, PayStructureSpec after,
                                           List<RuleProblem> checkBefore, List<RuleProblem> checkAfter) {
        Set<RuleProblem.Key> beforeKeys = keys(checkBefore);
        Map<UUID, Set<UUID>> missedBefore = gapMissIds(before);
        Map<UUID, Set<UUID>> missedAfter = gapMissIds(after);
        Set<RuleProblem.Key> seen = new HashSet<>();
        return checkAfter.stream()
                .filter(p -> GAP.equals(p.code())
                        ? !missedBefore.getOrDefault(p.componentId(), Set.of())
                                .containsAll(missedAfter.getOrDefault(p.componentId(), Set.of()))
                        : !beforeKeys.contains(p.key()))
                .filter(p -> seen.add(p.key()))
                .toList();
    }

    /**
     * The gaps of a version (rules §3.6): for each Active allowance that has one, the Active base lists that hold the
     * Active balance but not that allowance, in base-list order (Breakup → Benefits → Extra Pay, display order inside
     * each). Empty when the balance is missing or inactive. {@link #gapMisses} names them; {@link #gapMissIds} gives
     * their ids.
     */
    private static Map<UUID, List<ComponentSpec>> gapLists(PayStructureSpec spec) {
        Map<UUID, List<ComponentSpec>> out = new LinkedHashMap<>();
        Optional<ComponentSpec> balance = spec.breakupInOrder().stream().filter(PayStructureRules::isBalance)
                .findFirst();
        if (balance.isEmpty() || !balance.get().active()) {
            return out;
        }
        UUID balanceId = balance.get().componentId();
        List<ComponentSpec> lists = spec.calculationOrder().stream()
                .filter(c -> c.active() && c.method() != null && c.method().needsBase()
                        && c.baseComponentIds().contains(balanceId))
                .toList();
        for (ComponentSpec a : spec.breakupInOrder()) {
            if (!a.active() || a.kind() != ComponentKind.ALLOWANCE) {
                continue;
            }
            List<ComponentSpec> miss = lists.stream()
                    .filter(l -> !l.componentId().equals(a.componentId())
                            && !l.baseComponentIds().contains(a.componentId()))
                    .toList();
            if (!miss.isEmpty()) {
                out.put(a.componentId(), miss);
            }
        }
        return out;
    }

    /** The gaps of a version by id: Active allowance id → the ids of the base lists it misses ({@link #gapLists}). */
    private static Map<UUID, Set<UUID>> gapMissIds(PayStructureSpec spec) {
        Map<UUID, Set<UUID>> out = new HashMap<>();
        gapLists(spec).forEach((allowanceId, lists) ->
                out.put(allowanceId, new HashSet<>(lists.stream().map(ComponentSpec::componentId).toList())));
        return out;
    }

    private static Set<RuleProblem.Key> keys(List<RuleProblem> problems) {
        Set<RuleProblem.Key> keys = new HashSet<>();
        problems.forEach(p -> keys.add(p.key()));
        return keys;
    }

    /** The built-in kinds of this structure that are missing; Basic Pay and the balance also count when inactive. */
    private static List<ComponentKind> missingBuiltIns(PayStructureSpec spec) {
        List<ComponentKind> missing = new ArrayList<>();
        for (ComponentKind kind : builtInKinds()) {
            if (!kind.availableFor(spec.type())) {
                continue;
            }
            List<ComponentSpec> rows = spec.components().stream().filter(c -> c.kind() == kind).toList();
            boolean mustBeActive = kind == ComponentKind.BASIC_PAY || kind == ComponentKind.BALANCE_OF_PAY_RATE;
            if (rows.isEmpty() || (mustBeActive && rows.stream().noneMatch(ComponentSpec::active))) {
                missing.add(kind);
            }
        }
        return missing;
    }

    /** The built-in kinds in their "appears only once" order (rules §1.4). */
    private static List<ComponentKind> builtInKinds() {
        return Arrays.stream(ComponentKind.values()).filter(ComponentKind::builtIn)
                .sorted(Comparator.comparingInt(ComponentKind::builtInOrder)).toList();
    }

    private static Optional<HistoricName> historyClash(RulesContext ctx, UUID selfId, String normalizedName) {
        return ctx.nameHistory().stream()
                .filter(h -> !h.componentId().equals(selfId) && h.normalizedName().equals(normalizedName))
                .min(Comparator.comparingInt(HistoricName::versionNo));
    }

    private static String takenHereText(String name) {
        return "“" + name + "” already exists in this Pay Structure (names ignore capital letters and spaces).";
    }

    private static String takenElsewhereText(String name, int versionNo) {
        return "“" + name + "” was the name of another component in v" + versionNo + ". A name belongs to one "
                + "component for good, so reports never mix two components. Pick another name.";
    }

    private static String pctOverText(BigDecimal used) {
        return "Inside the pay rate uses " + PayText.fmtv(used) + "% (each Included benefit counted at its upper "
                + "limit). It must be 100% or less: lower a %, or set a benefit to Not included.";
    }

    /** {@code Value must be between 0 and 100 for “% of Pay Rate”.} or the 4-decimals text; {@code null} when fine. */
    private static String valueLimitText(BigDecimal value, CalculationMethod method, String subject) {
        BigDecimal max = valueMax(method);
        if (value.compareTo(max) > 0) {
            return subject + " must be between 0 and " + PayText.num(max, 0) + " for “" + method.label() + "”.";
        }
        if (value.stripTrailingZeros().scale() > VALUE_MAX_DECIMALS) {
            return subject + " can have at most " + VALUE_MAX_DECIMALS + " decimals.";
        }
        return null;
    }

    /** The bound / scale problem of one company limit (negative limits are their own rule); {@code null} when fine. */
    private static String limitText(BigDecimal limit, CalculationMethod method, String subject) {
        if (limit == null || limit.signum() < 0) {
            return null;
        }
        return valueLimitText(limit, method, subject);
    }

    private static ActivationItem legalLimitMissing(String label, String date, ComponentSpec component) {
        return ActivationItem.block(LEGAL_LIMIT_MISSING,
                "The legal limit “" + label + "” has no value on " + date + ".", List.of(component.componentId()));
    }

    private static boolean isBalance(ComponentSpec c) {
        return c.kind() == ComponentKind.BALANCE_OF_PAY_RATE;
    }

    private static boolean isNegative(BigDecimal value) {
        return value != null && value.signum() < 0;
    }

    private static boolean wholeHours(BigDecimal hours) {
        return hours.stripTrailingZeros().scale() <= 0
                && hours.compareTo(BigDecimal.valueOf(STARTS_AFTER_MIN_HOURS)) >= 0
                && hours.compareTo(BigDecimal.valueOf(STARTS_AFTER_MAX_HOURS)) <= 0;
    }

    private static boolean inHourRange(int hours) {
        return hours >= STARTS_AFTER_MIN_HOURS && hours <= STARTS_AFTER_MAX_HOURS;
    }

    /** The "starts after" hours when all three are whole hours from 0 to 24, else {@code null}. */
    private static StartsAfter startsAfterOf(ComponentDraft d) {
        BigDecimal def = d.startsAfterDefault();
        BigDecimal min = d.startsAfterMin();
        BigDecimal max = d.startsAfterMax();
        if (def == null || min == null || max == null || !wholeHours(def) || !wholeHours(min) || !wholeHours(max)) {
            return null;
        }
        return new StartsAfter(def.intValueExact(), min.intValueExact(), max.intValueExact());
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    /** An Included benefit's weight in the 100% check: its upper limit, else its value, else 0. */
    private static BigDecimal top(ComponentSpec benefit) {
        return benefit.companyMax() != null ? benefit.companyMax() : orZero(benefit.value());
    }

    private static Map<UUID, Integer> positions(List<ComponentSpec> rows) {
        Map<UUID, Integer> pos = new HashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            pos.put(rows.get(i).componentId(), i);
        }
        return pos;
    }

    private static int indexOf(List<ComponentSpec> rows, UUID componentId) {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).componentId().equals(componentId)) {
                return i;
            }
        }
        return -1;
    }

    private static BaseCandidate toCandidate(ComponentSpec c, PaySection forSection) {
        boolean extraPay = c.section() == PaySection.EXTRA_PAY;
        String label = extraPay && forSection != PaySection.EXTRA_PAY ? c.name() + " (Extra Pay)" : c.name();
        return new BaseCandidate(c.componentId(), c.name(), extraPay, label);
    }

    private static BaseCandidate droppedItem(PayStructureSpec spec, UUID baseId, PaySection forSection) {
        return spec.byId(baseId).map(c -> toCandidate(c, forSection))
                .orElseGet(() -> new BaseCandidate(baseId, PayStructureTexts.MISSING_COMPONENT, false,
                        PayStructureTexts.MISSING_COMPONENT));
    }

    private static Set<UUID> idsOf(List<BaseCandidate> candidates) {
        Set<UUID> ids = new HashSet<>();
        candidates.forEach(c -> ids.add(c.componentId()));
        return ids;
    }

    /** The ids as an ordered set: duplicates and {@code null}s dropped, first occurrence kept. */
    private static Set<UUID> orderedIds(List<UUID> ids) {
        Set<UUID> out = new LinkedHashSet<>();
        if (ids != null) {
            ids.stream().filter(Objects::nonNull).forEach(out::add);
        }
        return out;
    }

    /** The sent base in candidate order (R26), then any non-candidate in the order sent (they are refused). */
    private static Set<UUID> candidateOrder(List<UUID> sent, List<BaseCandidate> candidates) {
        Set<UUID> wanted = orderedIds(sent);
        Set<UUID> out = new LinkedHashSet<>();
        candidates.stream().map(BaseCandidate::componentId).filter(wanted::contains).forEach(out::add);
        out.addAll(wanted);
        return out;
    }

    private static int nextDisplayOrder(PayStructureSpec spec, PaySection section) {
        return spec.components().stream().filter(c -> c.section() == section)
                .mapToInt(ComponentSpec::displayOrder).max().orElse(0) + 1;
    }

    private static ComponentSpec require(PayStructureSpec spec, UUID componentId) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(componentId, "componentId");
        return spec.byId(componentId).orElseThrow(
                () -> new IllegalArgumentException("Component " + componentId + " is not in this version"));
    }

    private static List<RuleProblem> withCode(List<RuleProblem> problems, String code) {
        return problems.stream().filter(p -> code.equals(p.code())).toList();
    }

    private static Optional<ComponentSpec> firstActive(List<ComponentSpec> active, ComponentKind kind) {
        return active.stream().filter(c -> c.kind() == kind).findFirst();
    }

    private static List<UUID> idsOfKind(PayStructureSpec spec, ComponentKind kind) {
        return spec.calculationOrder().stream().filter(c -> c.kind() == kind).map(ComponentSpec::componentId).toList();
    }

    private static List<String> namesOf(PayStructureSpec spec, List<UUID> ids) {
        return ids.stream().map(id -> spec.byId(id).map(ComponentSpec::name)
                .orElse(PayStructureTexts.MISSING_COMPONENT)).toList();
    }
}
