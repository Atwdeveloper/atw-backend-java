package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Compares a late government notice with the version of its category it replaces (plan §18 AS-22; step 2a-3 AT-1,
 * AT-8, AT-9): is it only a rate change, and which rates change.
 *
 * <p><b>Why it matters.</b> Credits already made for a late notice's dates get automatic arrears only for a change of
 * rates: the saved base × (new rate − old rate) ÷ 100 (plan Example 9). Anything else that moves money (a ceiling, who
 * is eligible, the 50% rule, Paid by, a row added, removed or switched on or off, an age rule, rounding, the category
 * switched on or off) gets no automatic arrears; staff settle it by hand (CA list item 16). A row's name or report
 * field moves no money, so it is ignored (AT-8). The save warning, the arrears pass and the late-notices list all use
 * this one comparison, so they always agree.</p>
 *
 * <p>Plain Java: no Spring, no database, no clock.</p>
 */
public final class LateNoticeComparison {

    private LateNoticeComparison() {
    }

    /**
     * The comparison of a notice with the version it replaces.
     *
     * @param rateOnly    {@code true} when nothing that moves money changes except rates (also when nothing changes at
     *                    all, or only names and report fields)
     * @param reasons     what changes besides rates, one plain phrase each (e.g. "the wage ceiling of Employee PF
     *                    changed"); empty exactly when {@code rateOnly}
     * @param rateChanges the rows present in both whose rate changes, in display order; filled even when not
     *                    {@code rateOnly} (the save warning names them)
     */
    public record Result(boolean rateOnly, List<String> reasons, List<RateChange> rateChanges) {

        public Result {
            reasons = List.copyOf(reasons);
            rateChanges = List.copyOf(rateChanges);
        }
    }

    /**
     * One row whose rate changes.
     *
     * @param componentId    the row's identity (the same in both versions)
     * @param name           the row's name in the notice
     * @param paidBy         who pays the row in the notice
     * @param oldRateId      the row's rate row in the version replaced
     * @param newRateId      the row's rate row in the notice; {@code null} for a proposal not saved yet
     * @param oldRatePercent the rate in the version replaced
     * @param newRatePercent the rate in the notice
     */
    public record RateChange(UUID componentId, String name, PaidBy paidBy, UUID oldRateId, UUID newRateId,
                             BigDecimal oldRatePercent, BigDecimal newRatePercent) {
    }

    /**
     * Compares two saved versions of one category: the notice ({@code next}) with the version it replaces
     * ({@code previous}).
     */
    public static Result compare(StatutoryVersionView previous, StatutoryVersionView next) {
        Objects.requireNonNull(previous, "previous");
        Objects.requireNonNull(next, "next");
        return compare(Side.of(previous), Side.of(next));
    }

    /**
     * Compares a proposed version that isn't saved yet (the save warning, plan §18 AT-9) with the saved version it
     * would replace. A proposed row without a component id is a new row; proposed rows have no rate row id yet.
     */
    public static Result compare(StatutoryVersionView previous, StatutorySnapshot proposal) {
        Objects.requireNonNull(previous, "previous");
        Objects.requireNonNull(proposal, "proposal");
        return compare(Side.of(previous), Side.of(proposal, previous));
    }

    private static Result compare(Side before, Side after) {
        List<String> reasons = new ArrayList<>();
        if (before.categoryActive() != after.categoryActive()) {
            reasons.add(after.categoryActive() ? "the category was switched on" : "the category was switched off");
        }
        if (before.eligibilityRule() != after.eligibilityRule()) {
            reasons.add("who is eligible changed");
        } else if (!same(before.wageLimit(), after.wageLimit())) {
            reasons.add("the wage limit changed");
        }
        if (before.eligibilityPeriod() != after.eligibilityPeriod()) {
            reasons.add("the eligibility period changed");
        }
        if (before.applyFiftyPercentRule() != after.applyFiftyPercentRule()) {
            reasons.add("the 50% rule changed");
        }

        Set<UUID> beforeIds = new HashSet<>();
        before.rows().forEach(r -> beforeIds.add(r.componentId()));
        Map<UUID, Row> afterById = new HashMap<>();
        List<Row> added = new ArrayList<>();
        for (Row row : after.rows()) {
            if (row.componentId() != null && beforeIds.contains(row.componentId())) {
                afterById.putIfAbsent(row.componentId(), row);
            } else {
                added.add(row);
            }
        }

        List<RateChange> rateChanges = new ArrayList<>();
        for (Row old : before.rows()) {
            Row now = afterById.get(old.componentId());
            if (now == null) {
                reasons.add("a row was removed (" + nameOf(old, null) + ")");
                continue;
            }
            String name = nameOf(now, old);
            if (old.paidBy() != now.paidBy()) {
                reasons.add("Paid by of " + name + " changed");
            }
            if (old.active() != now.active()) {
                reasons.add(name + (now.active() ? " was switched on" : " was switched off"));
            }
            if (!same(old.wageCeiling(), now.wageCeiling())) {
                reasons.add("the wage ceiling of " + name + " changed");
            }
            if (!Objects.equals(old.stopAtAge(), now.stopAtAge())
                    || !Objects.equals(old.moveToComponentId(), now.moveToComponentId())) {
                reasons.add("the age rule of " + name + " changed");
            }
            if (old.rounding() != now.rounding()) {
                reasons.add("the rounding of " + name + " changed");
            }
            if (!same(old.ratePercent(), now.ratePercent())) {
                rateChanges.add(new RateChange(old.componentId(), name, now.paidBy(), old.rateId(), now.rateId(),
                        old.ratePercent(), now.ratePercent()));
            }
        }
        for (Row row : added) {
            reasons.add("a row was added (" + nameOf(row, null) + ")");
        }
        return new Result(reasons.isEmpty(), reasons, rateChanges);
    }

    /** The row's name, trimmed; the other version's name when it has none (a proposal with a problem). */
    private static String nameOf(Row row, Row fallback) {
        if (row.name() != null && !row.name().isBlank()) {
            return row.name().trim();
        }
        if (fallback != null && fallback.name() != null && !fallback.name().isBlank()) {
            return fallback.name().trim();
        }
        return "a row without a name";
    }

    private static boolean same(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    /** One version's rules and rows, whatever it came from (a saved version or a proposal). */
    private record Side(boolean categoryActive, EligibilityRule eligibilityRule, BigDecimal wageLimit,
                        EligibilityPeriod eligibilityPeriod, boolean applyFiftyPercentRule, List<Row> rows) {

        /** A saved version; its rows already come in display order. */
        static Side of(StatutoryVersionView v) {
            List<Row> rows = new ArrayList<>();
            for (StatutoryRowView r : v.rows()) {
                rows.add(new Row(r.componentId(), r.rateId(), r.displayOrder(), r.name(), r.paidBy(), r.active(),
                        r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding()));
            }
            return new Side(v.categoryActive(), v.eligibilityRule(), v.wageLimit(), v.eligibilityPeriod(),
                    v.applyFiftyPercentRule(), rows);
        }

        /**
         * A proposal, its rows put in the display order of the version it replaces (a new row, which has none yet,
         * after them in the order given).
         */
        static Side of(StatutorySnapshot proposal, StatutoryVersionView replaced) {
            Map<UUID, Integer> order = new HashMap<>();
            replaced.rows().forEach(r -> order.put(r.componentId(), r.displayOrder()));
            List<Row> rows = new ArrayList<>();
            for (StatutorySnapshot.Row r : proposal.rows()) {
                int displayOrder = r.componentId() == null ? Integer.MAX_VALUE
                        : order.getOrDefault(r.componentId(), Integer.MAX_VALUE);
                rows.add(new Row(r.componentId(), null, displayOrder, r.name(), r.paidBy(), r.active(),
                        r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding()));
            }
            rows.sort(Comparator.comparingInt(Row::displayOrder));
            return new Side(proposal.categoryActive(), proposal.eligibilityRule(), proposal.wageLimit(),
                    proposal.eligibilityPeriod(), proposal.applyFiftyPercentRule(), rows);
        }
    }

    /** One row of a {@link Side}: only what the comparison reads (no report field: it moves no money). */
    private record Row(UUID componentId, UUID rateId, int displayOrder, String name, PaidBy paidBy, boolean active,
                       BigDecimal ratePercent, BigDecimal wageCeiling, Integer stopAtAge, UUID moveToComponentId,
                       StatutoryRounding rounding) {
    }
}
