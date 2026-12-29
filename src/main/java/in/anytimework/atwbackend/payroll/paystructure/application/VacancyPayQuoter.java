package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayFacts;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import in.anytimework.atwbackend.payroll.engine.CreditKind;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayFormulaText;
import in.anytimework.atwbackend.payroll.engine.PayInput;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.engine.PaySettings;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.engine.PayUnits;
import in.anytimework.atwbackend.payroll.engine.StatutoryLaw;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.api.ApiError;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The vacancy quote and its checks, as plain Java with no database (plan §4.5, §6.3, §11 "Vacancy publish"): the same
 * engine Try it and payroll call, run on a vacancy's facts. {@code VacancyPayTermsServiceImpl} collects the inputs
 * (version, law, settings, minimum wage) and calls this; the unit tests call it directly.
 *
 * <p><strong>What is quoted.</strong> Salary: one month, on a 30-day month with the expected worked shifts. Daily and
 * Hourly: one shift of the vacancy's paid hours. Piece Rate: one shift making the expected pieces (1 by default). The
 * worker is Try it's default worker: age 30, ESIC eligible, no PF so far this month.</p>
 *
 * <p><strong>The minimum-wage check</strong> is the engine's own: the pay rate must carry Basic at the minimum-wage
 * floor with the Included Benefits on top, which is spec §6.3's "rate per payable hour after removing bonus and EL"
 * (the 4-hour ₹200 day gives ₹45.28 an hour). It fails exactly when the engine would add a minimum-wage top-up.
 * Daily and Hourly are checked on the quoted shift; Salary on a month of the "salary minimum-wage check: days"
 * setting (26); Piece Rate is not checked.</p>
 *
 * <p><strong>Overtime out of reach</strong> (plan §18 AO-Q2): overtime is recorded only from a check-out, and a
 * check-out is taken only for {@link PayrollIngestionRequest.Shift#checkOutWindow} after the shift end (the forgotten
 * check-out cut-off, or less when the next shift's check-in opens sooner, AO-Q1). Overtime whose "starts after" hours
 * don't fit inside that window can never be recorded, so it is a block, checked on today's two settings.</p>
 */
final class VacancyPayQuoter {

    /** Days in the quoted month (Try it's default), so a vacancy quote equals Try it with the same values. */
    static final int QUOTE_DAYS_IN_MONTH = PayStructureTryService.DEFAULT_DAYS_IN_MONTH;
    static final int DEFAULT_WORKED_SHIFTS = PayStructureTryService.DEFAULT_WORKED_SHIFTS;
    static final int WORKER_AGE = PayStructureTryService.DEFAULT_WORKER_AGE;
    static final BigDecimal DEFAULT_UNITS = BigDecimal.ONE;
    static final int MAX_DECIMALS = PayStructureRules.VALUE_MAX_DECIMALS;

    private static final BigDecimal SIXTY = BigDecimal.valueOf(60);
    private static final BigDecimal TOLERANCE = new BigDecimal("1E-9");
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    /** The settings' own limits (12 and 0 hours): AO-Q2's advice names a settings change only when one would help. */
    private static final int MAX_CUT_OFF_HOURS =
            PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS.numberRule().max().intValueExact();
    private static final int MIN_EARLIEST_CHECK_IN_HOURS =
            PayrollSettingKey.EARLIEST_CHECK_IN_HOURS.numberRule().min().intValueExact();

    private VacancyPayQuoter() {
    }

    // =================================================================================================================
    // The company's values
    // =================================================================================================================

    /**
     * A Benefit or Extra Pay component the company may set on the vacancy form: active, with company limits, and
     * either its value can move (lower below upper) or, for Overtime Pay, its "starts after" hours can (plan §4.5).
     * Never Festival Pay: each company festival sets its own multiplier, inside the version's company limits (step 2f,
     * plan §18 AY-3).
     */
    static boolean companyChoice(ComponentSpec c) {
        if (!c.active() || c.companyMin() == null || c.companyMax() == null || c.section() == PaySection.PAY_RATE_BREAKUP
                || c.kind() == ComponentKind.FESTIVAL_PAY) {
            return false;
        }
        return c.companyMin().compareTo(c.companyMax()) < 0 || startsAfterEditable(c);
    }

    /**
     * Whether the version offers overtime (plan §18 AJ-5): it has an active Overtime Pay with a value. Piece Rate's
     * Pay Structure has no Overtime Pay at all. A vacancy may allow overtime only when this is true.
     */
    static boolean overtimeOffered(PayStructureSpec spec) {
        return spec.calculationOrder().stream()
                .anyMatch(c -> c.kind() == ComponentKind.OVERTIME_PAY && c.active() && c.value() != null);
    }

    /** The refusal when a vacancy allows overtime its type's version doesn't offer: on save and as a publish block. */
    static String overtimeNotOffered(PayStructureType type) {
        return "Overtime can’t be allowed: the " + type.label() + " Pay Structure in force has no active Overtime Pay."
                + " Turn overtime off.";
    }

    /** The refusal when Festival Pay is sent with a vacancy (step 2f, plan §18 AY-3). */
    static final String FESTIVAL_PAY_PER_FESTIVAL = "Festival Pay isn't set on a vacancy: each company festival sets its"
            + " own multiplier (Payroll → Festivals).";

    /**
     * Festival Pay's line on the pay options and the cost preview (AY-3): set per festival, inside the version's limits,
     * shown at the default.
     */
    static String festivalPayNote(ComponentSpec c) {
        BigDecimal lower = c.companyMin() != null ? c.companyMin() : c.value();
        BigDecimal upper = c.companyMax() != null ? c.companyMax() : c.value();
        String range = lower.compareTo(upper) == 0 ? fmtTimes(lower) : fmtTimes(lower) + " to " + fmtTimes(upper);
        return "Set per festival: each company festival sets its own multiplier, " + range + "; shown at the default "
                + fmtTimes(c.value()) + ".";
    }

    private static String fmtTimes(BigDecimal multiplier) {
        return multiplier.stripTrailingZeros().toPlainString() + "×";
    }

    static boolean valueEditable(ComponentSpec c) {
        return c.companyMin() != null && c.companyMax() != null && c.companyMin().compareTo(c.companyMax()) < 0;
    }

    static boolean startsAfterEditable(ComponentSpec c) {
        StartsAfter s = c.startsAfter();
        return c.kind() == ComponentKind.OVERTIME_PAY && s != null && s.minHours() < s.maxHours();
    }

    /**
     * Every problem with the company's values, against {@code spec}: one field error each, named
     * {@code payValues[i].componentId}, {@code payValues[i].value} or {@code payValues[i].startsAfterHours}. A value
     * equal to a fixed component's value is accepted; any other value for it is not.
     */
    static List<ApiError.FieldError> valueProblems(PayStructureSpec spec, List<VacancyPayValue> values) {
        Map<UUID, ComponentSpec> choices = new HashMap<>();
        spec.calculationOrder().stream().filter(VacancyPayQuoter::companyChoice)
                .forEach(c -> choices.put(c.componentId(), c));
        List<ApiError.FieldError> problems = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < values.size(); i++) {
            VacancyPayValue v = values.get(i);
            String field = "payValues[" + i + "]";
            if (v == null || v.componentId() == null) {
                problems.add(new ApiError.FieldError(field + ".componentId", "Choose a component."));
                continue;
            }
            ComponentSpec c = choices.get(v.componentId());
            if (c == null && spec.byId(v.componentId()).map(ComponentSpec::kind)
                    .filter(k -> k == ComponentKind.FESTIVAL_PAY).isPresent()) {
                problems.add(new ApiError.FieldError(field + ".componentId", FESTIVAL_PAY_PER_FESTIVAL));
                continue;
            }
            if (c == null) {
                problems.add(new ApiError.FieldError(field + ".componentId", v.componentId()
                        + " is not a company choice in the " + spec.type().label() + " Pay Structure in force."));
                continue;
            }
            if (!seen.add(v.componentId())) {
                problems.add(new ApiError.FieldError(field + ".componentId", c.name() + " is sent twice."));
                continue;
            }
            PayUnits.Unit unit = PayUnits.unitOf(c.method());
            if (v.value() == null) {
                problems.add(new ApiError.FieldError(field + ".value", "Enter a value for " + c.name() + "."));
            } else if (decimals(v.value()) > MAX_DECIMALS) {
                problems.add(new ApiError.FieldError(field + ".value", c.name() + " can have at most "
                        + MAX_DECIMALS + " decimals."));
            } else if (v.value().compareTo(c.companyMin()) < 0 || v.value().compareTo(c.companyMax()) > 0) {
                problems.add(new ApiError.FieldError(field + ".value", valueEditable(c)
                        ? c.name() + " must be between " + PayUnits.fmtu(c.companyMin(), unit) + " and "
                          + PayUnits.fmtu(c.companyMax(), unit) + "."
                        : c.name() + " is fixed at " + PayUnits.fmtu(c.value(), unit) + "."));
            }
            if (v.startsAfterHours() != null) {
                StartsAfter s = c.startsAfter();
                if (c.kind() != ComponentKind.OVERTIME_PAY || s == null) {
                    problems.add(new ApiError.FieldError(field + ".startsAfterHours",
                            "Only Overtime Pay has “starts after” hours."));
                } else if (v.startsAfterHours() < s.minHours() || v.startsAfterHours() > s.maxHours()) {
                    problems.add(new ApiError.FieldError(field + ".startsAfterHours", s.minHours() == s.maxHours()
                            ? "Overtime starts after " + s.minHours() + " h, fixed by the Pay Structure."
                            : "Overtime must start after " + s.minHours() + " to " + s.maxHours() + " hours."));
                }
            }
        }
        return problems;
    }

    /**
     * One value in force: the company's pick ({@code chosen}) or the component's default or fixed value. Overtime Pay
     * also carries its "starts after" hours.
     */
    record InForce(ComponentSpec component, BigDecimal value, Integer startsAfterHours, boolean chosen) {
    }

    /**
     * The complete values in force, in calculation order: every active Benefit and Extra Pay component that has a
     * value (Cancellation Compensation has none: Payroll Settings decide it). Assumes {@link #valueProblems} found
     * nothing, so every value sent is a company choice.
     */
    static List<InForce> valuesInForce(PayStructureSpec spec, List<VacancyPayValue> values) {
        Map<UUID, VacancyPayValue> sent = new HashMap<>();
        values.stream().filter(v -> v != null && v.componentId() != null).forEach(v -> sent.putIfAbsent(v.componentId(), v));
        List<InForce> inForce = new ArrayList<>();
        for (ComponentSpec c : spec.calculationOrder()) {
            if (!c.active() || c.section() == PaySection.PAY_RATE_BREAKUP || c.value() == null) {
                continue;
            }
            // Festival Pay is never picked on a vacancy (AY-3): an old pick is ignored, the default stands.
            VacancyPayValue pick = c.kind() == ComponentKind.FESTIVAL_PAY ? null : sent.get(c.componentId());
            BigDecimal value = pick != null && pick.value() != null ? pick.value() : c.value();
            Integer startsAfter = null;
            if (c.kind() == ComponentKind.OVERTIME_PAY && c.startsAfter() != null) {
                startsAfter = pick != null && pick.startsAfterHours() != null
                        ? pick.startsAfterHours() : c.startsAfter().defaultHours();
            }
            inForce.add(new InForce(c, value, startsAfter, pick != null));
        }
        return List.copyOf(inForce);
    }

    // =================================================================================================================
    // The shift
    // =================================================================================================================

    /**
     * The shift's paid time in whole minutes (plan §18 AJ-7): start to end (an end at or before the start is the next
     * day) minus the lunch break when it is unpaid. Can be 0 or less for a nonsense shift; the caller refuses that.
     * The one formula is {@link PayrollIngestionRequest.Shift#paidMinutes}, which the credits and the trial clock use.
     */
    static long paidMinutes(LocalTime start, LocalTime end, int lunchMinutes, boolean lunchPaid) {
        return new PayrollIngestionRequest.Shift(start, end, Math.max(0, lunchMinutes), lunchPaid).paidMinutes();
    }

    /** {@link #paidMinutes} as hours (to {@link PayCalculator#MC}'s 34 digits: 7 h 40 min is 7.666…7). */
    static BigDecimal payableHours(LocalTime start, LocalTime end, int lunchMinutes, boolean lunchPaid) {
        return BigDecimal.valueOf(paidMinutes(start, end, lunchMinutes, lunchPaid)).divide(SIXTY, PayCalculator.MC)
                .stripTrailingZeros();
    }

    // =================================================================================================================
    // The quote
    // =================================================================================================================

    /**
     * Everything the quote needs, already collected.
     *
     * @param spec              the version as the engine may use it, with the designation's statutory switches applied
     * @param structureNotes    the rule checker's notes for the engine ({@code EnginePreparation})
     * @param payableHours      the shift's paid hours (used by Daily, Hourly and Piece Rate)
     * @param minWageCheckDays  the "salary minimum-wage check: days" setting; {@code null} unless Salary
     * @param limits            the legal limits on {@code asOf}
     * @param checkOutLimits    the forgotten check-out cut-off and the earliest check-in on {@code asOf} (AO-Q2);
     *                          {@link CheckOutLimits#none()} when the vacancy doesn't allow overtime (nothing is read)
     */
    record Context(UUID versionId, int versionNo, LocalDate asOf, PayStructureSpec spec, List<String> structureNotes,
                   StatutoryLaw law, PaySettings settings, VacancyPayFacts facts, BigDecimal minimumDailyWage,
                   boolean nightShift, BigDecimal payableHours, BigDecimal minWageCheckDays, LegalLimits limits,
                   CheckOutLimits checkOutLimits, List<InForce> values,
                   List<VacancyPayQuote.StatutoryVersionUsed> statutoryVersions) {

        Context {
            Objects.requireNonNull(spec, "spec");
            Objects.requireNonNull(facts, "facts");
            Objects.requireNonNull(minimumDailyWage, "minimumDailyWage");
            structureNotes = structureNotes == null ? List.of() : List.copyOf(structureNotes);
            values = List.copyOf(values);
            statutoryVersions = List.copyOf(statutoryVersions);
            limits = limits == null ? LegalLimits.none() : limits;
            checkOutLimits = checkOutLimits == null ? CheckOutLimits.none() : checkOutLimits;
        }

        PayStructureType type() {
            return spec.type();
        }
    }

    /** The quote, or a {@code IllegalStateException} when the engine refuses the version (no Basic Pay, no balance). */
    static VacancyPayQuote quote(Context ctx) {
        PayStructureType type = ctx.type();
        VacancyPayFacts facts = ctx.facts();
        Map<UUID, BigDecimal> companyValues = new LinkedHashMap<>();
        ctx.values().forEach(v -> companyValues.put(v.component().componentId(), v.value()));

        int workedShifts = facts.expectedWorkedShifts() != null ? facts.expectedWorkedShifts() : DEFAULT_WORKED_SHIFTS;
        BigDecimal units = facts.expectedUnits() != null ? facts.expectedUnits() : DEFAULT_UNITS;
        PayResult result = run(ctx, companyValues, QUOTE_DAYS_IN_MONTH, workedShifts, units);

        // The minimum-wage check: Salary on its own month of N days; Daily and Hourly on the quoted shift.
        PayResult check = result;
        BigDecimal checkHours = ctx.payableHours();
        if (type == PayStructureType.SALARY) {
            int days = ctx.minWageCheckDays().intValueExact();
            check = run(ctx, companyValues, days, workedShifts, units);
            checkHours = ctx.minWageCheckDays().multiply(ctx.settings().normalHours(), PayCalculator.MC);
        }
        VacancyPayQuote.MinimumWageCheck minimumWage = minimumWage(ctx, check, checkHours);

        InForce overtimeValue = ctx.values().stream()
                .filter(v -> v.component().kind() == ComponentKind.OVERTIME_PAY).findFirst().orElse(null);
        List<String> blocks = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        legalChecks(ctx, blocks, warnings);
        if (facts.overtimeAllowed() && overtimeValue == null) {
            blocks.add(overtimeNotOffered(type));
        }
        overtimeOutOfReach(ctx, overtimeValue, blocks);
        if (minimumWage.applies() && !minimumWage.passed()) {
            blocks.add(minimumWage.message());
        }

        BigDecimal grossPayPerDay = switch (type) {
            case DAILY -> round6(grossOf(result));
            case SALARY -> round6(grossOf(check).divide(ctx.minWageCheckDays(), PayCalculator.MC));
            case HOURLY, PIECE_RATE -> null;
        };

        VacancyPayQuote.Overtime overtime = null;
        if (facts.overtimeAllowed() && result.overtime() != null && overtimeValue != null) {
            PayResult.Overtime o = result.overtime();
            overtime = new VacancyPayQuote.Overtime(o.componentId(), overtimeValue.component().name(), o.perHour(),
                    o.multiplier(), o.baseNames(), overtimeValue.startsAfterHours() != null
                    ? overtimeValue.startsAfterHours() : o.startsAfterHours());
        }

        return new VacancyPayQuote(ctx.versionId(), ctx.versionNo(), ctx.asOf(), quotedFor(type, ctx, workedShifts, units),
                facts.payRate(), type == PayStructureType.SALARY ? null : ctx.payableHours(), ctx.nightShift(),
                ctx.minimumDailyWage(), minimumWage, grossPayPerDay, lines(result), statutoryRows(result),
                totals(result.totals()), overtime, paidPerEvent(ctx, result), valuesUsed(ctx), blocks, warnings,
                result.notes().stream().map(PayResult.Note::text).toList(), ctx.statutoryVersions(),
                new VacancyPayQuote.Assumptions(QUOTE_DAYS_IN_MONTH,
                        type == PayStructureType.SALARY ? workedShifts : null,
                        type == PayStructureType.PIECE_RATE ? units : null, WORKER_AGE, true, BigDecimal.ZERO,
                        ctx.settings().normalHours(), ctx.settings().serviceFeePercent(), ctx.settings().gstPercent()));
    }

    private static PayResult run(Context ctx, Map<UUID, BigDecimal> companyValues, int daysInMonth, int workedShifts,
                                 BigDecimal units) {
        PayStructureType type = ctx.type();
        CreditKind kind = type == PayStructureType.SALARY ? CreditKind.SALARY_MONTH : CreditKind.DAY;
        PayInput.Credit credit = new PayInput.Credit(kind, ctx.facts().payRate(),
                type == PayStructureType.SALARY ? null : ctx.payableHours(),
                type == PayStructureType.PIECE_RATE ? units : null, daysInMonth,
                type == PayStructureType.SALARY ? workedShifts : 1, ctx.minimumDailyWage(), WORKER_AGE, Set.of(),
                ctx.nightShift(), Map.of(), null);
        PayResult result = PayCalculator.calculate(new PayInput(ctx.spec(), credit, companyValues, ctx.law(),
                ctx.settings(), ctx.structureNotes()));
        if (result.hasError()) {
            throw new IllegalStateException(result.error());
        }
        return result;
    }

    private static VacancyPayQuote.MinimumWageCheck minimumWage(Context ctx, PayResult check, BigDecimal hours) {
        BigDecimal minimumHourly = ctx.minimumDailyWage().divide(ctx.settings().normalHours(), PayCalculator.MC);
        if (ctx.type() == PayStructureType.PIECE_RATE) {
            return new VacancyPayQuote.MinimumWageCheck(false, true, null, money(minimumHourly), null,
                    "Piece Rate has no minimum-wage check at publish (§6.3).");
        }
        BigDecimal earning = check.earning();
        BigDecimal topUp = check.minWageTopUp();
        if (topUp.compareTo(TOLERANCE) <= 0) {
            BigDecimal afterBenefits = sumOf(check, PaySection.PAY_RATE_BREAKUP).divide(hours, PayCalculator.MC);
            return new VacancyPayQuote.MinimumWageCheck(true, true, money(afterBenefits), money(minimumHourly), null,
                    "The pay rate after the Benefits inside it is " + PayText.inr(money(afterBenefits))
                    + " an hour; minimum wage is " + PayText.inr(money(minimumHourly)) + " an hour.");
        }
        // Below the floor, the rate after its Included Benefits is earning ÷ (1 + their % on Basic), and the lowest
        // passing earning is earning + top-up; both scale with the earning, so the hourly figure is exact.
        BigDecimal lowestEarning = earning.add(topUp, PayCalculator.MC);
        BigDecimal afterBenefits = minimumHourly.multiply(earning, PayCalculator.MC)
                .divide(lowestEarning, PayCalculator.MC);
        BigDecimal lowestRate = ctx.type() == PayStructureType.HOURLY
                ? lowestEarning.divide(ctx.payableHours(), PayCalculator.MC) : lowestEarning;
        BigDecimal lowestRateUp = lowestRate.setScale(2, RoundingMode.CEILING);
        return new VacancyPayQuote.MinimumWageCheck(true, false, money(afterBenefits), money(minimumHourly),
                lowestRateUp, "The pay rate after the Benefits inside it is " + PayText.inr(money(afterBenefits))
                + " an hour, below minimum wage " + PayText.inr(money(minimumHourly)) + " an hour (§6.3). Raise the"
                + " pay rate to at least " + PayText.inr(lowestRateUp) + " a " + ctx.type().rateUnit() + ".");
    }

    /** Spec §2.3 and §2.5: Bonus and Salary EL below the legal minimum block; Overtime below it warns. */
    private static void legalChecks(Context ctx, List<String> blocks, List<String> warnings) {
        LegalLimits limits = ctx.limits();
        String on = " on " + PayText.date(ctx.asOf()) + ".";
        for (InForce v : ctx.values()) {
            ComponentSpec c = v.component();
            switch (c.kind()) {
                case STATUTORY_BONUS -> {
                    if (limits.bonusMinPercent() == null) {
                        blocks.add("No value for “" + PayStructureTexts.BONUS_LEGAL_MINIMUM + "”" + on);
                    } else if (v.value().compareTo(limits.bonusMinPercent()) < 0) {
                        blocks.add(c.name() + " " + PayText.fmtv(v.value()) + "% is below the legal minimum "
                                + PayText.fmtv(limits.bonusMinPercent()) + "% (§2.3).");
                    }
                }
                case EARNED_LEAVE -> {
                    if (ctx.type() == PayStructureType.SALARY && c.method() == CalculationMethod.DAYS_OF_PAY) {
                        if (limits.earnedLeaveMinDays() == null) {
                            blocks.add("No value for “" + PayStructureTexts.EL_FLOOR_SALARY + "”" + on);
                        } else if (v.value().compareTo(limits.earnedLeaveMinDays()) < 0) {
                            blocks.add(c.name() + " " + PayText.fmtv(v.value()) + " days is below the EL floor "
                                    + PayText.fmtv(limits.earnedLeaveMinDays()) + " days.");
                        }
                    }
                }
                case OVERTIME_PAY -> {
                    if (!ctx.facts().overtimeAllowed()) {
                        continue;
                    }
                    if (limits.overtimeMinMultiplier() == null) {
                        blocks.add("No value for “" + PayStructureTexts.OVERTIME_LEGAL_MINIMUM_MULTIPLIER + "”" + on);
                    } else if (v.value().compareTo(limits.overtimeMinMultiplier()) < 0) {
                        warnings.add(c.name() + " " + PayText.fmtv(v.value()) + "× is below the legal minimum "
                                + PayText.fmtv(limits.overtimeMinMultiplier()) + "× (§2.5). Allowed, but the worker"
                                + " is paid less than the law's usual rate.");
                    }
                }
                default -> {
                    // no legal limit
                }
            }
        }
    }

    /**
     * Plan §18 AO-Q2: a block when the vacancy allows overtime that can never be recorded. Overtime needs a check-out
     * at least its "starts after" hours past the shift end, and a check-out is taken only until
     * {@link PayrollIngestionRequest.Shift#checkOutWindow} after the shift end (the formula attendance closes a day
     * with, AO-Q1). Attendance counts whole minutes, so "starts after" equal to the window is out of reach too. Checked
     * on the two settings on the quote's date; one with no value then is a block naming it. The company's grace is not
     * counted: it is the company's own choice and may change after publish. Nothing is checked when the vacancy doesn't
     * allow overtime or its version has none to offer (AJ-5's block covers that).
     *
     * <p>The text is the fact plus only the fixes that each make the overtime reachable on their own, so it reads right
     * in the cost preview, in the publish refusal and in a published vacancy's preview: lowering "starts after" (when
     * the company may pick it), else turning overtime off; then the setting or the shift that limits the window. The
     * cut-off limits it on ordinary shifts (a tie with the next shift's check-in included); on very long shifts the
     * next shift's check-in opens first, even before the shift ends (then no check-out is taken after the end).</p>
     */
    private static void overtimeOutOfReach(Context ctx, InForce overtime, List<String> blocks) {
        if (!ctx.facts().overtimeAllowed() || overtime == null || overtime.startsAfterHours() == null) {
            return;
        }
        Integer cutOff = ctx.checkOutLimits().cutOffHours();
        Integer earliest = ctx.checkOutLimits().earliestCheckInHours();
        String on = " on " + PayText.date(ctx.asOf()) + ".";
        if (cutOff == null) {
            blocks.add("No value for “" + PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS.label() + "”" + on);
        }
        if (earliest == null) {
            blocks.add("No value for “" + PayrollSettingKey.EARLIEST_CHECK_IN_HOURS.label() + "”" + on);
        }
        if (cutOff == null || earliest == null) {
            return;
        }
        LocalTime start = ctx.facts().shiftStartTime();
        LocalTime end = ctx.facts().shiftEndTime();
        int startsAfter = overtime.startsAfterHours();
        Duration window = PayrollIngestionRequest.Shift.checkOutWindow(start, end, cutOff, earliest);
        if (reachable(startsAfter, window)) {
            return;
        }
        List<String> fixes = new ArrayList<>(List.of(lowerOrTurnOff(overtime, window)));
        String fact;
        if (window.equals(Duration.ofHours(cutOff))) {
            fact = "it starts after " + startsAfter + " h, but a check-out is taken only until " + cutOff
                    + " h after the shift end (the “" + PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS.label()
                    + "” in Payroll Settings)";
            if (reachable(startsAfter,
                    PayrollIngestionRequest.Shift.checkOutWindow(start, end, MAX_CUT_OFF_HOURS, earliest))) {
                fixes.add("ask a Super Admin to raise the cut-off");
            }
        } else {
            String nextCheckIn = "the next shift’s check-in opens " + (earliest == 0 ? "at its start"
                    : earliest + (earliest == 1 ? " hour" : " hours") + " before it starts") + " (the “"
                    + PayrollSettingKey.EARLIEST_CHECK_IN_HOURS.label() + "” in Payroll Settings)";
            fact = window.isZero()
                    ? "this " + HH_MM.format(start) + "-" + HH_MM.format(end) + " shift takes no check-out after its"
                      + " end, because " + nextCheckIn
                    : "it starts after " + startsAfter + " h, but a check-out is taken only until "
                      + windowText(window) + " after the shift end, when " + nextCheckIn;
            if (startsAfter < cutOff) {
                fixes.add("shorten the shift"); // a short enough shift leaves the whole cut-off
            }
            if (earliest > MIN_EARLIEST_CHECK_IN_HOURS && reachable(startsAfter,
                    PayrollIngestionRequest.Shift.checkOutWindow(start, end, cutOff, MIN_EARLIEST_CHECK_IN_HOURS))) {
                fixes.add("ask a Super Admin to lower the earliest check-in");
            }
        }
        int last = fixes.size() - 1;
        String anyFix = last == 0 ? fixes.get(0)
                : String.join(", ", fixes.subList(0, last)) + " or " + fixes.get(last);
        blocks.add("No overtime can be recorded on this vacancy: " + fact + ". " + anyFix + ".");
    }

    /** Whether overtime starting {@code hours} after the shift end can be recorded before the window closes. */
    private static boolean reachable(int hours, Duration window) {
        return PayrollIngestionRequest.Shift.overtimeReachable(hours, window);
    }

    /**
     * The company's own fix: lowering "starts after" to the most whole hours still inside the window, when it may pick
     * that many (an editable range reaching that low); otherwise turning overtime off.
     */
    private static String lowerOrTurnOff(InForce overtime, Duration window) {
        ComponentSpec c = overtime.component();
        if (window.isPositive() && startsAfterEditable(c)) {
            long highest = window.minusNanos(1).toHours(); // the most whole hours strictly inside the window
            if (highest >= c.startsAfter().minHours()) {
                return "Lower “starts after” to " + highest + " h";
            }
        }
        return "Turn overtime off";
    }

    /** A window shorter than the cut-off, in whole minutes: {@code 3 h}, {@code 1 h 30 min}, {@code 45 min}. */
    private static String windowText(Duration window) {
        return PayrollIngestionRequest.Shift.windowText(window);
    }

    /** The pay rate plus the Benefits paid on top: every line except Extra Pay and the Extra Pay parts. */
    private static BigDecimal grossOf(PayResult result) {
        BigDecimal sum = BigDecimal.ZERO;
        for (PayResult.Line line : result.lines()) {
            if (line.section() != PaySection.EXTRA_PAY && !line.extraPayPart()) {
                sum = sum.add(line.amount(), PayCalculator.MC);
            }
        }
        return sum;
    }

    private static BigDecimal sumOf(PayResult result, PaySection section) {
        BigDecimal sum = BigDecimal.ZERO;
        for (PayResult.Line line : result.lines()) {
            if (line.section() == section && !line.extraPayPart()) {
                sum = sum.add(line.amount(), PayCalculator.MC);
            }
        }
        return sum;
    }

    private static String quotedFor(PayStructureType type, Context ctx, int workedShifts, BigDecimal units) {
        String hours = PayText.fmtv(ctx.payableHours()) + " h";
        return switch (type) {
            case SALARY -> "One month (" + QUOTE_DAYS_IN_MONTH + " days, " + workedShifts + " worked shifts)";
            case DAILY -> "One day: a shift of " + hours;
            case HOURLY -> "One shift of " + hours;
            case PIECE_RATE -> "One shift of " + hours + " making " + PayText.fmtv(units)
                    + (units.compareTo(BigDecimal.ONE) == 0 ? " piece" : " pieces");
        };
    }

    private static List<VacancyPayQuote.Line> lines(PayResult result) {
        return result.lines().stream().map(l -> new VacancyPayQuote.Line(l.componentId(), l.name(),
                l.section().name(), l.amount(), l.formulaText(), l.extraPayPart())).toList();
    }

    private static List<VacancyPayQuote.StatutoryRow> statutoryRows(PayResult result) {
        return result.statutoryRows().stream().map(r -> new VacancyPayQuote.StatutoryRow(r.categoryCode(), r.name(),
                r.paidBy().name(), r.base(), r.ratePercent(), r.amount(), r.note())).toList();
    }

    private static VacancyPayQuote.Totals totals(PayResult.Totals t) {
        return new VacancyPayQuote.Totals(t.total(), t.wages(), t.addBack(), t.workerStatutory(), t.companyStatutory(),
                t.fund(), t.wallet(), t.companyCost(), t.fee(), t.beforeGst(), t.gst(), t.grandTotal());
    }

    private static List<VacancyPayQuote.EventPay> paidPerEvent(Context ctx, PayResult result) {
        List<VacancyPayQuote.EventPay> rows = new ArrayList<>();
        for (PayResult.EventRow e : result.eventRows()) {
            boolean used = true;
            String note = null;
            if (e.event() == PayEvent.WEEK_OFF_WORKED && ctx.facts().weekOffDays().isEmpty()) {
                used = false;
                note = "Not used: this vacancy has no week-off days.";
            } else if (e.event() == PayEvent.OVERTIME_HOURS && !ctx.facts().overtimeAllowed()) {
                used = false;
                note = "Not used: overtime is not allowed on this vacancy.";
            } else if (e.event() == PayEvent.NIGHT_SHIFT && !ctx.nightShift()) {
                used = false;
                note = "Not used: this shift is not a night shift.";
            } else if (e.event() == PayEvent.FESTIVAL_WORKED) {
                note = ctx.spec().byId(e.componentId()).filter(c -> c.kind() == ComponentKind.FESTIVAL_PAY)
                        .map(VacancyPayQuoter::festivalPayNote).orElse(null);
            }
            rows.add(new VacancyPayQuote.EventPay(e.componentId(), e.name(), e.event().label(), e.amount(), e.how(),
                    used, note));
        }
        return rows;
    }

    private static List<VacancyPayQuote.ValueUsed> valuesUsed(Context ctx) {
        return ctx.values().stream().map(v -> {
            ComponentSpec c = v.component();
            return new VacancyPayQuote.ValueUsed(c.componentId(), c.name(), v.value(),
                    PayUnits.unitLabel(c.kind(), c.paidWhen(), c.method(), ctx.type()), v.startsAfterHours(),
                    v.chosen());
        }).toList();
    }

    /** Text of a base list, for the pay options. */
    static String baseText(ComponentSpec c, PayStructureSpec spec) {
        return c.baseComponentIds().isEmpty() ? null : PayFormulaText.baseText(c.baseComponentIds(), spec);
    }

    private static BigDecimal money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal round6(BigDecimal amount) {
        return amount.setScale(6, RoundingMode.HALF_UP);
    }

    private static int decimals(BigDecimal value) {
        return Math.max(0, value.stripTrailingZeros().scale());
    }
}
