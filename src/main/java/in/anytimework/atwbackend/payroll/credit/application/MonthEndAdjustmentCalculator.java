package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.engine.SalaryMonth;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * The arithmetic of a Salary month's month-end adjustment (payroll redesign step 2b, rules R3 and R6): pure, no Spring,
 * no database, so every worked example can be checked alone. {@link MonthEndAdjuster} gathers the inputs under its
 * locks and saves what this returns.
 *
 * <ol>
 *   <li><b>The formula</b>: the engine's Salary month formula, unchanged ({@link SalaryMonth#calculate}), with the
 *       month's employed days less its paid leave days (E − L), its unpaid absences (U) and M (N in Fixed mode, the
 *       days in the month in Calendar mode, where it gives 0). Its own floor (the month never pays below 0) is the
 *       first floor.</li>
 *   <li><b>The second floor</b>: the target is never below −(what the month's Salary days paid to the wallet in
 *       their Pay Rate Breakup), so an adjustment never takes back more than was paid.</li>
 *   <li><b>The difference</b>: the target minus what the month's earlier adjustments already posted; that is what a
 *       new adjustment credit carries.</li>
 * </ol>
 * Every amount is kept to 6 decimals, rounded half up, like every credit amount.
 */
final class MonthEndAdjustmentCalculator {

    private static final int SCALE = 6;

    private MonthEndAdjustmentCalculator() {
    }

    /**
     * Works the month's adjustment out.
     *
     * @throws NullPointerException     when an amount is missing
     * @throws IllegalArgumentException when the inputs can't describe a month (see {@link Input} and
     *                                  {@link SalaryMonth#calculate})
     */
    static Result calculate(Input input) {
        Objects.requireNonNull(input, "input");
        SalaryMonth.Result month = SalaryMonth.calculate(input.salary(), input.daysInMonth(),
                input.employedDays() - input.paidLeaveDays(), input.unpaidAbsences(), input.absenceDivisor());
        BigDecimal formulaAdjustment = money(month.adjustment());
        BigDecimal floor = money(input.paidSalary().max(BigDecimal.ZERO).negate());
        boolean floorApplied = formulaAdjustment.compareTo(floor) < 0;
        BigDecimal target = floorApplied ? floor : formulaAdjustment;
        BigDecimal difference = money(target.subtract(money(input.postedBefore())));
        return new Result(formulaAdjustment, floorApplied, target, difference);
    }

    private static BigDecimal money(BigDecimal amount) {
        return amount.setScale(SCALE, RoundingMode.HALF_UP);
    }

    /**
     * What the month's adjustment is worked out from.
     *
     * @param salary         S: the monthly salary (0 or more)
     * @param daysInMonth    the calendar days of the work month
     * @param absenceDivisor M: N in Fixed mode, else the days in the month
     * @param employedDays   E: the employed days of the month (the window), at most the days in the month
     * @param unpaidAbsences U: the window's unpaid absences
     * @param paidLeaveDays  L: the window's days paid as Earned Leave (0 to E)
     * @param paidSalary     what the month's Salary day credits (and their corrections) paid to the wallet in their Pay
     *                       Rate Breakup; below 0 counts as 0
     * @param postedBefore   the gross of the month's earlier adjustments that aren't forfeited
     */
    record Input(BigDecimal salary, int daysInMonth, int absenceDivisor, int employedDays, int unpaidAbsences,
                 int paidLeaveDays, BigDecimal paidSalary, BigDecimal postedBefore) {

        /**
         * @throws NullPointerException     when an amount is missing
         * @throws IllegalArgumentException when the paid leave days are below 0 or above the employed days
         */
        Input {
            Objects.requireNonNull(salary, "salary");
            Objects.requireNonNull(paidSalary, "paidSalary");
            Objects.requireNonNull(postedBefore, "postedBefore");
            if (paidLeaveDays < 0 || paidLeaveDays > employedDays) {
                throw new IllegalArgumentException("paidLeaveDays must be 0-" + employedDays + ", not "
                        + paidLeaveDays);
            }
        }
    }

    /**
     * The month's adjustment, each amount to 6 decimals.
     *
     * @param formulaAdjustment the Salary month formula's adjustment (after its own floor at a month total of 0)
     * @param floorApplied      whether the "never take back more than was paid" floor raised it
     * @param target            what the month's adjustments should add up to: the formula's, or the floor when that
     *                          is higher
     * @param difference        what a new adjustment credit carries: the target minus what is already posted (0: nothing
     *                          to post)
     */
    record Result(BigDecimal formulaAdjustment, boolean floorApplied, BigDecimal target, BigDecimal difference) {
    }
}
