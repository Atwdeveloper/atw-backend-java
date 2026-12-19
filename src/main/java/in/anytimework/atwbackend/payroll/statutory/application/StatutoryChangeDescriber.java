package in.anytimework.atwbackend.payroll.statutory.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.statutory.application.StatutoryFormat.eligibility;
import static in.anytimework.atwbackend.payroll.statutory.application.StatutoryFormat.money;
import static in.anytimework.atwbackend.payroll.statutory.application.StatutoryFormat.percent;
import static in.anytimework.atwbackend.payroll.statutory.application.StatutoryFormat.period;
import static in.anytimework.atwbackend.payroll.statutory.application.StatutoryFormat.rounding;
import static in.anytimework.atwbackend.payroll.statutory.application.StatutoryFormat.side;

/**
 * Lists, in plain words, what a proposed version changes compared with the version it follows - the "what
 * changes" part of the impact preview. Plain Java, no database.
 */
public final class StatutoryChangeDescriber {

    private StatutoryChangeDescriber() {
    }

    /** {@code before} is {@code null} when there is no earlier version: then every row is new. */
    public static List<String> describe(StatutorySnapshot before, StatutorySnapshot after) {
        List<String> changes = new ArrayList<>();
        if (before == null) {
            after.rows().forEach(row -> changes.add(newRow(row)));
            return changes;
        }

        if (before.categoryActive() != after.categoryActive()) {
            changes.add(after.categoryActive() ? "The whole category is active again from this date."
                    : "The whole category is inactive from this date: nothing in it is charged.");
        }
        if (before.eligibilityRule() != after.eligibilityRule() || !same(before.wageLimit(), after.wageLimit())) {
            changes.add("Who is eligible: " + eligibility(before.eligibilityRule(), before.wageLimit()) + " → "
                    + eligibility(after.eligibilityRule(), after.wageLimit()) + ".");
        }
        if (before.eligibilityPeriod() != after.eligibilityPeriod()) {
            changes.add("Eligibility is decided per " + period(before.eligibilityPeriod()) + " → per "
                    + period(after.eligibilityPeriod()) + ".");
        }
        if (before.applyFiftyPercentRule() != after.applyFiftyPercentRule()) {
            changes.add("The 50% wage rule is " + (after.applyFiftyPercentRule() ? "on" : "off") + " from this date.");
        }

        Map<UUID, StatutorySnapshot.Row> beforeRows = new HashMap<>();
        before.rows().forEach(row -> beforeRows.put(row.componentId(), row));
        Map<UUID, String> afterNames = new HashMap<>();
        after.rows().stream().filter(r -> r.componentId() != null).forEach(r -> afterNames.put(r.componentId(), r.name()));
        Map<UUID, String> beforeNames = new HashMap<>();
        before.rows().forEach(r -> beforeNames.put(r.componentId(), r.name()));

        for (StatutorySnapshot.Row row : after.rows()) {
            StatutorySnapshot.Row old = row.componentId() == null ? null : beforeRows.get(row.componentId());
            if (old == null) {
                changes.add(newRow(row));
                continue;
            }
            String name = old.name();
            if (!Objects.equals(trim(old.name()), trim(row.name()))) {
                changes.add("Renamed: " + old.name() + " → " + trim(row.name()) + ".");
                name = trim(row.name());
            }
            if (old.active() != row.active()) {
                changes.add(name + (row.active() ? " is switched back on." : " is switched off."));
            }
            if (!same(old.ratePercent(), row.ratePercent())) {
                changes.add("Rate of " + name + ": " + percent(old.ratePercent()) + " → " + percent(row.ratePercent()) + ".");
            }
            if (!same(old.wageCeiling(), row.wageCeiling())) {
                changes.add("Wage ceiling of " + name + ": " + money(old.wageCeiling()) + " → " + money(row.wageCeiling()) + ".");
            }
            if (old.paidBy() != row.paidBy()) {
                changes.add("Paid by of " + name + ": " + side(old.paidBy()) + " → " + side(row.paidBy()) + ".");
            }
            if (!Objects.equals(trim(old.reportField()), trim(row.reportField()))) {
                changes.add("Report field of " + name + ": " + old.reportField() + " → " + trim(row.reportField()) + ".");
            }
            if (!Objects.equals(old.stopAtAge(), row.stopAtAge()) || !Objects.equals(old.moveToComponentId(), row.moveToComponentId())) {
                changes.add("Age rule of " + name + ": " + ageRule(old, beforeNames) + " → " + ageRule(row, afterNames) + ".");
            }
            if (old.rounding() != row.rounding()) {
                changes.add("Rounding of " + name + ": " + rounding(old.rounding()) + " → " + rounding(row.rounding()) + ".");
            }
        }
        return changes;
    }

    private static String newRow(StatutorySnapshot.Row row) {
        return "New row: " + trim(row.name()) + " (paid by " + side(row.paidBy()) + ", " + percent(row.ratePercent())
                + (row.wageCeiling() == null ? "" : ", wage ceiling " + money(row.wageCeiling()))
                + (row.active() ? "" : ", switched off") + ").";
    }

    private static String ageRule(StatutorySnapshot.Row row, Map<UUID, String> names) {
        if (row.stopAtAge() == null) {
            return "none";
        }
        return "from " + row.stopAtAge() + ", move to " + names.getOrDefault(row.moveToComponentId(), "another row");
    }

    private static boolean same(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }
}
