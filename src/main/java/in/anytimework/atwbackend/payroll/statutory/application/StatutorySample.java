package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.statutory.application.StatutoryFormat.money;

/**
 * Works out the impact preview's sample: each row on one monthly base, before and after (plan §4.2). Plain Java,
 * no database. Per row: rate × the base (capped at the row's wage ceiling), then the row's month-end rounding.
 * Deliberately simple - a sample, not a credit: no 50% add-back, no age rules, no caps across companies. The real
 * engine (step 1d) does those.
 */
public final class StatutorySample {

    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private StatutorySample() {
    }

    /** {@code before} is {@code null} when there is no earlier version. */
    public static StatutorySampleView compute(StatutorySnapshot before, StatutorySnapshot after, BigDecimal monthlyBase) {
        BigDecimal base = monthlyBase.setScale(2, RoundingMode.HALF_UP);
        List<String> notes = new ArrayList<>();
        boolean chargedBefore = before != null && charged(before, base, "Before the change", notes);
        boolean chargedAfter = charged(after, base, "From this date", notes);

        Map<UUID, StatutorySnapshot.Row> beforeRows = new HashMap<>();
        if (before != null) {
            before.rows().forEach(row -> beforeRows.put(row.componentId(), row));
        }

        List<StatutorySampleView.Row> rows = new ArrayList<>();
        BigDecimal workerBefore = ZERO;
        BigDecimal workerAfter = ZERO;
        BigDecimal companyBefore = ZERO;
        BigDecimal companyAfter = ZERO;
        for (StatutorySnapshot.Row row : after.rows()) {
            StatutorySnapshot.Row old = row.componentId() == null ? null : beforeRows.remove(row.componentId());
            BigDecimal amountBefore = old == null ? ZERO : amount(old, base, chargedBefore);
            BigDecimal amountAfter = amount(row, base, chargedAfter);
            rows.add(new StatutorySampleView.Row(row.componentId(), row.name() == null ? null : row.name().trim(),
                    old == null ? null : old.paidBy(), row.paidBy(), amountBefore, amountAfter));
            if (old != null && old.paidBy() == PaidBy.WORKER) {
                workerBefore = workerBefore.add(amountBefore);
            } else if (old != null) {
                companyBefore = companyBefore.add(amountBefore);
            }
            if (row.paidBy() == PaidBy.WORKER) {
                workerAfter = workerAfter.add(amountAfter);
            } else {
                companyAfter = companyAfter.add(amountAfter);
            }
        }

        // A valid proposal lists every earlier row, so this is only a safety net that keeps the totals honest.
        for (StatutorySnapshot.Row old : beforeRows.values()) {
            BigDecimal amountBefore = amount(old, base, chargedBefore);
            rows.add(new StatutorySampleView.Row(old.componentId(), old.name(), old.paidBy(), null, amountBefore, ZERO));
            if (old.paidBy() == PaidBy.WORKER) {
                workerBefore = workerBefore.add(amountBefore);
            } else {
                companyBefore = companyBefore.add(amountBefore);
            }
        }

        boolean ageRules = after.rows().stream().anyMatch(r -> r.active() && r.stopAtAge() != null);
        if (ageRules) {
            notes.add("Age rules (e.g. a row that stops at 58) are not applied in this sample.");
        }
        notes.add("The base is used as given: the 50% wage rule's add-back and the caps across companies are not applied here.");
        return new StatutorySampleView(base, rows, workerBefore, workerAfter, companyBefore, companyAfter, notes);
    }

    /** Whether a version charges anything at this base: the category must be active, and the base eligible. */
    private static boolean charged(StatutorySnapshot snapshot, BigDecimal base, String when, List<String> notes) {
        if (!snapshot.categoryActive()) {
            notes.add(when + ", the whole category is inactive: nothing is charged.");
            return false;
        }
        if (snapshot.eligibilityRule() == EligibilityRule.WAGE_LIMIT && snapshot.wageLimit() != null
                && base.compareTo(snapshot.wageLimit()) > 0) {
            notes.add(when + ", " + money(base) + " is above the wage limit of " + money(snapshot.wageLimit())
                    + ", so this base is not eligible: nothing is charged.");
            return false;
        }
        return true;
    }

    private static BigDecimal amount(StatutorySnapshot.Row row, BigDecimal base, boolean charged) {
        if (!charged || !row.active() || row.ratePercent() == null || row.rounding() == null) {
            return ZERO;
        }
        BigDecimal wage = row.wageCeiling() != null && base.compareTo(row.wageCeiling()) > 0 ? row.wageCeiling() : base;
        BigDecimal raw = wage.multiply(row.ratePercent()).divide(StatutoryRules.HUNDRED, 6, RoundingMode.HALF_UP);
        return row.rounding().apply(raw);
    }
}
