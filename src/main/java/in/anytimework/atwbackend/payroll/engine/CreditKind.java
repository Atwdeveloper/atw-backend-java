package in.anytimework.atwbackend.payroll.engine;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;

/**
 * What one engine run works out (plan §5 step 2, "earning for the credit"). Real payroll saves one credit per worked
 * day, per Salary employed day, and per Extra Pay event; Try it and the activation sample use {@link #DAY} and
 * {@link #SALARY_MONTH}.
 *
 * <p><b>Day credits</b> ({@link #DAY}, {@link #SALARY_DAY}, {@link #SALARY_MONTH}) run the split (plan §5 steps
 * 3-6) and pay the worked-shift and night-shift Extra Pay. <b>Extra Pay credits</b> ({@link #OVERTIME},
 * {@link #WEEK_OFF_WORK}, {@link #FESTIVAL_WORK}) are never split: the engine works out the same day's split only to
 * know the day pay, then pays just the Extra Pay items of the credit's own event (plan §5: "Extra Pay credits are
 * never split, so they skip steps 3-6").</p>
 */
public enum CreditKind {

    /** A worked day of a Daily, Hourly or Piece Rate vacancy: one shift. */
    DAY(null),
    /**
     * One employed calendar day of a Salary month (plan §5 "Salary month"): worth salary ÷ days in month, on a working
     * day, a week-off or a festival alike. It carries the shift events only when the worker worked that day.
     */
    SALARY_DAY(null),
    /** Try it's Salary sample: a whole month of the salary with its worked shifts. Never saved as a credit. */
    SALARY_MONTH(null),
    /** Approved overtime hours of one day: the Overtime Pay item × the hours. */
    OVERTIME(PayEvent.OVERTIME_HOURS),
    /** Work on a week-off day: every Extra Pay item paid when a week-off is worked. */
    WEEK_OFF_WORK(PayEvent.WEEK_OFF_WORKED),
    /** Work on a company festival: every Extra Pay item paid when a festival is worked. */
    FESTIVAL_WORK(PayEvent.FESTIVAL_WORKED);

    private final PayEvent event;

    CreditKind(PayEvent event) {
        this.event = event;
    }

    /** The event an Extra Pay credit pays, or {@code null} for a day credit. */
    public PayEvent event() {
        return event;
    }

    /** Whether this is an Extra Pay credit (never split; only its own event's Extra Pay is paid). */
    public boolean extraPayCredit() {
        return event != null;
    }

    /**
     * Whether a credit of this kind may be worked out for a structure of {@code type}: {@link #SALARY_DAY} and
     * {@link #SALARY_MONTH} only for Salary, {@link #DAY} for every other type, the Extra Pay credits for all.
     */
    public boolean fits(PayStructureType type) {
        return switch (this) {
            case SALARY_DAY, SALARY_MONTH -> type == PayStructureType.SALARY;
            case DAY -> type != PayStructureType.SALARY;
            case OVERTIME, WEEK_OFF_WORK, FESTIVAL_WORK -> true;
        };
    }
}
