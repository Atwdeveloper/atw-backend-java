package in.anytimework.atwbackend.payroll.engine;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Everything one engine run needs (design §7.1): the version, one credit, the company's choices, the law, the
 * settings, and the caller's structure notes. The engine reads nothing else (no database, no clock, no Spring), so
 * the same input always gives the same {@link PayResult}.
 *
 * <p>What the caller must prepare (design §7.1, §8.4):</p>
 * <ul>
 *   <li>{@code spec} is already sanitized: base items the rule checker BLOCKS are removed, so they count as ₹0
 *       (D9). The engine never runs the rule checker itself.</li>
 *   <li>{@code companyValues} hold the company's choices by component id. The engine does NOT check them against the
 *       company limits (only the Try service does): tests and the activation sample pass values straight in. A
 *       component with no entry uses its own value.</li>
 *   <li>{@code structureNotes} are the checker's base-problem notes, each already worded as
 *       {@code {message}} + (block ? {@code " That part counts as ₹0 here, and Activate will block it."} : "");
 *       the engine puts them first among the notes, where the mockup shows them (L611).</li>
 * </ul>
 *
 * @param companyValues  company choices by component id; {@code null} means none, and {@code null} values are ignored
 * @param structureNotes {@code null} means none
 */
public record PayInput(
        PayStructureSpec spec,
        Credit credit,
        Map<UUID, BigDecimal> companyValues,
        StatutoryLaw law,
        PaySettings settings,
        List<String> structureNotes) {

    public PayInput {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(credit, "credit");
        Objects.requireNonNull(law, "law");
        Objects.requireNonNull(settings, "settings");
        companyValues = copyAmounts(companyValues);
        structureNotes = structureNotes == null ? List.of() : List.copyOf(structureNotes);
    }

    /** A copy without {@code null} keys or values (a null value means "nothing", the mockup's empty box). */
    private static Map<UUID, BigDecimal> copyAmounts(Map<UUID, BigDecimal> values) {
        if (values == null || values.isEmpty()) {
            return Map.of();
        }
        Map<UUID, BigDecimal> copy = new LinkedHashMap<>();
        values.forEach((id, value) -> {
            if (id != null && value != null) {
                copy.put(id, value);
            }
        });
        return Collections.unmodifiableMap(copy);
    }

    /**
     * One credit (plan §5 step 2). Try it sends a {@link CreditKind#DAY} for Daily, Hourly and Piece Rate, and a
     * {@link CreditKind#SALARY_MONTH} for Salary (mockup {@code readTry} 976-984); real payroll sends one credit per
     * worked day, per Salary employed day and per Extra Pay event.
     *
     * <p>Fields a credit does not use may be {@code null} ({@code hours} on Salary, {@code units} off Piece Rate,
     * {@code overtimeHours} off {@link CreditKind#OVERTIME}); the engine checks the ones it needs when it runs. Ranges
     * (hours ≤ 24, age ≤ 120 ...) are the caller's job; the record only refuses values nothing can compute with, such
     * as 0 days in the month.</p>
     *
     * <p>An Extra Pay credit carries the same pay fields as its day credit (rate, paid hours, units, days in month,
     * minimum wage), because Week-off Work Pay, Festival Pay and Overtime Pay are worked out on that day's pay.</p>
     *
     * @param kind                   what is worked out; must fit the structure's type ({@link CreditKind#fits})
     * @param payRate                Salary: the month's salary; Daily: the day's rate; Hourly: the rate per hour;
     *                               Piece Rate: the rate per piece
     * @param hours                  the paid hours of the day (Daily, Hourly, Piece Rate; above 0); unused on Salary
     * @param units                  the pieces made that day (Piece Rate only; 0 or more)
     * @param daysInMonth            the real days in the credit's month (above 0): a Salary day is salary ÷ this, and
     *                               the bonus ceiling and Days of Pay use it for every type
     * @param workedShifts           {@link CreditKind#SALARY_MONTH}: the worked shifts in the month;
     *                               {@link CreditKind#SALARY_DAY}: 1 when the worker worked that day, 0 on a week-off,
     *                               festival or other paid day without a shift. Each shift pays the every-shift and
     *                               night-shift Extra Pay. Ignored by the other kinds: a {@link CreditKind#DAY} is one
     *                               shift, an Extra Pay credit pays only its own event
     * @param minimumDailyWage       the minimum wage for one normal working day on the credit date
     * @param workerAge              the worker's age for the statutory age rules (EPS from 58) on the credit date:
     *                               {@link StatutoryAge#forRules} in real payroll, the typed-in age in Try it
     * @param notEligibleCategoryIds the statutory categories with a {@code WAGE_LIMIT} rule the worker is NOT eligible
     *                               for in this period (ESIC half-year, {@link StatutoryEligibility}); {@code null}
     *                               means none. Try it puts every such category here when its "eligible" box is off
     * @param nightShift             whether the shift touches the night window, which pays the night-shift Extra Pay
     * @param alreadyThisMonth       per statutory component id ({@code StatutoryLaw.Row.componentId}): what that row
     *                               already took this month for this worker (all companies). A row with a wage
     *                               ceiling pays at most {@code ceiling × rate ÷ 100} a month less this. {@code null}
     *                               means nothing yet
     * @param overtimeHours          {@link CreditKind#OVERTIME} only: the approved overtime hours (0 or more)
     * @param share                  the share of the shift the worker was present for (plan §18 AJ-8), from 0 to 1;
     *                               1 for a whole day. It scales the earning and the minimum-wage floor of a day credit
     *                               and of the Week-off and Festival Work credits (they are worked out on that day's
     *                               pay), and an Hourly Flat Amount benefit (it is per hour); Piece Rate's earning stays
     *                               per unit (only its floor scales, so a Piece Rate day outside the shift has share 0
     *                               and no floor). Payroll sends 0 only for Piece Rate: a day of any other type with no
     *                               minute in the shift earns nothing and gets no credit. An {@link CreditKind#OVERTIME}
     *                               credit is per hour on the whole day's rate, so its share is always 1
     */
    public record Credit(
            CreditKind kind,
            BigDecimal payRate,
            BigDecimal hours,
            BigDecimal units,
            int daysInMonth,
            int workedShifts,
            BigDecimal minimumDailyWage,
            int workerAge,
            Set<UUID> notEligibleCategoryIds,
            boolean nightShift,
            Map<UUID, BigDecimal> alreadyThisMonth,
            BigDecimal overtimeHours,
            BigDecimal share) {

        public Credit {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(payRate, "payRate");
            Objects.requireNonNull(minimumDailyWage, "minimumDailyWage");
            if (daysInMonth <= 0) {
                throw new IllegalArgumentException("daysInMonth must be above 0, not " + daysInMonth);
            }
            if (workedShifts < 0) {
                throw new IllegalArgumentException("workedShifts must be 0 or more, not " + workedShifts);
            }
            if (kind == CreditKind.SALARY_DAY && workedShifts > 1) {
                throw new IllegalArgumentException("A Salary day has 0 or 1 worked shift, not " + workedShifts);
            }
            if (kind == CreditKind.OVERTIME && (overtimeHours == null || overtimeHours.signum() < 0)) {
                throw new IllegalArgumentException("An overtime credit needs its hours (0 or more)");
            }
            Objects.requireNonNull(share, "share");
            if (share.signum() < 0 || share.compareTo(BigDecimal.ONE) > 0) {
                throw new IllegalArgumentException("share must be from 0 to 1, not " + share);
            }
            if (kind == CreditKind.OVERTIME && share.compareTo(BigDecimal.ONE) != 0) {
                throw new IllegalArgumentException("An overtime credit is paid per hour on the whole day's rate, so its"
                        + " share is 1, not " + share);
            }
            notEligibleCategoryIds = notEligibleCategoryIds == null || notEligibleCategoryIds.isEmpty()
                    ? Set.of()
                    : Collections.unmodifiableSet(new LinkedHashSet<>(notEligibleCategoryIds.stream()
                            .filter(Objects::nonNull).toList()));
            alreadyThisMonth = copyAmounts(alreadyThisMonth);
        }

        /** A whole day ({@code share} 1): what Try it, the quote and the Activate samples always work out. */
        public Credit(CreditKind kind, BigDecimal payRate, BigDecimal hours, BigDecimal units, int daysInMonth,
                      int workedShifts, BigDecimal minimumDailyWage, int workerAge, Set<UUID> notEligibleCategoryIds,
                      boolean nightShift, Map<UUID, BigDecimal> alreadyThisMonth, BigDecimal overtimeHours) {
            this(kind, payRate, hours, units, daysInMonth, workedShifts, minimumDailyWage, workerAge,
                    notEligibleCategoryIds, nightShift, alreadyThisMonth, overtimeHours, BigDecimal.ONE);
        }

        /** What {@code rowId} already took this month (0 when nothing). */
        public BigDecimal alreadyThisMonth(UUID rowId) {
            return alreadyThisMonth.getOrDefault(rowId, BigDecimal.ZERO);
        }
    }
}
