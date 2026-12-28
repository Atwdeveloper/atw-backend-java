package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;

/**
 * The arithmetic of a correction (plan §18 AS, step 2a), as pure functions: no Spring, no database, no clock, so each
 * rule is tested on its own ({@code CorrectionDeltasTest}).
 *
 * <ul>
 *   <li>{@link #sameAsSaved}: the reproduce guard (TR-CC-03). A saved credit is only corrected when its own saved
 *       inputs give back exactly what it saved; otherwise the difference would be measured against a different
 *       calculation, and the correction would quietly post the gap as if it were the corrected facts.</li>
 *   <li>{@link #between}: what the day should pay minus what is already posted, line by line (TR-PAY-01).</li>
 *   <li>{@link #cap}: the monthly wage ceiling rule for a correction (Q12, the CA's interim rule), in ONE place so it
 *       can be changed in one place.</li>
 *   <li>{@link #fingerprint}: what would be posted, as a SHA-256, so a reviewed preview is posted only as
 *       reviewed.</li>
 * </ul>
 *
 * <p>Every amount is compared and returned at 6 decimals, HALF_UP: the scale of every credit column, so what is
 * compared here is exactly what the database holds.</p>
 */
final class CorrectionDeltas {

    /** The scale of every credit amount (spec §9.1: daily figures to the paisa fraction, rounded at month end). */
    private static final int SCALE = PayCalculator.MONEY_SCALE;
    /** Postgres orders uuids like their lower-case text, not like {@link UUID#compareTo}: the one order used here. */
    private static final Comparator<UUID> BY_TEXT = Comparator.comparing(UUID::toString);

    private CorrectionDeltas() {
    }

    // =================================================================================================================
    // The reproduce guard
    // =================================================================================================================

    /**
     * Whether an engine run of a saved credit's own inputs gives back exactly what the credit saved (TR-CC-03: the same
     * inputs and versions must give identical output). Compared as the credit writer saves them:
     *
     * <ul>
     *   <li>earning lines, by component and Extra Pay part: the amount and where it goes. An engine line of ₹0 is not
     *       saved, so it isn't expected;</li>
     *   <li>statutory lines, by component: the rate row, who pays, the base and the amount. A row with nothing to
     *       explain (base 0, amount 0, no note) is not saved, so it isn't expected; notes are not compared (they are
     *       words);</li>
     *   <li>the credit's totals: gross, fund, worker and company statutory, the minimum-wage top-up, and whether the
     *       day was below the minimum wage.</li>
     * </ul>
     *
     * @param replay    the engine run of the credit's saved inputs
     * @param original  the saved credit
     * @param earnings  the credit's own saved earning lines
     * @param statutory the credit's own saved statutory lines
     * @param rateIdOf  the rate row each statutory component has in the law the run used (what a line would save)
     * @return every difference found, in words for the log; empty when the run gives back exactly the saved credit
     */
    static List<String> sameAsSaved(PayResult replay, PayrollCredit original, List<PayrollCreditEarning> earnings,
                                    List<PayrollCreditStatutory> statutory, Function<UUID, UUID> rateIdOf) {
        List<String> differences = new ArrayList<>();

        Map<EarningKey, BigDecimal> workedAmounts = new TreeMap<>();
        Map<EarningKey, PayDestination> workedGoesTo = new HashMap<>();
        for (PayResult.Line line : replay.lines()) {
            if (line.amount().signum() != 0) {
                EarningKey key = new EarningKey(line.componentId(), line.extraPayPart());
                workedAmounts.merge(key, line.amount(), BigDecimal::add);
                workedGoesTo.putIfAbsent(key, line.goesTo());
            }
        }
        Map<EarningKey, BigDecimal> savedAmounts = new TreeMap<>();
        Map<EarningKey, PayDestination> savedGoesTo = new HashMap<>();
        for (PayrollCreditEarning line : earnings) {
            EarningKey key = new EarningKey(line.getPayComponentId(), line.isExtraPayPart());
            savedAmounts.merge(key, line.getAmount(), BigDecimal::add);
            savedGoesTo.putIfAbsent(key, line.getGoesTo());
        }
        TreeSet<EarningKey> earningKeys = new TreeSet<>(workedAmounts.keySet());
        earningKeys.addAll(savedAmounts.keySet());
        for (EarningKey key : earningKeys) {
            BigDecimal saved = savedAmounts.get(key);
            BigDecimal worked = workedAmounts.get(key);
            if (saved == null) {
                differences.add("earning " + key + ": worked out again as " + plain(worked) + " but not saved");
            } else if (worked == null) {
                differences.add("earning " + key + ": saved as " + plain(saved) + " but not worked out again");
            } else {
                compare(differences, "earning " + key, saved, worked);
                if (savedGoesTo.get(key) != workedGoesTo.get(key)) {
                    differences.add("earning " + key + ": saved to " + savedGoesTo.get(key) + ", worked out again to "
                            + workedGoesTo.get(key));
                }
            }
        }

        Map<UUID, PayResult.StatutoryRow> workedRows = new TreeMap<>(BY_TEXT);
        for (PayResult.StatutoryRow row : replay.statutoryRows()) {
            if (row.base().signum() == 0 && row.amount().signum() == 0 && row.note() == null) {
                continue;
            }
            if (workedRows.put(row.componentId(), row) != null) {
                differences.add("statutory " + row.componentId() + ": worked out more than once");
            }
        }
        Map<UUID, PayrollCreditStatutory> savedRows = new TreeMap<>(BY_TEXT);
        statutory.forEach(line -> savedRows.put(line.getStatutoryComponentId(), line));
        TreeSet<UUID> statutoryKeys = new TreeSet<>(BY_TEXT);
        statutoryKeys.addAll(workedRows.keySet());
        statutoryKeys.addAll(savedRows.keySet());
        for (UUID componentId : statutoryKeys) {
            PayResult.StatutoryRow worked = workedRows.get(componentId);
            PayrollCreditStatutory saved = savedRows.get(componentId);
            String what = "statutory " + componentId;
            if (saved == null) {
                differences.add(what + ": worked out again (base " + plain(worked.base()) + ", amount "
                        + plain(worked.amount()) + ") but not saved");
            } else if (worked == null) {
                differences.add(what + ": saved (base " + plain(saved.getBaseAmount()) + ", amount "
                        + plain(saved.getAmount()) + ") but not worked out again");
            } else {
                UUID rateId = rateIdOf.apply(componentId);
                if (!Objects.equals(saved.getStatutoryComponentRateId(), rateId)) {
                    differences.add(what + ": saved with rate row " + saved.getStatutoryComponentRateId()
                            + ", worked out again with " + rateId);
                }
                if (saved.getPaidBy() != worked.paidBy()) {
                    differences.add(what + ": saved as paid by " + saved.getPaidBy() + ", worked out again as paid by "
                            + worked.paidBy());
                }
                compare(differences, what + " base", saved.getBaseAmount(), worked.base());
                compare(differences, what + " amount", saved.getAmount(), worked.amount());
            }
        }

        PayrollCreditService.LineTotals totals = PayrollCreditService.LineTotals.of(replay);
        compare(differences, "gross", original.getGrossAmount(), totals.gross());
        compare(differences, "fund total", original.getFundTotal(), totals.fund());
        compare(differences, "worker statutory total", original.getWorkerStatutoryTotal(), totals.workerStatutory());
        compare(differences, "company statutory total", original.getCompanyStatutoryTotal(),
                totals.companyStatutory());
        compare(differences, "minimum-wage top-up", original.getMinWageTopUp(), orZero(replay.minWageTopUp()));
        if (original.isBelowMinimumWage() != replay.lowDay()) {
            differences.add("below the minimum wage: saved " + original.isBelowMinimumWage() + ", worked out again "
                    + replay.lowDay());
        }
        return differences;
    }

    private static void compare(List<String> differences, String what, BigDecimal saved, BigDecimal worked) {
        if (money(saved).compareTo(money(worked)) != 0) {
            differences.add(what + ": saved " + plain(saved) + ", worked out again " + plain(worked));
        }
    }

    // =================================================================================================================
    // Target − posted
    // =================================================================================================================

    /**
     * The change from what is already posted for one original credit to what the corrected day should pay for it,
     * line by line (TR-PAY-01).
     *
     * <ul>
     *   <li><b>Earnings</b>, per component and Extra Pay part: target − posted. A changed line keeps the target line's
     *       section, place in the pay rate and destination, or the posted line's when the target has none (the
     *       component no longer pays).</li>
     *   <li><b>Statutory rows</b>, per component: the base change (target − posted), and the amount change measured
     *       against the <em>effective</em> posted amount: what is posted plus the parts of earlier increases a monthly
     *       ceiling cut ({@link Posted#limited}, never deducted). So a chain of corrections always converges on its
     *       latest target, cut or not (P4). The cut itself is applied afterwards, per capped row ({@link #cap}); an
     *       uncapped row posts its amount change as it is.</li>
     *   <li><b>Minimum-wage top-up</b>: target − posted.</li>
     * </ul>
     *
     * @param target what the day should pay for this credit type, or {@code null} when the corrected facts no longer
     *               give the day this type (the target is zero: the credit is reversed)
     * @param posted what is already posted for the original
     */
    static Deltas between(PayResult target, Posted posted) {
        Map<EarningKey, BigDecimal> earningChanges = new TreeMap<>();
        Map<EarningKey, LineShape> shapes = new HashMap<>();
        if (target != null) {
            for (PayResult.Line line : target.lines()) {
                if (line.amount().signum() != 0) {
                    EarningKey key = new EarningKey(line.componentId(), line.extraPayPart());
                    earningChanges.merge(key, line.amount(), BigDecimal::add);
                    shapes.putIfAbsent(key, new LineShape(line.section(), line.insidePayRate(), line.goesTo()));
                }
            }
        }
        for (PayrollCreditEarning line : posted.earnings()) {
            EarningKey key = new EarningKey(line.getPayComponentId(), line.isExtraPayPart());
            earningChanges.merge(key, line.getAmount().negate(), BigDecimal::add);
            shapes.putIfAbsent(key, new LineShape(line.getSection(), line.isInsidePayRate(), line.getGoesTo()));
        }
        List<EarningDelta> earnings = new ArrayList<>();
        earningChanges.forEach((key, change) -> {
            BigDecimal amount = money(change);
            if (amount.signum() != 0) {
                LineShape shape = shapes.get(key);
                earnings.add(new EarningDelta(key.componentId(), key.extraPayPart(), shape.section(),
                        shape.insidePayRate(), shape.goesTo(), amount));
            }
        });

        Map<UUID, RowSums> rows = new TreeMap<>(BY_TEXT);
        Map<UUID, PaidBy> paidBy = new HashMap<>();
        if (target != null) {
            for (PayResult.StatutoryRow row : target.statutoryRows()) {
                rows.computeIfAbsent(row.componentId(), k -> new RowSums()).addTarget(row.base(), row.amount());
                paidBy.putIfAbsent(row.componentId(), row.paidBy());
            }
        }
        for (PayrollCreditStatutory line : posted.statutory()) {
            rows.computeIfAbsent(line.getStatutoryComponentId(), k -> new RowSums())
                    .addPosted(line.getBaseAmount(), line.getAmount());
            paidBy.putIfAbsent(line.getStatutoryComponentId(), line.getPaidBy());
        }
        posted.limited().keySet().forEach(componentId -> rows.computeIfAbsent(componentId, k -> new RowSums()));
        List<StatutoryDelta> statutory = new ArrayList<>();
        rows.forEach((componentId, sums) -> {
            BigDecimal limited = money(posted.limited().getOrDefault(componentId, BigDecimal.ZERO));
            BigDecimal baseDelta = money(sums.targetBase.subtract(sums.postedBase));
            BigDecimal effectiveDelta = money(sums.targetAmount.subtract(sums.postedAmount.add(limited)));
            if (baseDelta.signum() != 0 || effectiveDelta.signum() != 0) {
                statutory.add(new StatutoryDelta(componentId, paidBy.get(componentId), baseDelta, effectiveDelta,
                        limited));
            }
        });

        BigDecimal targetTopUp = target == null ? BigDecimal.ZERO : orZero(target.minWageTopUp());
        return new Deltas(earnings, statutory, money(targetTopUp.subtract(posted.minWageTopUp())));
    }

    // =================================================================================================================
    // The monthly ceiling (Q12, the CA's interim rule: keep it in this ONE method)
    // =================================================================================================================

    /**
     * How much of one capped statutory row's change a correction posts (plan §18 AS, Q12), and how the part a monthly
     * wage ceiling keeps from being deducted (the "limited" part) changes. The ceiling counts in the month the
     * correction is paid in.
     *
     * <ul>
     *   <li><b>An increase</b> is cut to the month's headroom: {@code allowed = min(change, max(0, cap − used))}. The
     *       line posts {@code allowed}; the rest becomes limited (it is never collected later, spec §3.2).</li>
     *   <li><b>A decrease</b> first uses up the day's limited part (it was never deducted, so there is nothing to give
     *       back for it); the rest is refunded in full. The line posts {@code −(decrease − fromLimited)}; the limited
     *       part goes down by {@code fromLimited}.</li>
     *   <li>No change posts nothing.</li>
     * </ul>
     *
     * <p><em>Examples</em> (Employee PF, ₹1,800 a month): (a) posted ₹60, target ₹90, ₹1,790 already used this month:
     * the line is +₹10 and ₹20 is limited. (b) Then a target of ₹50: the effective posted amount is ₹90 (₹70 deducted +
     * ₹20 limited), a change of −₹40: −₹20 on the line, −₹20 limited, leaving ₹50 deducted and nothing limited.
     * (c) Instead of (b), a target of ₹120 in a month with room: +₹30 on the line, nothing more limited, leaving ₹100
     * deducted and ₹20 still limited.</p>
     *
     * @param effectiveDelta the change against the effective posted amount ({@link StatutoryDelta#effectiveDelta()})
     * @param limitedSoFar   the day's limited part so far for this row (0 or more)
     * @param monthUsed      what the row has already taken in the month the correction is paid in
     * @param monthlyCap     the most the row takes in a month ({@link PayCalculator#monthlyCap})
     * @return the line's amount and the change in the limited part, both at 6 decimals; they add up to the change
     */
    static Capped cap(BigDecimal effectiveDelta, BigDecimal limitedSoFar, BigDecimal monthUsed, BigDecimal monthlyCap) {
        BigDecimal change = money(effectiveDelta);
        if (change.signum() > 0) {
            BigDecimal headroom = monthlyCap.subtract(monthUsed).max(BigDecimal.ZERO);
            BigDecimal allowed = money(change.min(headroom));
            return new Capped(allowed, change.subtract(allowed));
        }
        if (change.signum() < 0) {
            BigDecimal decrease = change.negate();
            BigDecimal fromLimited = money(limitedSoFar.max(BigDecimal.ZERO).min(decrease));
            return new Capped(decrease.subtract(fromLimited).negate(), fromLimited.negate());
        }
        return new Capped(money(BigDecimal.ZERO), money(BigDecimal.ZERO));
    }

    // =================================================================================================================
    // The fingerprint
    // =================================================================================================================

    /**
     * A SHA-256 (64 lower-case hex digits) of what a correction would post, over a canonical UTF-8 text, one line
     * each, joined by line feeds:
     *
     * <pre>
     * v1|assignmentId|date
     * C|originalCreditId|yyyy-MM|status|releaseKind or -|gross|worker|company|fund|topUp   (each change, in order)
     * E|payComponentId|extraPayPart|amount                         (its earnings, by component, false before true)
     * S|statutoryComponentId|paidBy|base|amount|notDeducted        (its statutory rows, by component)
     * </pre>
     *
     * <p>Amounts are written at 6 decimals as plain numbers; ids as lower-case text. The preview hands it out and
     * posting works it out again under its locks: any difference in what would be posted (a month release moved it,
     * another correction reached the day, the ceiling headroom changed) gives another fingerprint.</p>
     */
    static String fingerprint(UUID assignmentId, LocalDate date, List<CorrectionPreview.CreditCorrection> changes) {
        StringBuilder text = new StringBuilder("v1|").append(assignmentId).append('|').append(date);
        for (CorrectionPreview.CreditCorrection change : changes) {
            text.append("\nC|").append(change.originalCreditId())
                    .append('|').append(change.payrollMonth())
                    .append('|').append(change.status())
                    .append('|').append(change.releaseKind() == null ? "-" : change.releaseKind())
                    .append('|').append(plain(change.grossChange()))
                    .append('|').append(plain(change.workerStatutoryChange()))
                    .append('|').append(plain(change.companyStatutoryChange()))
                    .append('|').append(plain(change.fundChange()))
                    .append('|').append(plain(change.minWageTopUpChange()));
            change.earnings().stream()
                    .sorted(Comparator.comparing((CorrectionPreview.EarningChange e) -> e.payComponentId().toString())
                            .thenComparing(CorrectionPreview.EarningChange::extraPayPart))
                    .forEach(e -> text.append("\nE|").append(e.payComponentId())
                            .append('|').append(e.extraPayPart())
                            .append('|').append(plain(e.amount())));
            change.statutory().stream()
                    .sorted(Comparator.comparing(s -> s.statutoryComponentId().toString()))
                    .forEach(s -> text.append("\nS|").append(s.statutoryComponentId())
                            .append('|').append(s.paidBy())
                            .append('|').append(plain(s.baseChange()))
                            .append('|').append(plain(s.amountChange()))
                            .append('|').append(plain(s.notDeducted())));
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(text.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("This Java runtime has no SHA-256", e);
        }
    }

    // =================================================================================================================
    // Small helpers and value types
    // =================================================================================================================

    /** An amount at the credit scale (6 decimals, HALF_UP). */
    static BigDecimal money(BigDecimal amount) {
        return amount.setScale(SCALE, RoundingMode.HALF_UP);
    }

    /** An amount as the fingerprint and the log write it: 6 decimals, plain. */
    private static String plain(BigDecimal amount) {
        return money(amount).toPlainString();
    }

    private static BigDecimal orZero(BigDecimal amount) {
        return amount == null ? BigDecimal.ZERO : amount;
    }

    /**
     * What is already posted for one original credit: its own lines plus those of its corrections so far.
     *
     * @param earnings     the original's earning lines and its corrections' arrears lines
     * @param statutory    the original's statutory lines and its corrections' correction lines
     * @param minWageTopUp the original's minimum-wage top-up plus its corrections' changes to it
     * @param limited      per capped statutory row, the parts of earlier increases a monthly ceiling cut, summed over
     *                     the corrections so far (0 or more; never deducted)
     */
    record Posted(List<PayrollCreditEarning> earnings, List<PayrollCreditStatutory> statutory,
                  BigDecimal minWageTopUp, Map<UUID, BigDecimal> limited) {

        Posted {
            earnings = List.copyOf(earnings);
            statutory = List.copyOf(statutory);
            Objects.requireNonNull(minWageTopUp, "minWageTopUp");
            limited = Map.copyOf(limited);
        }
    }

    /**
     * The change for one original credit ({@link #between}).
     *
     * @param earnings     the earning lines that change (never 0), by component and Extra Pay part
     * @param statutory    the statutory rows whose base or effective amount changes, by component
     * @param minWageTopUp the change in the minimum-wage top-up
     */
    record Deltas(List<EarningDelta> earnings, List<StatutoryDelta> statutory, BigDecimal minWageTopUp) {

        Deltas {
            earnings = List.copyOf(earnings);
            statutory = List.copyOf(statutory);
            Objects.requireNonNull(minWageTopUp, "minWageTopUp");
        }

        /**
         * Whether nothing changes: the original gets no correction. Measured before any ceiling cut, so a change the
         * ceiling cuts away entirely is still posted (as a ₹0 line that records the limited part).
         */
        boolean isZero() {
            return earnings.isEmpty() && statutory.isEmpty() && minWageTopUp.signum() == 0;
        }
    }

    /** The change on one earning component (an arrears line), with the component line's shape. */
    record EarningDelta(UUID payComponentId, boolean extraPayPart, PaySection section, boolean insidePayRate,
                        PayDestination goesTo, BigDecimal amount) {
    }

    /**
     * The change on one statutory row, before any ceiling cut.
     *
     * @param paidBy         who pays the row (the target's, else the posted line's)
     * @param baseDelta      target base − posted base
     * @param effectiveDelta target amount − (posted amount + limited so far)
     * @param limitedSoFar   the day's limited part so far for this row (0 for a row without a ceiling)
     */
    record StatutoryDelta(UUID statutoryComponentId, PaidBy paidBy, BigDecimal baseDelta, BigDecimal effectiveDelta,
                          BigDecimal limitedSoFar) {
    }

    /**
     * What {@link #cap} decided for one capped row.
     *
     * @param lineAmount    what the correction line posts
     * @param limitedChange the change in the row's limited part (above 0: this increase was cut)
     */
    record Capped(BigDecimal lineAmount, BigDecimal limitedChange) {
    }

    /** An earning line's key (its component and Extra Pay part), ordered by component text, then part. */
    private record EarningKey(UUID componentId, boolean extraPayPart) implements Comparable<EarningKey> {

        @Override
        public int compareTo(EarningKey other) {
            int byComponent = String.valueOf(componentId).compareTo(String.valueOf(other.componentId));
            return byComponent != 0 ? byComponent : Boolean.compare(extraPayPart, other.extraPayPart);
        }

        @Override
        public String toString() {
            return componentId + (extraPayPart ? " (Extra Pay part)" : "");
        }
    }

    /** Where an earning line sits and where its money goes. */
    private record LineShape(PaySection section, boolean insidePayRate, PayDestination goesTo) {
    }

    /** One statutory row's target and posted sums, while {@link #between} adds them up. */
    private static final class RowSums {
        private BigDecimal targetBase = BigDecimal.ZERO;
        private BigDecimal targetAmount = BigDecimal.ZERO;
        private BigDecimal postedBase = BigDecimal.ZERO;
        private BigDecimal postedAmount = BigDecimal.ZERO;

        void addTarget(BigDecimal base, BigDecimal amount) {
            targetBase = targetBase.add(base);
            targetAmount = targetAmount.add(amount);
        }

        void addPosted(BigDecimal base, BigDecimal amount) {
            postedBase = postedBase.add(base);
            postedAmount = postedAmount.add(amount);
        }
    }
}
