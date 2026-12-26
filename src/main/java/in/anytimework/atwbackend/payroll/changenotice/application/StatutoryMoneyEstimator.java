package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository.CategoryBase;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository.ComponentMoney;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.statutory.application.StatutorySnapshot;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponent;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponentRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * A statutory change's money for one month (payroll redesign step 2d, owner decision Q4 of 26 Dec 2026, "exact where
 * cheap"): last month's statutory lines of the category, worked out once at the rows of the version the change follows
 * ({@code previous}) and once at the proposal's. The statutory preview shows the difference; nothing is saved.
 *
 * <p><b>Where it starts.</b> The last full calendar month before today (IST): over that month's credits that aren't
 * FORFEITED (every credit type), what the category's lines added up to per statutory row, payer and rate row, with the
 * rate row's rate (the row's rate in the law version in force on the lines' days); plus the category base: over those
 * credits, each one's largest CALCULATED base on the category's rows, added up. A late notice's ARREARS lines are left
 * out: each only lifts the rate of a base the day's own lines already carry, and that base is priced at the rates
 * below anyway.</p>
 *
 * <p><b>A row's amount at a rate</b> comes from its lines: each group of lines worked out at one rate row gives its
 * amount × that rate ÷ the rate it was worked out at. The month's own bases, wage ceiling cuts and age moves carry
 * over, whichever law version priced the lines: it need not be {@code previous}, because a later version may have
 * started since last month or may start before the change. A group worked out at 0% has no amount to scale: its
 * credits' base in the category (the bases of its CALCULATED lines) × the rate ÷ 100 stands in, without the row's own
 * wage ceiling or age limit (a note says so).</p>
 *
 * <p><b>What changes</b>, row by row (matched by the row's identity, the component id): the row's amount at its rate in
 * {@code previous} leaves the side that pays it there, and its amount at its proposed rate lands on the side the
 * proposal names. With the same Paid by, that side changes by the difference; with Paid by changed, the old side loses
 * the first amount and the new side gets the second. A row that is off (or missing) on one side has no amount on that
 * side.</p>
 * <ul>
 *   <li>active before and after: as above. A row whose rate or payer changes but that has no line last month (while the
 *       category has some) isn't worked out: a note names it.</li>
 *   <li>active before, off (or left out) after: its side loses its amount at the rate before (a row with no line last
 *       month while the category has some: nothing, and a note names it).</li>
 *   <li>off or new before, active after: with lines last month (an older version had it on), its amount at the new
 *       rate; with none, its new rate of the category base, without the row's own wage ceiling or age limit (a note
 *       says so).</li>
 *   <li>the category switched off: every row active before loses its amount at the rate before, as if switched off.
 *       Switched on from off: it isn't estimated (a note says so).</li>
 *   <li>a change of a wage ceiling, an age limit ("stop at age"), the row an age limit moves to, the rounding, the
 *       eligibility rule, the wage limit, the eligibility period or the 50% rule isn't worked out: each one gives a
 *       note naming it.</li>
 * </ul>
 * <p>When the category has no line at all last month, every row's amount is 0 and no row gets a "no line" note: a month
 * like last month changes by nothing. The worker side is the workers' statutory deductions, the company side the
 * companies' statutory cost; each is added up unrounded and rounded to 2 decimals (HALF_UP) at the end.</p>
 */
@Component
public class StatutoryMoneyEstimator {

    static final String NO_EARLIER_VERSION = "There is no earlier version to compare with, so no money is worked out.";
    static final String SWITCHED_ON = "The category is off before this change, so last month has no lines to start"
            + " from: what switching it on costs isn't in this figure.";
    static final String ELIGIBILITY_RULE = "An eligibility rule change isn't in this figure.";
    static final String WAGE_LIMIT = "A wage limit change isn't in this figure.";
    static final String ELIGIBILITY_PERIOD = "An eligibility period change isn't in this figure.";
    static final String FIFTY_PERCENT_RULE = "A change to the 50% rule isn't in this figure.";

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final StatutoryComponentRepository components;
    private final PayrollCreditStatutoryRepository lines;
    private final Clock clock;

    public StatutoryMoneyEstimator(StatutoryComponentRepository components, PayrollCreditStatutoryRepository lines,
                                   Clock clock) {
        this.components = components;
        this.lines = lines;
        this.clock = clock;
    }

    /**
     * The monthly money of changing the category from {@code previous} to {@code proposed}, worked out from last
     * month's credits.
     *
     * @param previous the version the change follows; {@code null} when there is none (then no money is worked out)
     * @param proposed the proposed rules and rows
     */
    @Transactional(readOnly = true)
    public ChangeImpactView.StatutoryMoney estimate(UUID categoryId, StatutorySnapshot previous,
                                                    StatutorySnapshot proposed) {
        Objects.requireNonNull(categoryId, "categoryId");
        Objects.requireNonNull(proposed, "proposed");
        YearMonth basedOn = YearMonth.now(clock).minusMonths(1);
        LocalDate from = basedOn.atDay(1);
        LocalDate to = basedOn.atEndOfMonth();
        if (previous == null) {
            return new ChangeImpactView.StatutoryMoney(basedOn, from, to, 0, money(BigDecimal.ZERO),
                    money(BigDecimal.ZERO), List.of(NO_EARLIER_VERSION));
        }

        List<UUID> componentIds = components.findByStatutoryCategoryId(categoryId).stream()
                .map(StatutoryComponent::getId).toList();
        List<ComponentMoney> lastMonth = componentIds.isEmpty() ? List.of()
                : lines.sumByComponentAndPayer(componentIds, from, to);
        CategoryBase base = componentIds.isEmpty() ? null : lines.sumCategoryBase(componentIds, from, to);
        int credits = base == null || base.getCredits() == null ? 0 : base.getCredits().intValue();
        BigDecimal categoryBase = base == null || base.getCategoryBase() == null ? BigDecimal.ZERO
                : base.getCategoryBase();

        Change change = new Change(lastMonth, categoryBase);
        change.work(previous, proposed);
        return new ChangeImpactView.StatutoryMoney(basedOn, from, to, credits, money(change.worker),
                money(change.company), List.copyOf(change.notEstimated));
    }

    /** The note for a row whose rate or payer changes but that has no line last month to work it out from. */
    static String noLinesNote(String rowName) {
        return PayText.cleanName(rowName) + ": no lines last month, so its change isn't in this figure.";
    }

    private static BigDecimal money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * A row's amount at one rate, unrounded, and whether part of it had to come from a base (a group of lines worked
     * out at 0%, with a rate above 0).
     */
    private record AtRate(BigDecimal amount, boolean fromBase) {
    }

    /** The two sides' changes, unrounded, and the notes, worked out from last month's sums. */
    private static final class Change {

        /** Last month's line groups (one per payer and rate row) of each statutory row. */
        private final Map<UUID, List<ComponentMoney>> lastMonthByRow = new HashMap<>();
        /** Whether the category has any line last month; without one, a row's missing lines say nothing. */
        private final boolean categoryHasLines;
        private final BigDecimal categoryBase;
        private final List<String> notEstimated = new ArrayList<>();
        private BigDecimal worker = BigDecimal.ZERO;
        private BigDecimal company = BigDecimal.ZERO;

        private Change(List<ComponentMoney> lastMonth, BigDecimal categoryBase) {
            this.categoryHasLines = !lastMonth.isEmpty();
            this.categoryBase = categoryBase;
            for (ComponentMoney group : lastMonth) {
                lastMonthByRow.computeIfAbsent(group.getStatutoryComponentId(), id -> new ArrayList<>()).add(group);
            }
        }

        private void work(StatutorySnapshot previous, StatutorySnapshot proposed) {
            if (!proposed.categoryActive()) {
                if (previous.categoryActive()) {
                    // The category is switched off: every row active before loses its amount.
                    for (StatutorySnapshot.Row old : previous.rows()) {
                        if (old.componentId() != null && old.active()) {
                            switchOff(old);
                        }
                    }
                }
                return;
            }
            if (!previous.categoryActive()) {
                notEstimated.add(SWITCHED_ON);
                return;
            }
            ruleNotes(previous, proposed);

            Map<UUID, StatutorySnapshot.Row> before = new HashMap<>();
            for (StatutorySnapshot.Row row : previous.rows()) {
                if (row.componentId() != null) {
                    before.put(row.componentId(), row);
                }
            }
            Set<UUID> listed = new HashSet<>();
            for (StatutorySnapshot.Row row : proposed.rows()) {
                StatutorySnapshot.Row old = row.componentId() == null ? null : before.get(row.componentId());
                if (row.componentId() != null) {
                    listed.add(row.componentId());
                }
                boolean wasActive = old != null && old.active();
                if (row.active() && wasActive) {
                    stayOn(old, row);
                    rowNotes(old, row);
                } else if (row.active()) {
                    switchOn(row);
                } else if (wasActive) {
                    switchOff(old);
                }
            }
            // A row of the version before that the proposal leaves out is gone: its amount goes.
            for (StatutorySnapshot.Row old : previous.rows()) {
                if (old.componentId() != null && old.active() && !listed.contains(old.componentId())) {
                    switchOff(old);
                }
            }
        }

        /**
         * A row active before and after: its amount at the rate before leaves the side that paid it, its amount at the
         * new rate lands on the side the proposal names. Nothing moves when neither the rate nor the payer changes (or
         * both rates are 0). A row with no line last month, while the category has some, can't be worked out: a note
         * names it.
         */
        private void stayOn(StatutorySnapshot.Row old, StatutorySnapshot.Row row) {
            if (!movesMoney(old, row)) {
                return;
            }
            List<ComponentMoney> groups = groupsOf(old.componentId());
            if (groups.isEmpty()) {
                if (categoryHasLines) {
                    notEstimated.add(noLinesNote(row.name()));
                }
                return;
            }
            AtRate before = at(groups, rate(old));
            AtRate after = at(groups, rate(row));
            add(old.paidBy(), before.amount().negate());
            add(row.paidBy(), after.amount());
            if (before.fromBase() || after.fromBase()) {
                notEstimated.add(baseNote(rate(row).signum() > 0 ? row : old));
            }
        }

        /**
         * A row switched on, or a new one, paid by its side: with lines last month (an older version had it on), its
         * amount at the new rate; with none, its new rate of the category base.
         */
        private void switchOn(StatutorySnapshot.Row row) {
            BigDecimal newRate = rate(row);
            if (newRate.signum() == 0) {
                return;
            }
            List<ComponentMoney> groups = row.componentId() == null ? List.of() : groupsOf(row.componentId());
            if (groups.isEmpty()) {
                add(row.paidBy(), categoryBase.multiply(newRate).divide(HUNDRED, PayCalculator.MC));
                notEstimated.add(baseNote(row));
                return;
            }
            AtRate after = at(groups, newRate);
            add(row.paidBy(), after.amount());
            if (after.fromBase()) {
                notEstimated.add(baseNote(row));
            }
        }

        /**
         * A row switched off, left out, or of a category switched off: its amount at the rate before leaves the side
         * that paid it. A row with no line last month, while the category has some, has nothing to take away: a note
         * names it.
         */
        private void switchOff(StatutorySnapshot.Row old) {
            BigDecimal oldRate = rate(old);
            if (oldRate.signum() == 0) {
                return;
            }
            List<ComponentMoney> groups = groupsOf(old.componentId());
            if (groups.isEmpty()) {
                if (categoryHasLines) {
                    notEstimated.add(noLinesNote(old.name()));
                }
                return;
            }
            AtRate before = at(groups, oldRate);
            add(old.paidBy(), before.amount().negate());
            if (before.fromBase()) {
                notEstimated.add(baseNote(old));
            }
        }

        /**
         * The row's lines at {@code ratePercent}: each group's amount × that rate ÷ the rate it was worked out at; a
         * group worked out at 0% (nothing to scale) gives its CALCULATED lines' bases × that rate ÷ 100 instead.
         */
        private static AtRate at(List<ComponentMoney> groups, BigDecimal ratePercent) {
            BigDecimal total = BigDecimal.ZERO;
            boolean fromBase = false;
            for (ComponentMoney group : groups) {
                BigDecimal lineRate = group.getRatePercent() == null ? BigDecimal.ZERO : group.getRatePercent();
                if (lineRate.signum() > 0) {
                    total = total.add(amount(group).multiply(ratePercent).divide(lineRate, PayCalculator.MC));
                } else {
                    total = total.add(base(group).multiply(ratePercent).divide(HUNDRED, PayCalculator.MC));
                    fromBase |= ratePercent.signum() > 0;
                }
            }
            return new AtRate(total, fromBase);
        }

        /** Whether going from {@code old} to {@code row} moves money: a rate or a payer changes, and a rate isn't 0. */
        private static boolean movesMoney(StatutorySnapshot.Row old, StatutorySnapshot.Row row) {
            BigDecimal before = rate(old);
            BigDecimal after = rate(row);
            if (before.signum() == 0 && after.signum() == 0) {
                return false;
            }
            return before.compareTo(after) != 0 || old.paidBy() != row.paidBy();
        }

        private void ruleNotes(StatutorySnapshot previous, StatutorySnapshot proposed) {
            if (previous.eligibilityRule() != proposed.eligibilityRule()) {
                notEstimated.add(ELIGIBILITY_RULE);
            }
            if (!sameAmount(previous.wageLimit(), proposed.wageLimit())) {
                notEstimated.add(WAGE_LIMIT);
            }
            if (previous.eligibilityPeriod() != proposed.eligibilityPeriod()) {
                notEstimated.add(ELIGIBILITY_PERIOD);
            }
            if (previous.applyFiftyPercentRule() != proposed.applyFiftyPercentRule()) {
                notEstimated.add(FIFTY_PERCENT_RULE);
            }
        }

        private void rowNotes(StatutorySnapshot.Row old, StatutorySnapshot.Row row) {
            String name = PayText.cleanName(row.name());
            if (!sameAmount(old.wageCeiling(), row.wageCeiling())) {
                notEstimated.add(name + ": a wage ceiling change isn't in this figure.");
            }
            if (!Objects.equals(old.stopAtAge(), row.stopAtAge())) {
                notEstimated.add(name + ": a stop-at-age change isn't in this figure.");
            }
            if (!Objects.equals(old.moveToComponentId(), row.moveToComponentId())) {
                notEstimated.add(name + ": a change of the row it moves to at that age isn't in this figure.");
            }
            if (old.rounding() != row.rounding()) {
                notEstimated.add(name + ": a rounding change isn't in this figure.");
            }
        }

        private static String baseNote(StatutorySnapshot.Row row) {
            return PayText.cleanName(row.name()) + " has no amount from last month to start from, so it is worked out"
                    + " as " + PayText.fmtv(rate(row)) + "% of each credit's base in this category, without the row's"
                    + " own wage ceiling or age limit.";
        }

        private List<ComponentMoney> groupsOf(UUID componentId) {
            return lastMonthByRow.getOrDefault(componentId, List.of());
        }

        private void add(PaidBy side, BigDecimal amount) {
            if (side == PaidBy.WORKER) {
                worker = worker.add(amount);
            } else {
                company = company.add(amount);
            }
        }

        private static BigDecimal amount(ComponentMoney group) {
            return group.getAmount() == null ? BigDecimal.ZERO : group.getAmount();
        }

        private static BigDecimal base(ComponentMoney group) {
            return group.getCalculatedBase() == null ? BigDecimal.ZERO : group.getCalculatedBase();
        }

        private static BigDecimal rate(StatutorySnapshot.Row row) {
            return row.ratePercent() == null ? BigDecimal.ZERO : row.ratePercent();
        }

        private static boolean sameAmount(BigDecimal a, BigDecimal b) {
            return a == null ? b == null : b != null && a.compareTo(b) == 0;
        }
    }
}
