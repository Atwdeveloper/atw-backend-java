package in.anytimework.atwbackend.payroll.engine;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Everything one engine run needs (design §7.1): the version, one sample credit, the company's choices, the law, the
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
        Sample sample,
        Map<UUID, BigDecimal> companyValues,
        StatutoryLaw law,
        PaySettings settings,
        List<String> structureNotes) {

    public PayInput {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(sample, "sample");
        Objects.requireNonNull(law, "law");
        Objects.requireNonNull(settings, "settings");
        companyValues = copyChoices(companyValues);
        structureNotes = structureNotes == null ? List.of() : List.copyOf(structureNotes);
    }

    private static Map<UUID, BigDecimal> copyChoices(Map<UUID, BigDecimal> values) {
        if (values == null || values.isEmpty()) {
            return Map.of();
        }
        // A null value means "no choice" (the mockup's empty box); dropping it keeps the engine's lookups simple.
        Map<UUID, BigDecimal> copy = new LinkedHashMap<>();
        values.forEach((id, value) -> {
            if (id != null && value != null) {
                copy.put(id, value);
            }
        });
        return Collections.unmodifiableMap(copy);
    }

    /**
     * The Try-it sample: one credit (mockup {@code readTry} 976-984). A Daily, Hourly or Piece Rate sample is one
     * worked day; a Salary sample is one whole month with full attendance.
     *
     * <p>Fields a type does not use may be {@code null} ({@code hours} on Salary, {@code units} off Piece Rate); the
     * engine checks the ones it needs when it runs. Ranges (hours ≤ 24, age ≤ 120 ...) are the Try service's job; the
     * engine only refuses values it can't compute with, such as 0 days in the month.</p>
     *
     * @param payRate                    Salary: the month's salary; Daily: the day's rate; Hourly: the rate per hour;
     *                                   Piece Rate: the rate per piece
     * @param hours                      the paid hours of the day credit (Daily, Hourly, Piece Rate; above 0);
     *                                   unused on Salary
     * @param units                      the pieces made (Piece Rate only; 0 or more)
     * @param daysInMonth                the days in the credit's month (above 0); Salary divides by it, and the bonus
     *                                   ceiling uses it for every type
     * @param workedShifts               Salary only: the worked shifts in the sample month (each one pays the
     *                                   every-shift and night-shift Extra Pay); every other type is one shift
     * @param minimumDailyWage           the minimum wage for one normal working day (a sample input, design §8.4)
     * @param workerAge                  in whole years, for the statutory age rules (EPS from 58)
     * @param esicEligible               the sample's "eligible" checkbox, applied to every category whose eligibility
     *                                   rule is {@code WAGE_LIMIT} (design D13, R3)
     * @param nightShift                 whether the shift(s) touch the night window, which pays the night-shift Extra
     *                                   Pay
     * @param employeePfAlreadyThisMonth what Worker rows with a wage ceiling already deducted this month (all
     *                                   companies), for the ceiling cap
     */
    public record Sample(
            BigDecimal payRate,
            BigDecimal hours,
            BigDecimal units,
            int daysInMonth,
            int workedShifts,
            BigDecimal minimumDailyWage,
            int workerAge,
            boolean esicEligible,
            boolean nightShift,
            BigDecimal employeePfAlreadyThisMonth) {

        public Sample {
            Objects.requireNonNull(payRate, "payRate");
            Objects.requireNonNull(minimumDailyWage, "minimumDailyWage");
            Objects.requireNonNull(employeePfAlreadyThisMonth, "employeePfAlreadyThisMonth");
            if (daysInMonth <= 0) {
                throw new IllegalArgumentException("daysInMonth must be above 0, not " + daysInMonth);
            }
            if (workedShifts < 0) {
                throw new IllegalArgumentException("workedShifts must be 0 or more, not " + workedShifts);
            }
        }
    }
}
