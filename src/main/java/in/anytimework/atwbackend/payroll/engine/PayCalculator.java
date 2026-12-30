package in.anytimework.atwbackend.payroll.engine;

import in.anytimework.atwbackend.payroll.engine.PayResult.EventRow;
import in.anytimework.atwbackend.payroll.engine.PayResult.Line;
import in.anytimework.atwbackend.payroll.engine.PayResult.Note;
import in.anytimework.atwbackend.payroll.engine.PayResult.NoteKind;
import in.anytimework.atwbackend.payroll.engine.PayResult.Overtime;
import in.anytimework.atwbackend.payroll.engine.PayResult.StatutoryRow;
import in.anytimework.atwbackend.payroll.engine.PayResult.Totals;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The pay engine: one credit in, earning lines, statutory rows and the company bill out (plan §5). Try it, the
 * activation sample and real payroll all call it, so "preview = payroll" holds by construction. Its core is a pure port
 * of the approved mockup's {@code calc} (586-745), {@code overtimePerHour} (747-758) and {@code eventPayRows}
 * (774-788), step by step as {@code mockup-engine.md} §2 describes them, so the server shows exactly what the admin saw
 * in the mockup (design §7, D13).
 *
 * <p><b>Credit kinds (step 1d).</b> Try it works out a {@link CreditKind#DAY} or a {@link CreditKind#SALARY_MONTH};
 * real payroll also works out a {@link CreditKind#SALARY_DAY} (salary ÷ days in month, for every employed day: the
 * week-off fix) and the Extra Pay credits {@link CreditKind#OVERTIME}, {@link CreditKind#WEEK_OFF_WORK} and
 * {@link CreditKind#FESTIVAL_WORK}. An Extra Pay credit is never split: the engine splits the same day only to know
 * its day pay, then pays just the Extra Pay of the credit's own event, the Included benefits' Extra Pay part (decision
 * F) and the % benefits on top whose base holds that Extra Pay. Statutory caps use the worker's running monthly total
 * per statutory row ({@link PayInput.Credit#alreadyThisMonth()}), and eligibility and the age rule come in already
 * decided ({@link StatutoryEligibility}, {@link StatutoryAge}).</p>
 *
 * <p><b>Pure and stateless:</b> no Spring, no database, no clock. Everything comes in through {@link PayInput}, so
 * the Try service, the activation sample (design D10), payroll and the unit tests call the same method and get the
 * same answer.</p>
 *
 * <p><b>Precision (design D12, policy A):</b> {@link BigDecimal} only, never {@code double}; every operation uses
 * {@link #MC} (34 significant digits, HALF_UP), and a multiplication comes before a division wherever the mockup
 * divides first (e.g. a Salary day base), so no early rounding creeps in. Each money output is rounded once, to 6
 * decimals HALF_UP, at the very end; totals are summed from the unrounded amounts. The mockup's two small guards
 * become {@link #EPSILON} and {@link #NOTE_EPSILON}. Because rounding can turn a tiny negative amount into
 * {@code 0.000000}, the activation sample's "below 0" question (D10) is answered on the exact amounts, as
 * {@link PayResult#belowZero()}.</p>
 *
 * <p><b>What it never does:</b> validate the company's choices against their limits (the Try service does that),
 * run the rule checker (the caller passes a sanitized spec and the structure notes), round statutory amounts to
 * rupees (mockup-engine D20: Try it shows them unrounded; payroll rounds once per worker at month end), or throw on an
 * odd structure (see {@link PayResult#error()}). It throws {@link IllegalArgumentException} only for a credit it can't
 * compute with: a kind that does not fit the structure's type, no hours on a Daily, Hourly or Piece Rate credit, or no
 * units on Piece Rate.</p>
 *
 * <p>Money-model questions the mockup answers one way (design D13: D1, D2, D5-D8, D11, D17, D23) are copied as they
 * are and marked {@code TODO(1b-question)} where they matter; the ones step 1d answered for real credits are marked
 * {@code TODO(1d-question)} (plan §18 AG).</p>
 */
public final class PayCalculator {

    /** Every operation's precision: 34 significant digits, HALF_UP (design D12). */
    public static final MathContext MC = new MathContext(34, RoundingMode.HALF_UP);
    /** Decimals of every money output. */
    public static final int MONEY_SCALE = 6;
    /**
     * The mockup's {@code 1e-9} guard: "more than this" counts as more (a squeeze, a cap, a top-up, an Extra Pay
     * part). The activation sample (D10) uses the same value for "a line goes below 0": an amount below
     * {@code −EPSILON} before rounding sets {@link PayResult#belowZero()}.
     */
    public static final BigDecimal EPSILON = new BigDecimal("1E-9");
    /** The mockup's {@code 1e-6} guard for showing the 50% note. */
    public static final BigDecimal NOTE_EPSILON = new BigDecimal("1E-6");

    /** Mockup L605 (verbatim). */
    public static final String ERROR_NO_BASIC = "This version needs its built-in Basic Pay.";
    /** Mockup L606 (verbatim). */
    public static final String ERROR_NO_BALANCE =
            "This version needs its built-in Balance of Pay Rate (it takes whatever is left of the rate).";

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal TWO = BigDecimal.valueOf(2);
    /** An exact amount below this is "below 0" for the activation sample (D10): the mockup's {@code < −1e-9}. */
    private static final BigDecimal BELOW_ZERO = EPSILON.negate();

    private PayCalculator() {
    }

    /**
     * Works out one credit.
     *
     * @throws IllegalArgumentException when the credit's kind does not fit the structure's type, or the credit lacks a
     *                                  value the type needs (hours above 0 on Daily, Hourly and Piece Rate; units on
     *                                  Piece Rate)
     */
    public static PayResult calculate(PayInput input) {
        Objects.requireNonNull(input, "input");
        return new Run(input).calculate();
    }

    /**
     * The most a statutory row with a monthly wage ceiling may take from one worker in one month:
     * {@code wageCeiling × ratePercent ÷ 100} (spec §3.3), unrounded at {@link #MC}. Example: Employee PF at 12% of a
     * ₹15,000 ceiling is ₹1,800.00 a month.
     *
     * <p>The ONE formula for that limit: the engine's own cap ({@code capAtCeiling}) and a correction's cap (plan §18
     * AS, step 2a: a correction's increase on such a row is cut to the month's headroom) both use it, so the two can
     * never disagree about where the ceiling is.</p>
     */
    public static BigDecimal monthlyCap(BigDecimal wageCeiling, BigDecimal ratePercent) {
        Objects.requireNonNull(wageCeiling, "wageCeiling");
        Objects.requireNonNull(ratePercent, "ratePercent");
        return wageCeiling.multiply(ratePercent, MC).divide(HUNDRED, MC);
    }

    /** One calculation's working state; thrown away afterwards, so {@link PayCalculator} itself holds nothing. */
    private static final class Run {

        private final PayStructureSpec spec;
        private final PayStructureType type;
        private final PayInput.Credit credit;
        private final CreditKind kind;
        private final Map<UUID, BigDecimal> companyValues;
        private final StatutoryLaw law;
        private final PaySettings settings;
        private final List<String> structureNotes;

        private final BigDecimal dim;
        private final BigDecimal hours;
        /** The share of the shift worked (plan §18 AJ-8); 1 for a whole day and always for an overtime credit. */
        private final BigDecimal share;
        private final int shifts;
        private final int nights;

        private final List<Note> notes = new ArrayList<>();
        private final List<WorkLine> lines = new ArrayList<>();
        /** Amount paid so far per component id (mockup {@code R.byId}): later items read it for their base. */
        private final Map<UUID, BigDecimal> byId = new HashMap<>();
        /**
         * An Extra Pay credit's day pay: the split of the same day (Breakup rows and Included benefits), which is never
         * paid in this credit but is the base of its Extra Pay. {@code null} on a day credit, whose day pay is
         * {@link #byId} itself.
         */
        private Map<UUID, BigDecimal> dayPay;
        /** Benefits whose base the government ceiling capped, in the order it happened (mockup {@code cappedIds}). */
        private final Set<UUID> cappedIds = new LinkedHashSet<>();
        /**
         * Whether an earning line or a "Paid per event" amount went below {@link #BELOW_ZERO}, judged on the exact
         * amount before the 6-dp rounding hides a tiny negative ({@link PayResult#belowZero()}, design D10).
         */
        private boolean belowZero;

        private List<ComponentSpec> breakup;
        private List<ComponentSpec> inside;
        private Set<UUID> breakupIds;
        private Map<UUID, BigDecimal> load;
        private BigDecimal floor;
        private BigDecimal capThis;

        Run(PayInput input) {
            this.spec = input.spec();
            this.type = spec.type();
            this.credit = input.credit();
            this.kind = credit.kind();
            this.companyValues = input.companyValues();
            this.law = input.law();
            this.settings = input.settings();
            this.structureNotes = input.structureNotes();
            this.dim = BigDecimal.valueOf(credit.daysInMonth());
            this.hours = credit.hours();
            this.share = credit.share();
            // Try it's Salary month has its worked shifts and a Salary day 0 or 1 (readTry L981); any other day credit
            // is one shift, unless the worker had no minute inside it (share 0: a Piece Rate day made outside the
            // shift), which had no shift event. An Extra Pay credit pays only its own event, never the shift events.
            this.shifts = switch (kind) {
                case SALARY_MONTH, SALARY_DAY -> credit.workedShifts();
                case DAY -> share.signum() > 0 ? 1 : 0;
                case OVERTIME, WEEK_OFF_WORK, FESTIVAL_WORK -> 0;
            };
            this.nights = credit.nightShift() ? shifts : 0;
            checkCredit();
        }

        private void checkCredit() {
            if (!kind.fits(type)) {
                throw new IllegalArgumentException("A " + kind + " credit does not fit a " + type.label()
                        + " Pay Structure");
            }
            if (type != PayStructureType.SALARY && (hours == null || hours.signum() <= 0)) {
                throw new IllegalArgumentException(type.label() + " needs the paid hours (above 0)");
            }
            if (type == PayStructureType.PIECE_RATE && credit.units() == null) {
                throw new IllegalArgumentException("Piece Rate needs the units");
            }
        }

        PayResult calculate() {
            // Step 2: what the day (or Try it's Salary month) earns; step 3 needs the minimum-wage floor for Basic. A
            // Salary day is salary ÷ days in month with one day's minimum wage as its floor, so 30 Salary days add up to
            // exactly the month (everything below is linear in the earning). A part day (plan §18 AJ-8) earns its share
            // of the shift and its floor shrinks by the same share; Piece Rate still earns per unit.
            BigDecimal minDay = credit.minimumDailyWage();
            BigDecimal earning = switch (type) {
                case SALARY -> kind == CreditKind.SALARY_MONTH ? credit.payRate()
                        : credit.payRate().divide(dim, MC).multiply(share, MC);
                case DAILY -> credit.payRate().multiply(share, MC);
                case HOURLY -> credit.payRate().multiply(hours, MC).multiply(share, MC);
                case PIECE_RATE -> credit.payRate().multiply(credit.units(), MC);
            };
            floor = switch (type) {
                case SALARY -> kind == CreditKind.SALARY_MONTH ? minDay.multiply(dim, MC) : minDay.multiply(share, MC);
                case DAILY, HOURLY, PIECE_RATE -> minDay.multiply(hours, MC).divide(settings.normalHours(), MC)
                        .multiply(share, MC);
            };

            breakup = active(spec.breakupInOrder());
            List<ComponentSpec> benefits = active(spec.section(PaySection.BENEFITS));
            List<ComponentSpec> extra = active(spec.section(PaySection.EXTRA_PAY));
            ComponentSpec basicC = first(breakup, ComponentKind.BASIC_PAY);
            ComponentSpec balC = first(breakup, ComponentKind.BALANCE_OF_PAY_RATE);
            if (basicC == null) {
                return errorResult(ERROR_NO_BASIC, earning);
            }
            if (balC == null) {
                return errorResult(ERROR_NO_BALANCE, earning);
            }
            // "inside" in the mockup = an Included benefit (design D17: included(), never insidePayRate() alone).
            inside = benefits.stream().filter(ComponentSpec::included).toList();
            List<ComponentSpec> onTop = benefits.stream().filter(b -> !b.included()).toList();
            breakupIds = new LinkedHashSet<>(breakup.stream().map(ComponentSpec::componentId).toList());

            // Notes 1-2 (mockup L611-612): the checker's base problems, then Included benefits that are not %.
            structureNotes.forEach(text -> notes.add(new Note(NoteKind.WARN, text)));
            inside.stream().filter(b -> !isPct(b)).forEach(b -> notes.add(new Note(NoteKind.WARN, b.name()
                    + " is Included but uses “" + methodLabel(b) + "”. An Included benefit may use % only, so it"
                    + " counts as ₹0 here, and Activate will block it.")));

            // The government ceiling on the Statutory Bonus base: max(ceiling, minimum wage × days in month), §3.6. A
            // day credit gets one day's share of the monthly cap.
            // TODO(1b-question): how the monthly cap spreads over day credits is on the CA list (mockup L614); copied.
            BigDecimal capMonth = settings.bonusCeiling().max(minDay.multiply(dim, MC));
            capThis = kind == CreditKind.SALARY_MONTH ? capMonth : capMonth.divide(dim, MC);

            // The "load" of a Breakup row = the Included % benefits worked out on it, as a fraction of the row.
            load = new HashMap<>();
            for (ComponentSpec c : breakup) {
                BigDecimal rowLoad = BigDecimal.ZERO;
                for (ComponentSpec b : inside) {
                    if (isPct(b) && b.baseComponentIds().contains(c.componentId())) {
                        rowLoad = rowLoad.add(val(b).divide(HUNDRED, MC), MC);
                    }
                }
                load.put(c.componentId(), rowLoad);
            }

            Split sp = split(earning, basicC, balC);
            BigDecimal topUp = BigDecimal.ZERO;
            boolean lowDay = false;
            boolean dayCredit = !kind.extraPayCredit();
            // Step 9: the minimum-wage top-up, except for Piece Rate while its switch is Off. An Extra Pay credit's day
            // pay is the topped-up day too, but the top-up itself and its notes belong to the day credit.
            if (sp.low() && (type != PayStructureType.PIECE_RATE || settings.pieceRateTopUp())) {
                BigDecimal need = floor.multiply(BigDecimal.ONE.add(sp.basicLoad(), MC), MC).subtract(earning, MC);
                if (need.compareTo(EPSILON) > 0) {
                    // TODO(1b-question): the exact top-up formula (and whether it is its own line) is on the CA list
                    // (Q2; mockup note "exact top-up formula: CA to confirm"); copied from the mockup.
                    sp = split(earning.add(need, MC), basicC, balC);
                    if (dayCredit) {
                        topUp = need;
                        notes.add(new Note(NoteKind.WARN, "The pay rate can’t cover minimum wage, so a Minimum-wage"
                                + " top-up of " + PayText.inr(need) + " is added and billed to the company, and the"
                                + " vacancy shows on the minimum-wage report (exact top-up formula: CA to confirm)."));
                    }
                }
            } else if (sp.low() && dayCredit) {
                lowDay = true;
                notes.add(new Note(NoteKind.WARN, "Low-earning day (§2.2): Basic is squeezed to "
                        + PayText.inr(sp.amounts().get(basicC.componentId())) + " so that Basic + inside Benefits fit"
                        + " inside " + PayText.inr(earning) + ", and allowances get 0. Piece Rate gets no top-up while"
                        + " the switch is Off (§8), so this day goes on the “below minimum wage” list for the RM."));
            }

            Map<UUID, BigDecimal> amt = sp.amounts();
            if (dayCredit) {
                for (ComponentSpec c : breakup) {
                    push(c, PaySection.PAY_RATE_BREAKUP, amountOf(amt, c), formula(c), true, false);
                }
                for (ComponentSpec b : inside) {
                    push(b, PaySection.BENEFITS, amountOf(amt, b), formula(b), true, false);
                }
                payExtraPay(extra);
                if (nights > 0 && extra.stream().noneMatch(c -> c.kind() == ComponentKind.NIGHT_ALLOWANCE)) {
                    notes.add(new Note(NoteKind.NOTE, "Night shift, but this Pay Structure has no active Night"
                            + " Allowance."));
                }
            } else {
                // Steps 3-6 are skipped: the split only gives the day pay this credit's Extra Pay is worked out on.
                dayPay = amt;
                payEventExtraPay(extra);
                earning = sum(lines.stream().map(WorkLine::amount).toList());
            }
            payExtraPayParts();
            payOnTopBenefits(onTop, earning);
            for (UUID id : cappedIds) {
                notes.add(new Note(NoteKind.NOTE, nameOf(id) + ": the government ceiling caps the base at "
                        + PayText.inr(capThis) + "."));
            }

            // Step 11: statutory. One base per category = its ticked lines + the 50% add-back.
            BigDecimal total = sum(lines.stream().map(WorkLine::amount).toList());
            BigDecimal wages = sum(lines.stream().filter(l -> l.component().countsAsWages()).map(WorkLine::amount).toList());
            BigDecimal nonWage = total.subtract(wages, MC);
            // Spec §2.5: overtime is "a separate lump-sum credit, no component split, no statutory step at all"
            // (today's credits do the same), so an overtime credit gets no add-back; only a line ticked for a category
            // can bring statutory to it. Whether the 50% rule should rather work per month is CA list item 8.
            BigDecimal addBack = total.signum() > 0 && kind != CreditKind.OVERTIME
                    ? nonWage.subtract(total.divide(TWO, MC), MC).max(BigDecimal.ZERO)
                    : BigDecimal.ZERO;
            if (addBack.compareTo(NOTE_EPSILON) > 0) {
                BigDecimal nonWagePercent = nonWage.multiply(HUNDRED, MC).divide(total, MC);
                notes.add(new Note(NoteKind.NOTE, "50% rule (§2.4): the non-wage part is "
                        + PayText.num(nonWagePercent, 1) + "% of " + PayText.inr(total) + ", so "
                        + PayText.inr(addBack) + " is added back to every statutory base automatically. CA to confirm."));
            }
            List<WorkRow> statRows = statutory(addBack);

            // Steps 12-13: the wallet, the funds and the company bill.
            BenefitPayout payout = payout();
            // TODO(1b-question): whether a Salary Other Benefit also goes to a fund, and how funds pay out, are open
            // (design Q6, O6); the mockup sends every Benefits line to the fund when the setting says so. Copied.
            BigDecimal fund = payout == BenefitPayout.INTO_FUND
                    ? sum(lines.stream().filter(l -> l.section() == PaySection.BENEFITS).map(WorkLine::amount).toList())
                    : BigDecimal.ZERO;
            BigDecimal workerStat = sum(statRows.stream().filter(r -> r.row.paidBy() == PaidBy.WORKER).map(r -> r.amount).toList());
            BigDecimal companyStat = sum(statRows.stream().filter(r -> r.row.paidBy() == PaidBy.COMPANY).map(r -> r.amount).toList());
            BigDecimal wallet = total.subtract(workerStat, MC).subtract(fund, MC);
            BigDecimal company = total.add(companyStat, MC);
            BigDecimal fee = total.multiply(settings.serviceFeePercent(), MC).divide(HUNDRED, MC);
            BigDecimal beforeGst = company.add(fee, MC);
            BigDecimal gst = beforeGst.multiply(settings.gstPercent(), MC).divide(HUNDRED, MC);
            BigDecimal grand = beforeGst.add(gst, MC);
            Totals totals = new Totals(q(total), q(wages), q(addBack), q(workerStat), q(companyStat), q(fund),
                    q(wallet), q(company), q(fee), q(beforeGst), q(gst), q(grand));

            Overtime overtime = overtime(extra);
            List<EventRow> eventRows = eventRows(extra);
            List<Line> outLines = lines.stream().map(l -> l.toLine(payout)).toList();
            List<StatutoryRow> outRows = statRows.stream().map(WorkRow::toRow).toList();
            return new PayResult(null, q(earning), q(floor), q(topUp), lowDay, belowZero, payout, outLines, outRows,
                    totals, overtime, eventRows, notes);
        }

        /**
         * Steps 3-6 in one pass (mockup {@code split} 626-643): Basic (never below the floor), then the allowances in
         * display order; each row reserves its amount × (1 + load), so its Included benefits always fit inside the
         * rate, and the balance gets whatever is left. This is spec §2.2 (Basic = E ÷ (1 + bonus% + EL%)) for any
         * number of rows and benefits.
         */
        private Split split(BigDecimal eEff, ComponentSpec basicC, ComponentSpec balC) {
            Map<UUID, BigDecimal> amt = new HashMap<>();
            BigDecimal left = eEff;
            boolean low = false;
            BigDecimal lb = load.get(basicC.componentId());
            BigDecimal basicFactor = BigDecimal.ONE.add(lb, MC);
            BigDecimal basic = eEff.multiply(val(basicC), MC).divide(HUNDRED, MC);
            if (floor.compareTo(basic) > 0) {
                basic = floor;
            }
            if (basic.multiply(basicFactor, MC).compareTo(left.add(EPSILON, MC)) > 0) {
                basic = left.divide(basicFactor, MC).max(BigDecimal.ZERO);
                low = true;
            }
            amt.put(basicC.componentId(), basic);
            left = left.subtract(basic.multiply(basicFactor, MC), MC);
            for (ComponentSpec c : breakup) {
                if (c.kind() != ComponentKind.ALLOWANCE) {
                    continue;
                }
                BigDecimal want = c.method() == CalculationMethod.PCT_OF_PAY_RATE
                        ? eEff.multiply(val(c), MC).divide(HUNDRED, MC)
                        : sumOf(amt, c.baseComponentIds()).multiply(val(c), MC).divide(HUNDRED, MC);
                BigDecimal factor = BigDecimal.ONE.add(load.get(c.componentId()), MC);
                BigDecimal a = want.min(left.divide(factor, MC)).max(BigDecimal.ZERO);
                amt.put(c.componentId(), a);
                left = left.subtract(a.multiply(factor, MC), MC);
            }
            for (ComponentSpec b : inside) {
                BigDecimal a = BigDecimal.ZERO;
                if (isPct(b)) {
                    List<UUID> onBreakup = b.baseComponentIds().stream().filter(breakupIds::contains).toList();
                    a = capped(b, sumOf(amt, onBreakup)).multiply(val(b), MC).divide(HUNDRED, MC);
                }
                amt.put(b.componentId(), a);
            }
            BigDecimal rest = eEff;
            for (ComponentSpec c : breakup) {
                if (c != balC) {
                    rest = rest.subtract(amountOf(amt, c), MC);
                }
            }
            for (ComponentSpec b : inside) {
                rest = rest.subtract(amountOf(amt, b), MC);
            }
            amt.put(balC.componentId(), rest.max(BigDecimal.ZERO));
            return new Split(amt, low, lb);
        }

        /**
         * Step 7: Extra Pay. One rule for every item: "when event X happens, pay every active Extra Pay item set to
         * X". The sample carries the worked shift(s) and, when ticked, as many night shifts; week-off work,
         * festivals, overtime and late cancellations are their own credits, shown in the event rows instead.
         */
        private void payExtraPay(List<ComponentSpec> extra) {
            for (ComponentSpec c : extra) {
                PayEvent event = PayUnits.eventOf(c);
                int count = event == PayEvent.EVERY_SHIFT ? shifts : event == PayEvent.NIGHT_SHIFT ? nights : 0;
                if (count <= 0) {
                    continue;
                }
                BigDecimal amount = extraAmount(c, sumOf(byId, c.baseComponentIds()), count);
                String text = formula(c);
                if (count != 1) {
                    text = PayFormulaText.withEventCount(text, count, event);
                }
                push(c, PaySection.EXTRA_PAY, amount, text, false, false);
            }
        }

        /**
         * Step 7 for an Extra Pay credit: every active Extra Pay item set to the credit's own event, on the day pay
         * ({@link #dayPay}), exactly as the "Paid per event" table shows it (plan Example 13). Overtime Pay = one hour's
         * pay × the approved hours; Festival Pay = (multiplier − 1) × day pay, because the worker already gets the
         * day's own credit (plan Example 8: "2 days in total, never 3"); every other item pays one event.
         */
        private void payEventExtraPay(List<ComponentSpec> extra) {
            PayEvent event = kind.event();
            for (ComponentSpec c : extra) {
                if (PayUnits.eventOf(c) != event) {
                    continue;
                }
                BigDecimal amount;
                String text;
                switch (c.kind()) {
                    case OVERTIME_PAY -> {
                        BigDecimal perHour = perHour(c);
                        amount = perHour.multiply(credit.overtimeHours(), MC);
                        text = PayFormulaText.overtimeCreditText(val(c),
                                PayFormulaText.baseText(c.baseComponentIds(), spec), perHour, credit.overtimeHours());
                    }
                    case FESTIVAL_PAY -> {
                        amount = festivalPay(c);
                        text = PayFormulaText.festivalHow(val(c)) + " (" + PayFormulaText.baseText(c.baseComponentIds(),
                                spec) + ")";
                    }
                    default -> {
                        amount = extraAmount(c, sumOf(dayBase(), c.baseComponentIds()), 1);
                        text = formula(c);
                    }
                }
                push(c, PaySection.EXTRA_PAY, amount, text, false, false);
            }
        }

        /** Festival Pay for one worked festival: (multiplier − 1) × day pay ÷ the day divisor. */
        private BigDecimal festivalPay(ComponentSpec c) {
            return val(c).subtract(BigDecimal.ONE, MC)
                    .multiply(sumOf(dayBase(), c.baseComponentIds()), MC).divide(dayDivisor(), MC);
        }

        /**
         * Decision F (plan §18 F): an Included benefit whose base holds Extra Pay paid in this credit gets that part
         * on top, as a second line, because Extra Pay is never part of the pay rate.
         */
        private void payExtraPayParts() {
            Set<UUID> extraLineIds = new LinkedHashSet<>();
            lines.stream().filter(l -> l.section() == PaySection.EXTRA_PAY)
                    .forEach(l -> extraLineIds.add(l.component().componentId()));
            for (ComponentSpec b : inside) {
                if (!isPct(b)) {
                    continue;
                }
                List<UUID> ids = PayFormulaText.inCalculationOrder(b.baseComponentIds(), spec).stream()
                        .filter(extraLineIds::contains).toList();
                BigDecimal extraBase = sumOf(byId, ids);
                if (extraBase.compareTo(EPSILON) > 0) {
                    // TODO(1b-question): the Extra Pay part is never capped by the government ceiling (design O7,
                    // mockup-engine D5); copied from the mockup.
                    push(b, PaySection.BENEFITS, extraBase.multiply(val(b), MC).divide(HUNDRED, MC),
                            PayFormulaText.extraPayPartText(val(b), ids, spec), false, true);
                }
            }
        }

        /**
         * Step 8: the Not-included benefits, on top. A % works on its base as paid so far in this credit; Days of Pay
         * on the original earning; a Flat Amount is in the pay rate's own unit (Salary per month, Daily per day,
         * Hourly × paid hours, Piece Rate × pieces). A Salary day pays its share of a monthly Flat Amount
         * (÷ days in month), so a full month pays it once.
         *
         * <p>An Extra Pay credit has no pay-rate units and no day earning of its own, so only a % benefit whose base
         * holds the paid Extra Pay pays on it, and benefits that come to ₹0 get no line.</p>
         */
        private void payOnTopBenefits(List<ComponentSpec> onTop, BigDecimal earning) {
            boolean extraPayCredit = kind.extraPayCredit();
            for (ComponentSpec b : onTop) {
                BigDecimal a = BigDecimal.ZERO;
                if (isPct(b)) {
                    a = capped(b, sumOf(byId, b.baseComponentIds())).multiply(val(b), MC).divide(HUNDRED, MC);
                } else if (extraPayCredit) {
                    // TODO(1d-question): Days of Pay and Flat Amount pay nothing on an Extra Pay credit (they are per
                    // pay-rate unit and per employed day); plan §18 AG.
                    continue;
                } else if (b.method() == CalculationMethod.DAYS_OF_PAY) {
                    // TODO(1b-question): Days of Pay uses the earning BEFORE any top-up, and also applies to day
                    // credits (mockup-engine D2, D7); copied from the mockup.
                    a = val(b).multiply(earning, MC).divide(dim, MC);
                } else if (b.method() == CalculationMethod.FLAT_AMOUNT) {
                    a = flatAmount(b);
                }
                if (extraPayCredit && a.abs().compareTo(EPSILON) <= 0) {
                    continue;
                }
                push(b, PaySection.BENEFITS, a, formula(b), false, false);
            }
        }

        /**
         * A Flat Amount benefit × the pay rate's units in this credit: Hourly per paid hour worked (the shift's paid
         * hours × the share, plan §18 AJ-8), Piece Rate per unit, Daily per day and Salary per month spread over the
         * days. A Daily or Salary part day gets the whole day's amount (plan §18 AM-6, for review).
         */
        private BigDecimal flatAmount(ComponentSpec b) {
            return switch (type) {
                case HOURLY -> val(b).multiply(hours, MC).multiply(share, MC);
                case PIECE_RATE -> val(b).multiply(credit.units(), MC);
                case DAILY -> val(b);
                // TODO(1d-question): a monthly Flat Amount is spread over the Salary days, so absences cut it pro rata;
                // plan §18 AG.
                case SALARY -> kind == CreditKind.SALARY_MONTH ? val(b) : val(b).divide(dim, MC);
            };
        }

        /**
         * Step 11 per category, in the law's order (mockup L707-731): skip a category inactive in law; note one that is
         * switched off here or that the worker is not eligible for; otherwise every active row = base × rate ÷ 100,
         * then the age move (EPS from 58 → Employer EPF), then the wage-ceiling cap (Employee PF).
         */
        private List<WorkRow> statutory(BigDecimal addBack) {
            List<WorkRow> all = new ArrayList<>();
            for (StatutoryLaw.Category cat : law.categories()) {
                if (!cat.activeInLaw()) {
                    continue;
                }
                if (!cat.enabledHere()) {
                    notes.add(new Note(NoteKind.NOTE, cat.name() + " is switched off for this vacancy type."));
                    continue;
                }
                if (cat.eligibilityRule() == EligibilityRule.WAGE_LIMIT
                        && credit.notEligibleCategoryIds().contains(cat.id())) {
                    // Design D13 / R3: the mockup's ESIC text, generalised to any wage-limit category.
                    notes.add(new Note(NoteKind.NOTE, cat.name() + ": the worker is not eligible this "
                            + periodWord(cat.eligibilityPeriod()) + ", so there is no " + cat.name() + "."));
                    continue;
                }
                BigDecimal base = sum(lines.stream()
                        .filter(l -> l.component().statutoryCategoryIds().contains(cat.id()))
                        .map(WorkLine::amount).toList());
                if (cat.applyFiftyPercentRule()) {
                    base = base.add(addBack, MC);
                }
                List<WorkRow> rows = new ArrayList<>();
                for (StatutoryLaw.Row r : cat.rows()) {
                    if (r.active()) {
                        rows.add(new WorkRow(cat, r, base, base.multiply(r.ratePercent(), MC).divide(HUNDRED, MC)));
                    }
                }
                moveAtAge(cat, rows);
                capAtCeiling(rows);
                all.addAll(rows);
            }
            return all;
        }

        /**
         * The age rule (mockup L715-721): from {@code stopAtAge} the row's amount moves to another row. The credit's
         * age is already the age for this rule on the credit date ({@link StatutoryAge#forRules}).
         */
        private void moveAtAge(StatutoryLaw.Category cat, List<WorkRow> rows) {
            for (WorkRow r : rows) {
                Integer age = r.row.stopAtAge();
                if (age == null || age <= 0 || credit.workerAge() < age) {
                    continue;
                }
                WorkRow target = rows.stream()
                        .filter(x -> x.row.componentId().equals(r.row.moveToComponentId()))
                        .findFirst().orElse(null);
                if (target != null) {
                    target.amount = target.amount.add(r.amount, MC);
                    target.note = "includes " + r.row.name() + " (worker is " + age + "+)";
                }
                r.note = "worker is " + age + "+: moved to " + rowName(cat, r.row.moveToComponentId());
                r.amount = BigDecimal.ZERO;
            }
        }

        /**
         * The wage-ceiling cap (mockup L722-729, spec §3.3): a row with a ceiling pays at most {@link #monthlyCap} a
         * month, less what that row already took this month for this worker (all companies: the worker's running
         * total, plan §9.5). Try it passes its "Employee PF already this month" for the Worker rows only.
         */
        private void capAtCeiling(List<WorkRow> rows) {
            for (WorkRow r : rows) {
                BigDecimal ceiling = r.row.wageCeiling();
                if (ceiling == null || ceiling.signum() == 0) {
                    continue;
                }
                BigDecimal maxAmount = monthlyCap(ceiling, r.row.ratePercent());
                BigDecimal already = credit.alreadyThisMonth(r.row.componentId());
                BigDecimal headroom = maxAmount.subtract(already, MC).max(BigDecimal.ZERO);
                if (r.amount.compareTo(headroom.add(EPSILON, MC)) > 0) {
                    r.note = "capped: " + PayText.inr(already) + " already this month (all companies), max "
                            + PayText.inr(maxAmount) + " a month";
                    r.amount = headroom;
                }
            }
        }

        /**
         * Overtime per hour (mockup L747-758): the base's hourly rate × the multiple. A Salary day is
         * {@code base ÷ days in month}, split over the normal working hours; a day credit is split over its paid
         * hours.
         */
        private Overtime overtime(List<ComponentSpec> extra) {
            ComponentSpec ot = first(extra, ComponentKind.OVERTIME_PAY);
            return ot == null ? null : overtimeOf(ot);
        }

        private Overtime overtimeOf(ComponentSpec ot) {
            int after = ot.startsAfter() != null ? ot.startsAfter().defaultHours() : 1;
            return new Overtime(ot.componentId(), q(perHour(ot)), val(ot),
                    PayFormulaText.baseText(ot.baseComponentIds(), spec), after);
        }

        /**
         * One overtime hour's pay, exact (rounded only where it is output): Try it's Salary month ÷ (days in month ×
         * normal hours); a Salary day ÷ normal hours; a Daily, Hourly or Piece Rate day ÷ its paid hours. A part day's
         * base is its share of the whole day's, so it is divided by the share too: the hour's pay never depends on how
         * much of the shift the worker was present for (an overtime credit's share is 1 anyway). Piece Rate's earning
         * is not scaled, so neither is its divisor; a share of 0 (only Piece Rate in real payroll) divides by the hours.
         */
        private BigDecimal perHour(ComponentSpec ot) {
            BigDecimal amount = sumOf(dayBase(), ot.baseComponentIds()).multiply(val(ot), MC);
            if (kind == CreditKind.SALARY_MONTH) {
                return amount.divide(dim.multiply(settings.normalHours(), MC), MC);
            }
            BigDecimal dayHours = type == PayStructureType.SALARY ? settings.normalHours() : hours;
            boolean earningScaled = type != PayStructureType.PIECE_RATE && share.signum() > 0;
            return amount.divide(earningScaled ? dayHours.multiply(share, MC) : dayHours, MC);
        }

        /**
         * What each active Extra Pay item pays per event (mockup {@code eventPayRows} 774-788), worked out on this
         * sample's day, so it always matches payroll. Each amount is checked for {@link #belowZero} while it is
         * still exact, then rounded once.
         */
        private List<EventRow> eventRows(List<ComponentSpec> extra) {
            List<EventRow> rows = new ArrayList<>();
            for (ComponentSpec c : extra) {
                PayEvent event = PayUnits.eventOf(c);
                BigDecimal amount;
                String how;
                switch (c.kind()) {
                    case OVERTIME_PAY -> {
                        Overtime o = overtimeOf(c);
                        // The exact amount (o.perHour() is already rounded); rounding it below gives o.perHour().
                        amount = perHour(c);
                        how = PayFormulaText.overtimeHow(o.multiplier(), o.baseNames(), o.startsAfterHours());
                    }
                    case CANCELLATION_COMPENSATION -> {
                        amount = null;
                        how = PayFormulaText.CANCELLATION_HOW;
                    }
                    case FESTIVAL_PAY -> {
                        // The worker already gets the day's own pay, so the festival pays (multiplier − 1) × day pay.
                        amount = festivalPay(c);
                        how = PayFormulaText.festivalHow(val(c));
                    }
                    default -> {
                        // TODO(1b-question): the day pay of Week-off / Festival on Hourly and Piece Rate is this one
                        // sample credit's pay (design Q5); copied from the mockup.
                        amount = extraAmount(c, sumOf(dayBase(), c.baseComponentIds()), 1);
                        how = formula(c);
                    }
                }
                boolean inSample = event == PayEvent.EVERY_SHIFT || event == PayEvent.NIGHT_SHIFT;
                checkSign(amount);
                rows.add(new EventRow(c.componentId(), c.name(), event, inSample, q(amount), how));
            }
            return rows;
        }

        /**
         * What {@code count} events pay for one Extra Pay item (mockup {@code extraOne} L579 × count): Flat = ₹ per
         * event; Multiple of Rate = N × day pay; a % = % of day pay. A Salary day pay is the base ÷ days in month;
         * the division comes last so nothing is rounded early.
         */
        private BigDecimal extraAmount(ComponentSpec c, BigDecimal base, int count) {
            BigDecimal v = val(c);
            BigDecimal n = BigDecimal.valueOf(count);
            if (c.method() == CalculationMethod.FLAT_AMOUNT) {
                return v.multiply(n, MC);
            }
            if (c.method() == CalculationMethod.MULTIPLE_OF_RATE) {
                return v.multiply(base, MC).multiply(n, MC).divide(dayDivisor(), MC);
            }
            return base.multiply(v, MC).multiply(n, MC).divide(HUNDRED.multiply(dayDivisor(), MC), MC);
        }

        /**
         * Try it's Salary month is a month, so one day's pay is the month's base ÷ days in month; every other credit's
         * split is already one day (a Salary day is salary ÷ days in month).
         */
        private BigDecimal dayDivisor() {
            return kind == CreditKind.SALARY_MONTH ? dim : BigDecimal.ONE;
        }

        /** The day pay that Extra Pay is worked out on: an Extra Pay credit's {@link #dayPay}, else what is paid. */
        private Map<UUID, BigDecimal> dayBase() {
            return dayPay != null ? dayPay : byId;
        }

        /** Mockup {@code capped}: the government ceiling, only on a Statutory Bonus with the tick. */
        private BigDecimal capped(ComponentSpec b, BigDecimal base) {
            if (b.kind() == ComponentKind.STATUTORY_BONUS && b.applyBonusCeiling()
                    && base.compareTo(capThis.add(EPSILON, MC)) > 0) {
                cappedIds.add(b.componentId());
                return capThis;
            }
            return base;
        }

        /** Every earning line goes through here, so here is where its exact amount is checked for D10. */
        private void push(ComponentSpec c, PaySection section, BigDecimal amount, String formulaText,
                          boolean insidePayRate, boolean extraPayPart) {
            lines.add(new WorkLine(c, section, amount, formulaText, insidePayRate, extraPayPart));
            byId.merge(c.componentId(), amount, (a, b) -> a.add(b, MC));
            checkSign(amount);
        }

        /** Design D10: an exact amount below −1E-9 sets {@link #belowZero}; {@code null} (no amount) never does. */
        private void checkSign(BigDecimal amount) {
            if (amount != null && amount.compareTo(BELOW_ZERO) < 0) {
                belowZero = true;
            }
        }

        /** Mockup {@code val}: the company's choice when there is one, else the component's value (none = 0). */
        private BigDecimal val(ComponentSpec c) {
            BigDecimal chosen = companyValues.get(c.componentId());
            if (chosen != null) {
                return chosen;
            }
            return c.value() != null ? c.value() : BigDecimal.ZERO;
        }

        /** The line's formula with the value actually used (mockup L661). */
        private String formula(ComponentSpec c) {
            return PayFormulaText.formulaText(c, val(c), spec, settings.bonusCeiling());
        }

        private BenefitPayout payout() {
            return type == PayStructureType.SALARY ? settings.salaryPayout() : settings.otherPayout();
        }

        private String nameOf(UUID id) {
            return spec.byId(id).map(ComponentSpec::name).orElse(PayFormulaText.MISSING_COMPONENT);
        }

        private PayResult errorResult(String error, BigDecimal earning) {
            BigDecimal zero = q(BigDecimal.ZERO);
            Totals zeros = new Totals(zero, zero, zero, zero, zero, zero, zero, zero, zero, zero, zero, zero);
            return new PayResult(error, q(earning), q(floor), zero, false, false, payout(), List.of(), List.of(),
                    zeros, null, List.of(), List.of());
        }
    }

    /** The result of one split: the amount per component id, whether Basic had to be squeezed, and Basic's load. */
    private record Split(Map<UUID, BigDecimal> amounts, boolean low, BigDecimal basicLoad) {
    }

    /** An earning line while it is being worked out (amount unrounded). */
    private record WorkLine(ComponentSpec component, PaySection section, BigDecimal amount, String formulaText,
                            boolean insidePayRate, boolean extraPayPart) {

        Line toLine(BenefitPayout payout) {
            PayDestination goesTo = section == PaySection.BENEFITS && payout == BenefitPayout.INTO_FUND
                    ? PayDestination.FUND
                    : PayDestination.WALLET;
            return new Line(component.componentId(), component.name(), component.payslipName(), section,
                    component.kind(), q(amount), formulaText, insidePayRate, component.countsAsWages(), goesTo,
                    extraPayPart);
        }
    }

    /** A statutory row while it is being worked out: the age move and the cap change its amount and note. */
    private static final class WorkRow {

        private final StatutoryLaw.Category category;
        private final StatutoryLaw.Row row;
        private final BigDecimal base;
        private BigDecimal amount;
        private String note;

        WorkRow(StatutoryLaw.Category category, StatutoryLaw.Row row, BigDecimal base, BigDecimal amount) {
            this.category = category;
            this.row = row;
            this.base = base;
            this.amount = amount;
        }

        StatutoryRow toRow() {
            return new StatutoryRow(category.id(), category.code(), category.name(), row.componentId(), row.name(),
                    row.paidBy(), q(base), row.ratePercent(), q(amount), note);
        }
    }

    private static List<ComponentSpec> active(List<ComponentSpec> components) {
        return components.stream().filter(ComponentSpec::active).toList();
    }

    private static ComponentSpec first(List<ComponentSpec> components, ComponentKind kind) {
        return components.stream().filter(c -> c.kind() == kind).findFirst().orElse(null);
    }

    /** Mockup {@code isPct}: only "% of Other Components" counts (an Included benefit may use nothing else). */
    private static boolean isPct(ComponentSpec c) {
        return c.method() == CalculationMethod.PCT_OF_COMPONENTS;
    }

    private static String methodLabel(ComponentSpec c) {
        return c.method() == null ? PayFormulaText.NONE : c.method().label();
    }

    private static BigDecimal amountOf(Map<UUID, BigDecimal> amounts, ComponentSpec c) {
        return amounts.getOrDefault(c.componentId(), BigDecimal.ZERO);
    }

    /** The sum of these ids' amounts; an id with no amount (inactive, not paid, not in the version) counts as 0. */
    private static BigDecimal sumOf(Map<UUID, BigDecimal> amounts, Collection<UUID> ids) {
        BigDecimal total = BigDecimal.ZERO;
        for (UUID id : ids) {
            total = total.add(amounts.getOrDefault(id, BigDecimal.ZERO), MC);
        }
        return total;
    }

    private static BigDecimal sum(List<BigDecimal> amounts) {
        BigDecimal total = BigDecimal.ZERO;
        for (BigDecimal amount : amounts) {
            total = total.add(amount, MC);
        }
        return total;
    }

    /** The statutory row's name for the age note; the mockup stores the target's name, the law stores its id. */
    private static String rowName(StatutoryLaw.Category cat, UUID componentId) {
        return cat.rows().stream().filter(r -> r.componentId().equals(componentId)).map(StatutoryLaw.Row::name)
                .findFirst().orElse(PayFormulaText.NONE);
    }

    private static String periodWord(EligibilityPeriod period) {
        return switch (period) {
            case MONTH -> "month";
            case HALF_YEAR -> "half-year";
        };
    }

    /** One money output: 6 decimals, HALF_UP, once, at the end (D12). */
    private static BigDecimal q(BigDecimal amount) {
        return amount == null ? null : amount.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }
}
