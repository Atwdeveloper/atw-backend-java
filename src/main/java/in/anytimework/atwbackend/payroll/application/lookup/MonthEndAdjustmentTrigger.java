package in.anytimework.atwbackend.payroll.application.lookup;

/**
 * What asked payroll to check a Salary month's month-end adjustment
 * ({@link PayrollCreditIngestionService#postMonthEndAdjustment}, payroll redesign step 2b). It changes nothing in the
 * amount: every trigger works the month out the same way. It is saved in the adjustment's snapshot, so staff can see
 * why a difference row was posted.
 */
public enum MonthEndAdjustmentTrigger {
    /** The payroll walk reached the month's last employed day (its main pass, which moves the settled mark on). */
    WALK,
    /** The payroll walk's check pass from the assignment's first day, before it settles the assignment. */
    CHECK,
    /** An approved attendance correction changed a day of the month. */
    CORRECTION,
    /** Earned Leave was drawn for a past day of the month (a leave that was unpaid became paid leave). */
    EL_DRAW,
    /** A day of an ended month was credited by its own event (a late approval, or a day a correction planned). */
    DAY_CREDITED
}
