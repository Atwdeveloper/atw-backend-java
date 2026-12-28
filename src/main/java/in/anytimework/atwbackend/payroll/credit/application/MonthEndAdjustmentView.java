package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentTrigger;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * How a month-end adjustment credit's amount was worked out (payroll redesign step 2b, plan §18 AU; spec §0.2: every
 * amount can be explained later): the credit detail's {@code monthEndAdjustment} block. It is read from the credit's
 * snapshot ({@link MonthEndAdjustmentSnapshot}) and keeps the facts and steps staff need to follow the figure; the raw
 * snapshot next to it on the detail has the rest (the employed window's first and last day, where the salary was read
 * from).
 *
 * <p><b>The arithmetic.</b> With S the salary, D the days in the month, M the absence divisor (N in Fixed mode, else
 * D), E the employed days, U the unpaid absences and L the paid leave days: the Salary month formula's adjustment is
 * {@code max(0, S × (E − L) ÷ D − U × S ÷ M) − S × (E − L − U) ÷ D}, which above its floor is {@code U × S × (1 ÷ D −
 * 1 ÷ M)}, the extra cut of each unpaid absence (0 in Calendar mode, where M = D). The target is that figure, never
 * below {@code −paidSalary} (an adjustment never takes back more than the month's Salary days paid), and this credit
 * carries {@code target − postedBefore}.</p>
 *
 * @param workMonth          the month adjusted (the month of the days, whatever month the credit is paid in)
 * @param trigger            what asked for the check; empty if the saved name is not one this version knows
 * @param salary             S, the monthly salary: the pay rate saved with the month's latest Salary day credit, or,
 *                           for a later difference row, the salary the month's first adjustment used (corrections fix
 *                           facts, never prices)
 * @param daysInMonth        D, the calendar days of the work month
 * @param fixedDays          N, the Fixed Month days saved with the month's latest Salary day credit; empty in Calendar
 *                           mode
 * @param absenceDivisor     M, what one unpaid absence is cut at (salary ÷ M): N in Fixed mode, else D
 * @param employedDays       E, the assignment's employed days in the month
 * @param unpaidAbsenceDates the unpaid absences (U is how many)
 * @param paidLeaveDates     the days paid as Earned Leave (L is how many): never cut, and left out of the salary days
 * @param waitingDates       the days still waiting (a decision pending, or attendance missing on an active
 *                           assignment) when the figure was worked out, not counted yet
 * @param paidSalary         what the month's Salary day credits and their corrections (not forfeited) paid to the
 *                           wallet in the Pay Rate Breakup
 * @param formulaAdjustment  the Salary month formula's adjustment (after its own floor at a month total of 0)
 * @param floorApplied       whether the "never take back more than was paid" floor raised the formula's figure
 * @param target             what the month's adjustments should add up to
 * @param postedBefore       what the month's earlier adjustments (not forfeited) had posted
 * @param difference         this credit's amount, its gross and its net: {@code target − postedBefore}
 */
public record MonthEndAdjustmentView(
        @Schema(description = "The month adjusted (yyyy-MM): the month of the days counted, whatever month the credit "
                + "is paid in.", example = "2027-01")
        YearMonth workMonth,
        @Schema(description = "What asked for the check: WALK (the payroll walk reached the month's last employed "
                + "day), CHECK (the walk's check pass from the assignment's first day, before it settles the "
                + "assignment), CORRECTION (an approved attendance correction of a day of the month), EL_DRAW (Earned "
                + "Leave drawn for a past day of the month) or DAY_CREDITED (a day of the ended month credited later "
                + "by its own event). It doesn't change the figure.", nullable = true, example = "WALK")
        MonthEndAdjustmentTrigger trigger,
        @Schema(description = "S, the monthly salary used: the pay rate saved with the month's latest Salary day "
                + "credit; a later difference row keeps the salary of the month's first adjustment (corrections fix "
                + "facts, never prices).", example = "20000")
        BigDecimal salary,
        @Schema(description = "D, the calendar days of the work month.", example = "31")
        int daysInMonth,
        @Schema(description = "N, the Fixed Month days saved with the month's latest Salary day credit; empty in "
                + "Calendar mode.", nullable = true, example = "26")
        Integer fixedDays,
        @Schema(description = "M, what one unpaid absence is cut at (salary ÷ M): N in Fixed mode, else D (so "
                + "Calendar mode always works out to 0).", example = "26")
        int absenceDivisor,
        @Schema(description = "E, the assignment's employed days in the month.", example = "31")
        int employedDays,
        @Schema(description = "The month's unpaid absences (U is how many): absent days, excused or not (a leave not "
                + "paid from Earned Leave included), and, once the assignment has ended, working days with no "
                + "attendance.")
        List<LocalDate> unpaidAbsenceDates,
        @Schema(description = "The days paid as Earned Leave (L is how many): never cut, and left out of the salary "
                + "days.")
        List<LocalDate> paidLeaveDates,
        @Schema(description = "The days still waiting when the figure was worked out (a decision pending, or "
                + "attendance missing on an active assignment), not counted yet: when one later turns into an unpaid "
                + "absence, the next adjustment posts the difference.")
        List<LocalDate> waitingDates,
        @Schema(description = "What the month's Salary day credits and their corrections (not forfeited) paid to the "
                + "wallet in the Pay Rate Breakup: the adjustment never takes back more than this.",
                example = "18709.677410")
        BigDecimal paidSalary,
        @Schema(description = "The Salary month formula's adjustment: max(0, S × (E − L) ÷ D − U × S ÷ M) − "
                + "S × (E − L − U) ÷ D, which above its floor is U × S × (1 ÷ D − 1 ÷ M).",
                example = "-248.138958")
        BigDecimal formulaAdjustment,
        @Schema(description = "True when the \"never take back more than was paid\" floor raised the formula's "
                + "figure to −paidSalary.")
        boolean floorApplied,
        @Schema(description = "What the month's adjustments should add up to: the formula's figure, or −paidSalary "
                + "when that is higher.", example = "-248.138958")
        BigDecimal target,
        @Schema(description = "What the month's earlier adjustments (not forfeited) had posted when this one was "
                + "worked out.", example = "0.000000")
        BigDecimal postedBefore,
        @Schema(description = "This credit's amount (its gross and its net): target − postedBefore.",
                example = "-248.138958")
        BigDecimal difference) {

    /** The date lists are copied and can't be changed; a missing one reads as empty. */
    public MonthEndAdjustmentView {
        unpaidAbsenceDates = unpaidAbsenceDates == null ? List.of() : List.copyOf(unpaidAbsenceDates);
        paidLeaveDates = paidLeaveDates == null ? List.of() : List.copyOf(paidLeaveDates);
        waitingDates = waitingDates == null ? List.of() : List.copyOf(waitingDates);
    }

    /** The block of one month-end adjustment credit, from its saved snapshot. */
    public static MonthEndAdjustmentView from(MonthEndAdjustmentSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        return new MonthEndAdjustmentView(snapshot.workMonth(), triggerNamed(snapshot.trigger()), snapshot.salary(),
                snapshot.daysInMonth(), snapshot.fixedDays(), snapshot.absenceDivisor(), snapshot.employedDays(),
                snapshot.unpaidAbsenceDates(), snapshot.paidLeaveDates(), snapshot.waitingDates(),
                snapshot.paidSalary(), snapshot.formulaAdjustment(), snapshot.floorApplied(), snapshot.target(),
                snapshot.postedBefore(), snapshot.difference());
    }

    /** The saved trigger read back by its name; empty for a name this version doesn't know (never a failure). */
    private static MonthEndAdjustmentTrigger triggerNamed(String name) {
        return Arrays.stream(MonthEndAdjustmentTrigger.values())
                .filter(t -> t.name().equals(name))
                .findFirst()
                .orElse(null);
    }
}
