package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.engine.PayUnits;
import in.anytimework.atwbackend.payroll.engine.PayUnits.Unit;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * The Pay Structure screen's words (design §6.3), copied character for character from the approved mockup: the
 * built-in rules, the "Company can choose" column, the 100% bar, the twin hint, the gap notes, the statutory words,
 * the fixed-values note and the Try-it company-choice labels.
 *
 * <p>Why the server builds these texts instead of the browser: the frontend only shows what it gets, so a rule's
 * wording lives in one place, numbers are formatted once (through {@link PayText} / {@link PayUnits}, never
 * {@code String.format}), and settings such as the Bonus base ceiling are read from the dated setting instead of
 * being typed into a sentence (design D22).</p>
 *
 * <p>Pure: no Spring, no database, no clock.</p>
 */
public final class PayStructureTexts {

    // ---- labels of the dated settings (plan §4.4), used in "(not set)" / "has no value" texts
    /** Label of the Bonus legal minimum (%), compared with the Bonus lower limit at Activate. */
    public static final String BONUS_LEGAL_MINIMUM = "Bonus legal minimum";
    /** Label of the Bonus base ceiling (₹), used in the Bonus rule text and the ceiling tick label. */
    public static final String BONUS_BASE_CEILING = "Bonus base ceiling";
    /** Label of the Overtime legal minimum multiplier (×), compared with the Overtime lower limit at Activate. */
    public static final String OVERTIME_LEGAL_MINIMUM_MULTIPLIER = "Overtime legal minimum multiplier";
    /** Label of the Salary EL floor (days a month), compared with a Salary Days-of-Pay EL at Activate. */
    public static final String EL_FLOOR_SALARY = "EL floor (Salary)";
    /** Label of the normal working-day hours setting the engine sample needs. */
    public static final String NORMAL_WORKING_DAY_HOURS = "Normal working-day hours";
    /** Label of the GST setting the engine needs. */
    public static final String GST = "GST";

    /** What a text prints where a setting has no value on the date (design D3). */
    public static final String NOT_SET = "(not set)";
    /** What a dangling base id prints as (mockup {@code nameOf}). */
    public static final String MISSING_COMPONENT = "(missing component)";

    /** U+26A0 U+FE0F, the warning sign the mockup puts in the gap notes. */
    private static final String WARNING_SIGN = "⚠️";
    /** U+26D4, the "no entry" sign in front of an over-100% bar. */
    private static final String NO_ENTRY = "⛔";
    /** U+2013 EN DASH with spaces: a range of company limits, e.g. {@code 1× – 3×}. */
    private static final String RANGE = " – ";

    private PayStructureTexts() {
    }

    // =================================================================================================================
    // Built-in rules (rules §1.7, §1.8) and the ceiling tick (rules §4.2)
    // =================================================================================================================

    /**
     * The long rule of a kind (rules §1.7): the dialog's rule line and the Built-in badge's tooltip. The Bonus rule
     * reads the Bonus base ceiling setting instead of the mockup's typed-in {@code ₹7,000} (design D22).
     *
     * @param bonusBaseCeiling the dated "Bonus base ceiling"; {@code null} prints {@code (not set)}
     */
    public static String rule(ComponentKind kind, BigDecimal bonusBaseCeiling) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case BASIC_PAY -> "Never below the minimum-wage floor. On a low-earning day it shrinks so that Basic + the "
                    + "Included benefits on it fit (§2.2). % of Pay Rate only. It is always needed, so it can’t be "
                    + "made inactive.";
            case BALANCE_OF_PAY_RATE -> "Takes whatever is left of the pay rate after Basic, the allowances and the "
                    + "Included benefits, so the parts always add up to the rate. It has no method and no value. It is "
                    + "always last and always active. You can rename it (it starts as “Conveyance Allowance”).";
            case ALLOWANCE -> "A plain allowance, % only. It is limited to what is left, in display order (use ↑ ↓ to "
                    + "reorder).";
            case STATUTORY_BONUS -> "The company value can never go below the legal minimum (a dated setting). Tick "
                    + "“Apply the government ceiling” to cap the base at max(" + ceilingAmount(bonusBaseCeiling)
                    + ", minimum wage × days in month) (§3.6; the ₹ amount is in Payroll Settings → Legal limits). It "
                    + "is always paid, so it can’t be made inactive.";
            case EARNED_LEAVE -> "Can’t go below the EL floor (a dated setting). A salary EL leave day is paid from "
                    + "the EL fund. It is always paid, so it can’t be made inactive.";
            case OTHER_BENEFIT -> "A plain benefit. Included: % only. Not included: %, Days of Pay, or a Flat Amount "
                    + "in the pay rate’s own unit (Salary per month, Daily per day, Hourly per hour, Piece Rate per "
                    + "piece).";
            case OVERTIME_PAY -> "Paid per approved overtime hour (approval: Auto by default, the company may switch "
                    + "to Manual). The admin sets the base (tick boxes); the company picks the multiplier and the "
                    + "“starts after” hours; below the legal minimum multiplier it sees a warning (§2.5).";
            case NIGHT_ALLOWANCE -> "Paid per night shift: a shift that touches the night window (a setting).";
            case WEEK_OFF_WORK_PAY -> "Paid per week-off day worked, on top of that day’s pay. Only when the vacancy "
                    + "has week-off days (Salary: always; Daily, Hourly, Piece Rate: only if the vacancy sets them, "
                    + "§6.4).";
            case FESTIVAL_PAY -> "Paid per festival day worked. The multiplier comes from the company’s festival, "
                    + "inside your limits. Salary: 2 days in total, never 3 (§7.7).";
            case CANCELLATION_COMPENSATION -> "Not wages: no deductions, no statutory, never in a base. Its notice "
                    + "windows and the Piece Rate one-day wage live in Payroll Settings → Cancellation and follow the "
                    + "date. It reaches workers only after the company pays (§6.6).";
            case OTHER_EXTRA_PAY -> "A plain extra pay, always on top. Pick the event under “Paid when”: the unit "
                    + "comes with the event.";
        };
    }

    /**
     * The one-line note under a built-in's row (rules §1.8); {@code null} for a plain kind, which has none.
     */
    public static String ruleShort(ComponentKind kind) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case BASIC_PAY -> "Never below minimum wage; shrinks on a low-earning day; always active.";
            case BALANCE_OF_PAY_RATE -> "Takes whatever is left; always last and active; no method.";
            case STATUTORY_BONUS -> "Company value never below the legal minimum; optional government ceiling.";
            case EARNED_LEAVE -> "Never below the EL floor; salary EL days are paid from the EL fund.";
            case OVERTIME_PAY -> "Per approved overtime hour; below the legal minimum multiplier the company sees a "
                    + "warning.";
            case NIGHT_ALLOWANCE -> "Per night shift (touches the night window).";
            case WEEK_OFF_WORK_PAY -> "Per week-off day worked, on top of the day’s pay.";
            case FESTIVAL_PAY -> "Per festival day worked; salary gets 2 days in total, never 3.";
            case CANCELLATION_COMPENSATION -> "Not wages; its numbers come from Payroll Settings → Cancellation.";
            case ALLOWANCE, OTHER_BENEFIT, OTHER_EXTRA_PAY -> null;
        };
    }

    /**
     * The Statutory Bonus dialog's ceiling tick label (rules §4.2), built from the dated "Bonus base ceiling".
     *
     * @param bonusBaseCeiling {@code null} prints {@code (not set)}
     */
    public static String ceilingLabel(BigDecimal bonusBaseCeiling) {
        return "Apply the government ceiling to the base (the base is capped at max("
                + ceilingAmount(bonusBaseCeiling) + ", minimum wage × days in month), §3.6. The ₹ amount is in "
                + "Payroll Settings → Legal limits.)";
    }

    /**
     * The disabled status button's title for kinds that can never be inactive (rules §7.7), or {@code null} for the
     * kinds that can be.
     */
    public static String cannotBeInactiveTitle(ComponentKind kind) {
        return switch (kind) {
            case BASIC_PAY -> "Basic Pay is always needed";
            case BALANCE_OF_PAY_RATE -> "The balance is always needed, so the parts add up to the rate";
            case STATUTORY_BONUS -> "Bonus is always paid";
            case EARNED_LEAVE -> "Earned Leave is always paid";
            case CANCELLATION_COMPENSATION -> "Cancellation Compensation is always charged";
            default -> null;
        };
    }

    // =================================================================================================================
    // "Company can choose" (rules §8.3), the fixed-values note and the Try-it company choices (rules §10)
    // =================================================================================================================

    /**
     * The "Company can choose" column of a Benefits or Extra Pay row (rules §8.3), as one plain line whose parts are
     * joined with {@code  · } (the mockup shows the parts on separate lines or as a badge). Seeds give, e.g.,
     * {@code 1× – 3× · default 2× · starts after 0–4 h (default 1)} for Overtime and
     * {@code ₹0 · fixed · hidden · per night shift} for Night Allowance.
     */
    public static String limitsText(ComponentSpec component, PayStructureType type) {
        Objects.requireNonNull(component, "component");
        if (component.kind() == ComponentKind.CANCELLATION_COMPENSATION) {
            return "From Payroll Settings → Cancellation";
        }
        BigDecimal min = component.companyMin();
        BigDecimal max = component.companyMax();
        if (min == null || max == null) {
            return "—";
        }
        Unit unit = PayUnits.unitOf(component.method());
        String per = unit == Unit.RUPEES ? "per " + PayUnits.perText(component, type) : null;
        List<String> parts = new ArrayList<>();
        if (component.kind() == ComponentKind.FESTIVAL_PAY) {
            parts.add(PayUnits.fmtu(min, unit) + RANGE + PayUnits.fmtu(max, unit));
            parts.add("set per festival by the company");
            return PayText.join(parts, PayText.DOT);
        }
        if (min.compareTo(max) == 0) {
            parts.add(PayUnits.fmtu(min, unit));
            parts.add("fixed · hidden");
            if (per != null) {
                parts.add(per);
            }
            return PayText.join(parts, PayText.DOT);
        }
        parts.add(PayUnits.fmtu(min, unit) + RANGE + PayUnits.fmtu(max, unit));
        parts.add("default " + PayUnits.fmtu(component.value(), unit));
        if (per != null) {
            parts.add(per);
        }
        StartsAfter startsAfter = component.startsAfter();
        if (component.kind() == ComponentKind.OVERTIME_PAY && startsAfter != null) {
            parts.add("starts after " + startsAfter.minHours() + "–" + startsAfter.maxHours() + " h (default "
                    + startsAfter.defaultHours() + ")");
        }
        return PayText.join(parts, PayText.DOT);
    }

    /**
     * The note under the sections (renderPS 882-883): every Active Benefit and Extra Pay item whose lower limit equals
     * its upper limit is hidden from companies and used silently. {@code null} when there is none. The seeds give
     * {@code … used silently: Bonus 8.33% · Earned Leave 5% · Night Allowance ₹0 · Week-off Work Pay 1×} on Daily,
     * Hourly and Piece Rate.
     */
    public static String fixedValuesNote(PayStructureSpec spec) {
        Objects.requireNonNull(spec, "spec");
        List<String> fixed = new ArrayList<>();
        List<ComponentSpec> rows = new ArrayList<>(spec.section(PaySection.BENEFITS));
        rows.addAll(spec.section(PaySection.EXTRA_PAY));
        for (ComponentSpec c : rows) {
            if (c.active() && c.companyMin() != null && c.companyMax() != null
                    && c.companyMin().compareTo(c.companyMax()) == 0) {
                fixed.add(c.name() + " " + PayUnits.fmtu(c.value(), PayUnits.unitOf(c.method())));
            }
        }
        if (fixed.isEmpty()) {
            return null;
        }
        return "Fixed values (lower = upper), so hidden from companies and used silently: "
                + PayText.join(fixed, PayText.DOT);
    }

    /**
     * The Try-it label of one company choice (rules §10): {@code {name} ({min} – {max}[ per {unit}])}, e.g.
     * {@code Overtime Pay (1× – 3×)} or {@code Site Allowance (₹0 – ₹100 per shift)}.
     */
    public static String companyChoiceLabel(ComponentSpec component, PayStructureType type) {
        Objects.requireNonNull(component, "component");
        Unit unit = PayUnits.unitOf(component.method());
        return component.name() + " (" + PayUnits.fmtu(component.companyMin(), unit) + RANGE
                + PayUnits.fmtu(component.companyMax(), unit)
                + (unit == Unit.RUPEES ? " per " + PayUnits.perText(component, type) : "") + ")";
    }

    // =================================================================================================================
    // The 100% bar (rules §3.4)
    // =================================================================================================================

    /**
     * The bar line: {@code Used {used}% · balance gets {max(0, balance)}% ({balance name})}; over 100% it starts with
     * {@code ⛔ } and ends with {@code  · over 100%: Save and Activate are blocked}.
     */
    public static String barText(BigDecimal used, BigDecimal balance, String balanceName) {
        boolean over = used.compareTo(new BigDecimal("100")) > 0;
        return (over ? NO_ENTRY + " " : "") + "Used " + PayText.fmtv(used) + "% · balance gets "
                + PayText.fmtv(balance.max(BigDecimal.ZERO)) + "% (" + balanceName + ")"
                + (over ? " · over 100%: Save and Activate are blocked" : "");
    }

    /**
     * The section bar's second line: each row's own % plus the share of the Included benefits on it, then
     * {@code . Included benefits count at their upper limit.}
     */
    public static String rowsText(List<PctUse.Row> rows) {
        List<String> parts = new ArrayList<>();
        for (PctUse.Row row : rows) {
            parts.add(row.name() + " " + PayText.fmtv(row.pct()) + "%"
                    + (row.load().signum() != 0
                    ? " + " + PayText.fmtv(row.insideShare()) + "% for the Included benefits on it" : ""));
        }
        return PayText.join(parts, PayText.DOT) + ". Included benefits count at their upper limit.";
    }

    // =================================================================================================================
    // Hints and notes around a save (rules §3.6, §4.3, §4.4)
    // =================================================================================================================

    /** The example in the twin hint for an event (rules §1.6 {@code TWIN_EXAMPLE}). */
    public static String twinExample(PayEvent event) {
        if (event == null) {
            return "a meal amount";
        }
        return switch (event) {
            case NIGHT_SHIFT -> "a night meal of ₹30";
            case WEEK_OFF_WORKED -> "a ₹50 travel amount for coming in on a week-off";
            case FESTIVAL_WORKED -> "a ₹100 festival sweets amount";
            default -> "a meal amount";
        };
    }

    /**
     * The twin hint (rules §4.3): an Other Extra Pay on the same event as an active built-in, so nobody pays the same
     * thing twice by mistake. E.g. {@code Night Allowance already pays on “night shift”. Use this item only for a
     * second, separate amount, for example a night meal of ₹30.}
     */
    public static String twinHint(String twinName, PayEvent event) {
        return twinName + " already pays on “" + event.label().toLowerCase(Locale.ROOT)
                + "”. Use this item only for a second, separate amount, for example " + twinExample(event) + ".";
    }

    /** The gap warning (rules §3.6) as the rule checker and Activate list it. */
    public static String gapWarning(String allowanceName, List<String> miss, String balanceName) {
        return allowanceName + " is not in the base of " + PayText.join(miss, PayText.COMMA) + ", but " + balanceName
                + " is. " + allowanceName + " takes its share from " + balanceName
                + ", so that pay goes down. Tick " + allowanceName + " there if it should count.";
    }

    /** The gap note under an Active allowance's row (rules §3.6, sectionCard 909-911). */
    public static String gapRowNote(List<String> miss) {
        return WARNING_SIGN + " Not in the base of " + PayText.join(miss, PayText.COMMA)
                + ", so that pay goes down. Tick it there if it should count.";
    }

    /** The gap sentence appended to an allowance's save toast (rules §3.6, mockup L1824-1826), with its space. */
    public static String gapToastSuffix(List<String> miss) {
        return " " + WARNING_SIGN + " It is not in the base of " + PayText.join(miss, PayText.COMMA)
                + ", so that pay goes down (it takes its share from the balance). Tick it there if it should count.";
    }

    /**
     * The toast after a component save (rules §4.4): {@code Added {name} in the draft.} or
     * {@code Saved changes to {name} in the draft.}, plus the gap sentence when the saved allowance has a gap.
     *
     * @param gapMiss the bases the saved allowance is missing from, or {@code null} / empty for none
     */
    public static String saveMessage(boolean added, String name, List<String> gapMiss) {
        return (added ? "Added " : "Saved changes to ") + name + " in the draft."
                + (gapMiss == null || gapMiss.isEmpty() ? "" : gapToastSuffix(gapMiss));
    }

    /** The dialog's notice about saved base items it no longer offers (rules §4.3). */
    public static String notOfferedWarning(List<String> names) {
        return "Not offered here (not allowed, or inactive), so saving removes them: "
                + PayText.join(names, PayText.COMMA) + ".";
    }

    // =================================================================================================================
    // Status toggle (rules §7.7)
    // =================================================================================================================

    /** The refusal when Basic Pay is switched off. */
    public static String basicAlwaysNeeded() {
        return "Basic Pay is always needed, so it can’t be made inactive.";
    }

    /** The refusal when Bonus or Earned Leave is switched off (plan §18 AJ-4). */
    public static String alwaysPaid(String name) {
        return name + " is always paid, so it can’t be made inactive.";
    }

    /** The refusal when Cancellation Compensation is switched off (step 2h, plan §18 BB-11). */
    public static String cancellationAlwaysCharged(String name) {
        return name + " is charged whenever a company cancels or shortens a vacancy late, so it can’t be made inactive.";
    }

    /** The refusal when the balance is switched off. */
    public static String balanceAlwaysNeeded(String balanceName) {
        return balanceName + " is the Balance of Pay Rate. It is always needed, so the parts add up to the rate.";
    }

    /** The refusal when switching a row back on would put the inside of the rate over 100%. */
    public static String switchingBackOnOver100(String name, BigDecimal used) {
        return "Switching " + name + " back on would make the inside of the pay rate " + PayText.fmtv(used)
                + "%. Lower a % first: it must be 100% or less.";
    }

    // =================================================================================================================
    // Statutory in words (rules §8.4)
    // =================================================================================================================

    /**
     * One row of a statutory category's law in force, as the statutory module describes it.
     *
     * @param active      only active rows are worded (the mockup filters them)
     * @param ratePercent e.g. 12 for 12%
     * @param paidBy      the display label, e.g. {@code Worker} or {@code Company}
     * @param ceiling     the ₹ ceiling, or {@code null} / 0 for none
     * @param fromAge     the age from which the row moves to another row, or {@code null} / 0 for none
     * @param moveTo      the row it moves to from that age
     */
    public record StatRow(String name, BigDecimal ratePercent, String paidBy, BigDecimal ceiling, Integer fromAge,
                          String moveTo, boolean active) {
    }

    /**
     * One statutory category as the words need it.
     *
     * @param activeInLaw           the category is active in law on the date shown
     * @param applyFiftyPercentRule the base gets the automatic 50% add-back
     * @param rows                  the rows of the law version in force
     */
    public record StatCategory(UUID id, String name, boolean activeInLaw, boolean applyFiftyPercentRule,
                               List<StatRow> rows) {
        public StatCategory {
            rows = rows == null ? List.of() : List.copyOf(rows);
        }
    }

    /**
     * The words for one category.
     *
     * @param text  {@code {name}: inactive in the law}, {@code {name}: switched off for {type}}, or
     *              {@code {name}: {rows joined " · "}}
     * @param allOn {@code all on: {ticked names joined " + "}} (or {@code all on: nothing ticked}), plus
     *              {@code  (+ 50% add-back)} when the category applies it; {@code null} when the category is inactive
     *              or switched off
     */
    public record StatWords(UUID categoryId, String text, String allOn) {
    }

    /** The card heading: {@code Statutory in words, for {type}}. */
    public static String statWordsHeading(PayStructureType type) {
        return "Statutory in words, for " + type.label();
    }

    /**
     * The statutory words card (rules §8.4, mockup statWordsCard 930-941), one entry per category in the order given.
     * E.g. EPF: {@code EPF: Employee PF 12% (Worker, ceiling ₹15,000) · Employer EPF 3.67% (Company) · …} and
     * {@code all on: Basic Pay + Week-off Work Pay + Festival Pay (+ 50% add-back)}.
     */
    public static List<StatWords> statWords(PayStructureSpec spec, List<StatCategory> categories) {
        Objects.requireNonNull(spec, "spec");
        List<StatWords> words = new ArrayList<>();
        for (StatCategory category : categories) {
            if (!category.activeInLaw()) {
                words.add(new StatWords(category.id(), category.name() + ": inactive in the law", null));
                continue;
            }
            if (!spec.switchedOn(category.id())) {
                words.add(new StatWords(category.id(),
                        category.name() + ": switched off for " + spec.type().label(), null));
                continue;
            }
            List<String> rows = new ArrayList<>();
            for (StatRow row : category.rows()) {
                if (!row.active()) {
                    continue;
                }
                rows.add(row.name() + " " + PayText.fmtv(row.ratePercent()) + "% (" + row.paidBy()
                        + (row.ceiling() != null && row.ceiling().signum() != 0
                        ? ", ceiling " + PayText.inr(row.ceiling(), 0) : "")
                        + (row.fromAge() != null && row.fromAge() != 0
                        ? ", from age " + row.fromAge() + " → " + row.moveTo() : "")
                        + ")");
            }
            List<String> ticked = new ArrayList<>();
            for (ComponentSpec c : spec.calculationOrder()) {
                if (c.active() && c.statutoryCategoryIds().contains(category.id())) {
                    ticked.add(c.name());
                }
            }
            String allOn = "all on: " + (ticked.isEmpty() ? "nothing ticked" : PayText.join(ticked, PayText.PLUS))
                    + (category.applyFiftyPercentRule() ? " (+ 50% add-back)" : "");
            words.add(new StatWords(category.id(), category.name() + ": " + PayText.join(rows, PayText.DOT), allOn));
        }
        return List.copyOf(words);
    }

    // =================================================================================================================

    /** {@code ₹7,000}, or {@code (not set)} when the setting has no value. */
    private static String ceilingAmount(BigDecimal bonusBaseCeiling) {
        return bonusBaseCeiling == null ? NOT_SET : PayText.inr(bonusBaseCeiling, 0);
    }
}
