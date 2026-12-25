package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote.StatutoryVersionUsed;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.StatutoryDelta;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.StatutoryLineKind;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.engine.StatutoryArrears;
import in.anytimework.atwbackend.payroll.statutory.application.LateNoticeComparison;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryFormat;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import in.anytimework.atwbackend.shared.config.ClockConfig;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The arrears a late government notice gives ONE original credit (payroll redesign step 2a-3; plan §18 AS-22, AT-1 to
 * AT-3, Example 9), as pure functions: no Spring, no database, no clock, so each rule is tested on its own
 * ({@code ArrearsCalculatorTest}).
 *
 * <p><b>The rule.</b> A saved credit is never worked out again (TRD TR-PAY-01), so a notice that changes a rate from a
 * date already paid gives each credit of those dates the difference on the base it already used:
 * {@code base × (new rate − old rate) ÷ 100} ({@link StatutoryArrears#correction}), where the base is the row's base
 * summed over the credit and its corrections so far, and the old rate is the rate the day was last priced under (its
 * own version, or the version of the last notice whose arrears were posted for it: AT-1, so two notices in a row add up
 * and a re-run finds nothing left). Example 9: an April Employee ESIC base of ₹10,000, 0.75% → 1%, gives ₹25.00.</p>
 *
 * <p><b>Only plain lines, and all of a credit or none</b> (AT-2). The formula is right only for a row whose posted
 * amount is exactly base × rate: a row a monthly wage ceiling capped, an age rule moved, or an earlier correction's
 * ceiling cut isn't. A credit with such a row among the rows the notice changes gets no arrears at all, not even on its
 * plain rows, and is flagged for staff ({@code ARREARS_NOT_AUTOMATIC}), who settle the whole credit by hand. That keeps
 * one law per credit: arrears move the day to the notice's law for every row of the category (the versions the
 * correction saves, which the day's next correction is priced under, AT-7), so paying some rows would let a later
 * correction pay the flagged ones too, on top of the hand settlement. A credit whose last-priced version differs from
 * the notice by more than rates gets none either, and is flagged the same way (AS-22). The 2a-1 month rule, ceiling cut
 * and money state then apply to the arrears unchanged ({@code PayrollCorrectionServiceImpl}).</p>
 */
final class ArrearsCalculator {

    /**
     * How far a row's posted amount may be from base × rate ÷ 100 and still be a plain line (plan §18 AT-2): the room
     * the 6-decimal rounding of each saved line leaves, far below any capped or moved amount.
     */
    static final BigDecimal PLAIN_TOLERANCE = new BigDecimal("0.0001");

    /** Why one row of a credit gets no automatic arrears, in the anomaly's words (plan §18 AT-2, §9 of the brief). */
    static final String NOT_PLAIN = "capped at a ceiling, moved at an age or cut by an earlier correction";

    /** Why a credit gets no automatic arrears when what it saved can't be read or explained (plan §18 AT-2). */
    static final String UNREADABLE = "its saved calculation can't be read or doesn't match its statutory lines";

    /** The business zone: a notice's texts name the day it was saved in India. */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of(ClockConfig.ZONE_ID);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private ArrearsCalculator() {
    }

    /**
     * The arrears of one original credit for one late notice.
     *
     * @param chainLines         every statutory line of the credit and of its corrections that aren't forfeited (any
     *                           category: only the notice's rows are read)
     * @param limitedSoFar       per capped row, the parts of the chain's earlier increases a monthly ceiling cut (read
     *                           from its corrections' snapshots; never deducted)
     * @param lastPricedVersions the versions the credit's day was last priced under (plan §18 AT-1); they include the
     *                           notice's category, at another version than the notice
     * @param lastToTarget       the notice compared with the category's version in {@code lastPricedVersions}
     * @param noticeVersion      the notice as a version used, to put in place of the one it replaces
     * @param noticeSavedOn      the day the notice was saved (in India), for the line notes
     * @return the arrears lines, the rows (or the whole credit) that get no automatic arrears, and the versions the day
     *         is priced under once the arrears are posted; no lines at all when any changed row isn't a plain line
     */
    static Outcome forOriginal(List<PayrollCreditStatutory> chainLines, Map<UUID, BigDecimal> limitedSoFar,
                               List<StatutoryVersionUsed> lastPricedVersions, LateNoticeComparison.Result lastToTarget,
                               StatutoryVersionUsed noticeVersion, LocalDate noticeSavedOn) {
        Objects.requireNonNull(chainLines, "chainLines");
        Objects.requireNonNull(limitedSoFar, "limitedSoFar");
        Objects.requireNonNull(lastToTarget, "lastToTarget");
        Objects.requireNonNull(noticeSavedOn, "noticeSavedOn");
        List<StatutoryVersionUsed> targetVersions = withNotice(lastPricedVersions, noticeVersion);
        if (!lastToTarget.rateOnly()) {
            return new Outcome(List.of(), List.of(NotAutomatic.moreThanRates(lastToTarget.reasons())), targetVersions);
        }
        List<ArrearsLine> lines = new ArrayList<>();
        List<NotAutomatic> notAutomatic = new ArrayList<>();
        for (LateNoticeComparison.RateChange change : lastToTarget.rateChanges()) {
            BigDecimal base = BigDecimal.ZERO;
            BigDecimal amount = BigDecimal.ZERO;
            boolean hasLine = false;
            for (PayrollCreditStatutory line : chainLines) {
                if (!line.getStatutoryComponentId().equals(change.componentId())) {
                    continue;
                }
                hasLine = true;
                amount = amount.add(line.getAmount());
                if (line.getLineKind() != StatutoryLineKind.ARREARS) {
                    base = base.add(line.getBaseAmount());
                }
            }
            if (!hasLine || base.signum() == 0) {
                // The row didn't apply to the credit (not eligible, say), or the chain took its base back to nothing.
                continue;
            }
            if (change.oldRatePercent() == null || change.newRatePercent() == null
                    || !plain(base, amount, change.oldRatePercent())) {
                notAutomatic.add(NotAutomatic.row(change.componentId(), change.name()));
                continue;
            }
            BigDecimal arrears = CorrectionDeltas.money(StatutoryArrears.correction(base, change.oldRatePercent(),
                    change.newRatePercent()));
            if (arrears.signum() == 0) {
                continue;
            }
            BigDecimal limited = CorrectionDeltas.money(limitedSoFar.getOrDefault(change.componentId(),
                    BigDecimal.ZERO));
            StatutoryDelta delta = new StatutoryDelta(change.componentId(), change.paidBy(),
                    CorrectionDeltas.money(BigDecimal.ZERO), arrears, limited);
            lines.add(new ArrearsLine(delta, note(base, change, noticeSavedOn)));
        }
        if (!notAutomatic.isEmpty()) {
            // All of the credit or none (AT-2): staff settle every row of it by hand, so the day stays on the law it was
            // last priced under for every row, and a later correction pays none of the notice's difference.
            return new Outcome(List.of(), notAutomatic, targetVersions);
        }
        // By component (its id as text), as a correction's rows are (CorrectionDeltas.between).
        lines.sort(Comparator.comparing(line -> line.delta().statutoryComponentId().toString()));
        return new Outcome(lines, notAutomatic, targetVersions);
    }

    /**
     * Whether a row's posted amount is exactly its base × the rate it was last priced at (plan §18 AT-2), within
     * {@link #PLAIN_TOLERANCE}.
     *
     * @param base   the row's base summed over the chain's lines that aren't arrears (arrears add no base)
     * @param amount the row's amount summed over every line of the chain, arrears included
     */
    static boolean plain(BigDecimal base, BigDecimal amount, BigDecimal lastRatePercent) {
        BigDecimal expected = base.multiply(lastRatePercent, PayCalculator.MC).divide(HUNDRED, PayCalculator.MC);
        return amount.subtract(expected).abs().compareTo(PLAIN_TOLERANCE) <= 0;
    }

    /**
     * An arrears line's note (plan §18 AT-3), the working in words, e.g.
     * {@code Arrears: ₹10,000.00 × (1.00% − 0.75%), late government notice of 20-May-2026}.
     */
    static String note(BigDecimal base, LateNoticeComparison.RateChange change, LocalDate noticeSavedOn) {
        return "Arrears: " + PayText.inr(base) + " × (" + ratePercent(change.newRatePercent()) + " − "
                + ratePercent(change.oldRatePercent()) + "), late government notice of " + PayText.date(noticeSavedOn);
    }

    /**
     * A rate as the late-notice texts write it: at least 2 decimals, more only when the rate has them ({@code 1} →
     * {@code 1.00%}, {@code 0.7500} → {@code 0.75%}, {@code 0.1250} → {@code 0.125%}), exactly as the save warning
     * writes it ({@link StatutoryFormat#ratePercent}).
     */
    static String ratePercent(BigDecimal value) {
        return StatutoryFormat.ratePercent(value);
    }

    /** The day (in India) a version was saved: the date a late notice's texts name. */
    static LocalDate savedOn(StatutoryVersionView version) {
        return LocalDate.ofInstant(Objects.requireNonNull(version.createdAt(), "createdAt"), BUSINESS_ZONE);
    }

    /**
     * The details of the {@code ARREARS_NOT_AUTOMATIC} anomaly of one credit (§9 of the brief), before
     * {@code PayrollAnomaly.fitText} cuts it: for a credit whose saved calculation can't be read, that; for one whose
     * last-priced version differs from the notice by more than rates, that and the reasons; else the rows that aren't
     * plain lines (the credit then gets no arrears on any row).
     *
     * @param entries      the credit's entries ({@link Outcome#notAutomatic()}), at least one
     * @param categoryName the notice's category, e.g. {@code ESIC}
     * @param from         the notice's date
     * @param savedOn      the day the notice was saved (in India)
     */
    static String notAutomaticDetails(List<NotAutomatic> entries, String categoryName, LocalDate from,
                                      LocalDate savedOn) {
        if (entries.isEmpty()) {
            throw new IllegalArgumentException("A credit is flagged for at least one row");
        }
        String notice = "The late government notice of " + PayText.date(savedOn) + " for " + categoryName + " (from "
                + PayText.date(from) + ")";
        for (NotAutomatic entry : entries) {
            if (entry.kind() == NotAutomatic.Kind.UNREADABLE) {
                return notice + " can't be applied to this credit automatically: " + UNREADABLE
                        + ", so its arrears weren't worked out: settle them by hand.";
            }
        }
        for (NotAutomatic entry : entries) {
            if (entry.kind() == NotAutomatic.Kind.MORE_THAN_RATES) {
                return notice + " changes more than rates for this credit (" + String.join("; ", entry.reasons())
                        + "), so its arrears weren't worked out automatically: settle them by hand.";
            }
        }
        List<String> names = entries.stream().map(NotAutomatic::rowName).toList();
        return notice + " changes rates, but this credit's " + joinNames(names)
                + (names.size() == 1 ? " was " : " were ") + NOT_PLAIN
                + ", so no arrears were worked out automatically for any of this credit's rows: settle them by hand.";
    }

    /**
     * The last-priced versions with the notice in place of its category's version, in the same order: the versions an
     * arrears correction is priced under, which the day's next correction and the next notice read back (AT-1).
     */
    static List<StatutoryVersionUsed> withNotice(List<StatutoryVersionUsed> lastPricedVersions,
                                                 StatutoryVersionUsed noticeVersion) {
        Objects.requireNonNull(lastPricedVersions, "lastPricedVersions");
        Objects.requireNonNull(noticeVersion, "noticeVersion");
        List<StatutoryVersionUsed> target = new ArrayList<>(lastPricedVersions.size());
        boolean replaced = false;
        for (StatutoryVersionUsed version : lastPricedVersions) {
            if (version.categoryId().equals(noticeVersion.categoryId())) {
                target.add(noticeVersion);
                replaced = true;
            } else {
                target.add(version);
            }
        }
        if (!replaced) {
            throw new IllegalArgumentException("Category " + noticeVersion.categoryId() + " isn't among the versions"
                    + " the credit was last priced under, so the notice gives it no arrears");
        }
        return List.copyOf(target);
    }

    /** {@code X}, {@code X and Y}, {@code X, Y and Z}. */
    private static String joinNames(List<String> names) {
        if (names.size() == 1) {
            return names.getFirst();
        }
        return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.getLast();
    }

    /**
     * What a notice gives one credit.
     *
     * @param lines          the arrears lines, by component (never zero)
     * @param notAutomatic   the rows that get no automatic arrears (in the notice's order), or one entry for the whole
     *                       credit
     * @param targetVersions the versions the day is priced under once the arrears are posted (the arrears
     *                       correction saves them)
     */
    record Outcome(List<ArrearsLine> lines, List<NotAutomatic> notAutomatic,
                   List<StatutoryVersionUsed> targetVersions) {

        Outcome {
            lines = List.copyOf(lines);
            notAutomatic = List.copyOf(notAutomatic);
            targetVersions = List.copyOf(targetVersions);
        }

        /** The lines as the 2a-1 change consumes them (base change 0, amount change = the arrears). */
        List<StatutoryDelta> deltas() {
            return lines.stream().map(ArrearsLine::delta).toList();
        }
    }

    /**
     * One row's arrears.
     *
     * @param delta the change: the row, who pays it (the notice's Paid by), base change 0, the arrears as the amount
     *              change, and the row's limited part so far (for the AS-20 ceiling cut of a capped row)
     * @param note  the working ({@link #note})
     */
    record ArrearsLine(StatutoryDelta delta, String note) {
    }

    /**
     * Why a credit gets no automatic arrears (staff settle it by hand): one row of it that isn't a plain line, or the
     * whole credit.
     *
     * @param kind        a row, or a whole credit (more than rates changed, or what it saved can't be read)
     * @param componentId the row; {@code null} for a whole credit
     * @param rowName     the row's name in the notice; {@code null} for a whole credit
     * @param reasons     what the notice changes besides rates, for {@link Kind#MORE_THAN_RATES}; else empty
     */
    record NotAutomatic(Kind kind, UUID componentId, String rowName, List<String> reasons) {

        /** What a flag is about. */
        enum Kind {
            /** One row whose posted amount isn't its base × rate (AT-2): the credit gets no arrears on any row. */
            ROW,
            /** The credit's last-priced version differs from the notice by more than rates (AS-22). */
            MORE_THAN_RATES,
            /**
             * What the credit saved can't be read or explained: its snapshot (or its latest correction's) can't be
             * read, names no statutory versions or a version that doesn't exist, or names no version of a category it
             * has lines of. Every pass would fail on it again, so it is flagged once instead of failing (AT-2).
             */
            UNREADABLE
        }

        NotAutomatic {
            Objects.requireNonNull(kind, "kind");
            reasons = List.copyOf(reasons);
        }

        /** The whole credit: its last-priced version differs from the notice by more than rates (AS-22). */
        static NotAutomatic moreThanRates(List<String> reasons) {
            return new NotAutomatic(Kind.MORE_THAN_RATES, null, null, reasons);
        }

        /** One row whose posted amount isn't its base × rate (AT-2). */
        static NotAutomatic row(UUID componentId, String rowName) {
            return new NotAutomatic(Kind.ROW, Objects.requireNonNull(componentId, "componentId"), rowName,
                    List.of());
        }

        /** The whole credit: what it saved can't be read or explained ({@link Kind#UNREADABLE}). */
        static NotAutomatic unreadable() {
            return new NotAutomatic(Kind.UNREADABLE, null, null, List.of());
        }

        boolean wholeCredit() {
            return kind != Kind.ROW;
        }
    }
}
