package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static in.anytimework.atwbackend.payroll.statutory.application.StatutoryFormat.date;
import static in.anytimework.atwbackend.payroll.statutory.application.StatutoryFormat.normalizeName;
import static in.anytimework.atwbackend.payroll.statutory.application.StatutoryFormat.ratePercent;
import static in.anytimework.atwbackend.payroll.statutory.application.StatutoryFormat.side;

/**
 * THE statutory rule checker (plan §4.2 "Safety checks when saving", §11 "Statutory: change from a date").
 *
 * <p>Plain Java: no Spring, no database. {@link StatutoryService} collects the inputs into a {@link Context} and
 * calls {@link #check}; the impact preview and the save call the same method, so they can never disagree. It
 * reports EVERY problem at once (each with the request field it belongs to), plus warnings that never block.</p>
 */
public final class StatutoryRules {

    static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final int MAX_AGE = 100;

    private StatutoryRules() {
    }

    /**
     * What the checker needs to know besides the proposal.
     *
     * @param today              today in IST
     * @param newCategory        {@code true} when the proposal is the first version of a category being created
     * @param componentIds       the row identities of the version this change follows - the rows it must list.
     *                           A row that only starts in a LATER version is not one of them: it can't be listed
     *                           in an earlier change
     * @param liveVersionDates   the dates of the category's live (not cancelled) versions
     * @param previousRows       the rows of the version in force just before the proposed date (empty if none)
     * @param otherCategoryNames normalized row name -> the name of the OTHER category that uses it, for every row
     *                           of every other category's version in force on the proposed date or later
     * @param lateNoticeComparison for a late notice to an existing category: the proposal compared with the live
     *                           version it replaces (the one with the latest date before the proposed date, plan §18
     *                           AT-9); {@code null} otherwise, or when no version starts before the proposed date (a
     *                           date the checker refuses anyway). The late-notice warning depends on it
     * @param nextLiveDate       the date of the category's next live version after the proposed date, where a late
     *                           notice's range ends (exclusive); {@code null} when none is saved
     */
    public record Context(
            LocalDate today,
            boolean newCategory,
            Set<UUID> componentIds,
            List<LocalDate> liveVersionDates,
            List<StatutorySnapshot.Row> previousRows,
            Map<String, String> otherCategoryNames,
            LateNoticeComparison.Result lateNoticeComparison,
            LocalDate nextLiveDate
    ) {

        /**
         * A context without the late-notice inputs: a new category (whose late-notice warning needs none), or a check
         * with no version to compare with.
         */
        public Context(LocalDate today, boolean newCategory, Set<UUID> componentIds, List<LocalDate> liveVersionDates,
                       List<StatutorySnapshot.Row> previousRows, Map<String, String> otherCategoryNames) {
            this(today, newCategory, componentIds, liveVersionDates, previousRows, otherCategoryNames, null, null);
        }
    }

    /** One problem. {@code field} is a request path such as {@code rows[1].ratePercent}, or {@code null}. */
    public record Problem(String field, String message) {
    }

    public record Result(List<Problem> problems, List<String> warnings) {
        public boolean ok() {
            return problems.isEmpty();
        }
    }

    public static Result check(StatutoryProposal proposal, Context context) {
        List<Problem> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        StatutorySnapshot snapshot = proposal.snapshot();

        checkDate(proposal, context, problems, warnings);
        if (proposal.reason() == null || proposal.reason().isBlank()) {
            problems.add(new Problem("reason", "Write the reason for this change."));
        }
        checkCategoryRules(snapshot, context, problems);
        checkRows(snapshot, context, problems);
        addPaidByWarnings(proposal, context, warnings);
        return new Result(List.copyOf(problems), List.copyOf(warnings));
    }

    // ---------------------------------------------------------------------------------------------- date

    private static void checkDate(StatutoryProposal proposal, Context context, List<Problem> problems, List<String> warnings) {
        LocalDate effectiveFrom = proposal.effectiveFrom();
        if (effectiveFrom == null) {
            problems.add(new Problem("effectiveFrom", "Pick the date the change starts."));
            return;
        }
        if (!proposal.lateNotice() && !effectiveFrom.isAfter(context.today())) {
            problems.add(new Problem("effectiveFrom", "Pick a future date (from " + date(context.today().plusDays(1))
                    + "). A date that has already started is only for a late government notice."));
        }
        if (proposal.lateNotice()) {
            if (effectiveFrom.isAfter(context.today())) {
                problems.add(new Problem("lateNotice", "A late government notice is for a date that has already started. "
                        + "For a future date, untick it."));
            } else if (context.newCategory()) {
                warnings.add("Back-dated from " + date(effectiveFrom) + " (late government notice). The new category starts "
                        + "OFF in every Pay Structure, so no credit already made changes.");
            } else if (context.lateNoticeComparison() != null) {
                warnings.add(lateNoticeWarning(effectiveFrom, context.nextLiveDate(), context.lateNoticeComparison()));
            }
        }
        if (context.liveVersionDates().contains(effectiveFrom)) {
            problems.add(new Problem("effectiveFrom", "This category already has a version from " + date(effectiveFrom)
                    + ". Pick another date, or cancel that change first."));
        }
        if (!context.newCategory()) {
            context.liveVersionDates().stream().min(LocalDate::compareTo)
                    .filter(effectiveFrom::isBefore)
                    .ifPresent(first -> problems.add(new Problem("effectiveFrom",
                            "The date can't be before the category's first version (" + date(first) + ").")));
            context.liveVersionDates().stream().filter(d -> d.isAfter(effectiveFrom)).sorted()
                    .forEach(later -> warnings.add("A later change from " + date(later) + " is already scheduled. It was made "
                            + "from the older values, so check that it still has the right numbers."));
        }
    }

    /**
     * The late-notice warning (step 2a-3, plan §18 AS-22, AT-9): what payroll does with the credits already made for the
     * notice's dates, from {@code effectiveFrom} to the day before the next live version (open when there is none).
     * Only a rate change gets automatic arrears; a notice that changes nothing that moves money changes no credit; any
     * other change is settled by hand.
     */
    static String lateNoticeWarning(LocalDate effectiveFrom, LocalDate nextLiveDate, LateNoticeComparison.Result comparison) {
        String range = "from " + date(effectiveFrom) + (nextLiveDate == null ? "" : " to " + date(nextLiveDate.minusDays(1)));
        if (!comparison.rateOnly()) {
            return "Back-dated change (late government notice) that isn't only a rate change ("
                    + String.join("; ", comparison.reasons()) + "): payroll works out no arrears for credits already made "
                    + range + ". Settle what they owe by hand (CA list item 16).";
        }
        if (comparison.rateChanges().isEmpty()) {
            return "Back-dated change (late government notice): only names or report fields change, so no credit already "
                    + "made changes.";
        }
        String rates = comparison.rateChanges().stream()
                .map(c -> c.name() + " " + ratePercent(c.oldRatePercent()) + " → " + ratePercent(c.newRatePercent()))
                .collect(Collectors.joining("; "));
        return "Back-dated change (late government notice): credits already made " + range + " get arrears for the rate "
                + "change (" + rates + "), one correction credit per credit, paid in the first month that isn't released. "
                + "Payroll posts them right after you save and checks again every night.";
    }

    // ------------------------------------------------------------------------------------ category rules

    private static void checkCategoryRules(StatutorySnapshot snapshot, Context context, List<Problem> problems) {
        if (snapshot.eligibilityRule() == null) {
            problems.add(new Problem("eligibilityRule", "Choose who is eligible."));
        } else if (snapshot.eligibilityRule() == EligibilityRule.WAGE_LIMIT) {
            if (snapshot.wageLimit() == null || snapshot.wageLimit().signum() <= 0) {
                problems.add(new Problem("wageLimit", "Give the wage limit (above ₹0) for \"wages up to a limit\"."));
            }
        } else if (snapshot.wageLimit() != null) {
            problems.add(new Problem("wageLimit", "Leave the wage limit empty when everyone is eligible."));
        }
        if (snapshot.eligibilityPeriod() == null) {
            problems.add(new Problem("eligibilityPeriod", "Choose how long an eligibility decision lasts."));
        }
        if (context.newCategory() && !snapshot.categoryActive()) {
            problems.add(new Problem("categoryActive", "A new category starts active."));
        }
    }

    // ---------------------------------------------------------------------------------------------- rows

    private static void checkRows(StatutorySnapshot snapshot, Context context, List<Problem> problems) {
        List<StatutorySnapshot.Row> rows = snapshot.rows();
        if (rows.isEmpty()) {
            problems.add(new Problem("rows", "Add at least one row."));
            return;
        }

        // Every existing row listed exactly once; no rows from elsewhere.
        Set<UUID> listed = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            UUID componentId = rows.get(i).componentId();
            if (componentId == null) {
                continue;
            }
            if (!context.componentIds().contains(componentId)) {
                problems.add(new Problem(field(i, "componentId"), "This row is not in the category's version before this "
                        + "date: it belongs to another category, or it only starts with a later change."));
            } else if (!listed.add(componentId)) {
                problems.add(new Problem(field(i, "componentId"), "This row is listed twice."));
            }
        }
        if (!listed.containsAll(context.componentIds())) {
            problems.add(new Problem("rows", "Every row of the category must be listed. To stop a row, switch it off "
                    + "instead of leaving it out."));
        }

        Map<UUID, StatutorySnapshot.Row> byComponent = new HashMap<>();
        for (StatutorySnapshot.Row row : rows) {
            if (row.componentId() != null) {
                byComponent.putIfAbsent(row.componentId(), row);
            }
        }

        Map<String, Integer> namesSeen = new HashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            StatutorySnapshot.Row row = rows.get(i);
            checkName(row, i, context, namesSeen, problems);
            checkValues(row, i, problems);
            checkAgeRule(row, i, byComponent, problems);
        }

        if (snapshot.categoryActive() && rows.stream().noneMatch(StatutorySnapshot.Row::active)) {
            problems.add(new Problem("rows", "Keep at least one row active. To stop the whole category, make the category "
                    + "inactive instead."));
        }
    }

    private static void checkName(StatutorySnapshot.Row row, int i, Context context, Map<String, Integer> namesSeen,
                                  List<Problem> problems) {
        if (row.name() == null || row.name().isBlank()) {
            problems.add(new Problem(field(i, "name"), "A row needs a name."));
        } else {
            String key = normalizeName(row.name());
            Integer earlier = namesSeen.putIfAbsent(key, i);
            if (earlier != null) {
                problems.add(new Problem(field(i, "name"), "Two rows are called \"" + row.name().trim()
                        + "\". Row names must be unique (case and spaces are ignored)."));
            }
            String clash = context.otherCategoryNames().get(key);
            if (clash != null) {
                problems.add(new Problem(field(i, "name"), "\"" + row.name().trim() + "\" is already used by a row in "
                        + clash + ". Row names must be unique across all categories."));
            }
        }
        if (row.reportField() == null || row.reportField().isBlank()) {
            problems.add(new Problem(field(i, "reportField"), "A row needs a report field. Write \"Not in any file\" if "
                    + "it goes in no government file."));
        }
    }

    private static void checkValues(StatutorySnapshot.Row row, int i, List<Problem> problems) {
        if (row.paidBy() == null) {
            problems.add(new Problem(field(i, "paidBy"), "Choose who pays this row."));
        }
        if (row.rounding() == null) {
            problems.add(new Problem(field(i, "rounding"), "Choose the rounding."));
        }
        BigDecimal rate = row.ratePercent();
        if (rate == null || rate.signum() < 0 || rate.compareTo(HUNDRED) > 0) {
            problems.add(new Problem(field(i, "ratePercent"), "The rate must be between 0% and 100%."));
        } else if (row.componentId() == null && rate.signum() == 0) {
            problems.add(new Problem(field(i, "ratePercent"), "A new row needs a rate above 0%."));
        }
        if (row.wageCeiling() != null && row.wageCeiling().signum() <= 0) {
            problems.add(new Problem(field(i, "wageCeiling"), "The wage ceiling must be above ₹0, or empty for none."));
        }
    }

    private static void checkAgeRule(StatutorySnapshot.Row row, int i, Map<UUID, StatutorySnapshot.Row> byComponent,
                                     List<Problem> problems) {
        Integer age = row.stopAtAge();
        UUID moveTo = row.moveToComponentId();
        if (age == null && moveTo == null) {
            return;
        }
        if (age == null || moveTo == null) {
            problems.add(new Problem(field(i, "stopAtAge"), "An age rule needs both the age and the row its amount moves to."));
            return;
        }
        if (age < 1 || age > MAX_AGE) {
            problems.add(new Problem(field(i, "stopAtAge"), "The age must be between 1 and " + MAX_AGE + "."));
        }
        if (moveTo.equals(row.componentId())) {
            problems.add(new Problem(field(i, "moveToComponentId"), "A row can't move its amount to itself."));
            return;
        }
        StatutorySnapshot.Row target = byComponent.get(moveTo);
        if (target == null) {
            problems.add(new Problem(field(i, "moveToComponentId"), "The age rule must move the amount to another existing "
                    + "row of the same category. (A row added in this same change can be picked in a later change.)"));
            return;
        }
        if (row.paidBy() != null && target.paidBy() != null && row.paidBy() != target.paidBy()) {
            problems.add(new Problem(field(i, "moveToComponentId"), "The age rule can only move the amount to a row paid by "
                    + "the same side (" + side(row.paidBy()) + "), but \"" + target.name() + "\" is paid by "
                    + side(target.paidBy()) + "."));
        }
        if (row.active() && !target.active()) {
            problems.add(new Problem(field(i, "moveToComponentId"), "\"" + target.name() + "\" can't be switched off while \""
                    + row.name() + "\" moves its amount to it at " + age + ". Switch it on, or change the age rule."));
        }
    }

    // ---------------------------------------------------------------------------------------------- warnings

    private static void addPaidByWarnings(StatutoryProposal proposal, Context context, List<String> warnings) {
        Map<UUID, StatutorySnapshot.Row> previous = new HashMap<>();
        for (StatutorySnapshot.Row row : context.previousRows()) {
            previous.put(row.componentId(), row);
        }
        for (StatutorySnapshot.Row row : proposal.snapshot().rows()) {
            StatutorySnapshot.Row before = row.componentId() == null ? null : previous.get(row.componentId());
            if (before == null || row.paidBy() == null || Objects.equals(before.paidBy(), row.paidBy())) {
                continue;
            }
            String name = row.name() == null ? before.name() : row.name().trim();
            warnings.add(row.paidBy() == PaidBy.WORKER
                    ? "From " + date(proposal.effectiveFrom()) + ", \"" + name + "\" is paid by the worker: it is deducted from "
                    + "the worker's payout instead of being added to the company bill."
                    : "From " + date(proposal.effectiveFrom()) + ", \"" + name + "\" is paid by the company: it is added to the "
                    + "company bill instead of being deducted from the worker's payout.");
        }
    }

    private static String field(int index, String name) {
        return "rows[" + index + "]." + name;
    }
}
