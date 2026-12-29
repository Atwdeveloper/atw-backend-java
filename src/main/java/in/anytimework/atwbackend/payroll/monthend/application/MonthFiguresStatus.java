package in.anytimework.atwbackend.payroll.monthend.application;

import java.util.Collection;

/**
 * Where a month's figures on a report come from (step 2c, plan §18 AZ-13). The name is part of the API: never rename.
 */
public enum MonthFiguresStatus {
    /** The company's month isn't fully closed: the figures are worked out live and can still change. */
    PROVISIONAL,
    /** "Close fully" froze the figures (and paid the round off as a ROUNDING credit): they never change. */
    FINAL,
    /**
     * The month was fully closed before step 2c: shown exactly as before, by the interim rule (each figure rounded up
     * to the paisa on its own, plan §18 AI-18), with no round off (C8: no backfill).
     */
    CLOSED_BEFORE_ROUNDING;

    /**
     * The status of figures added up over several companies (the pay slip): PROVISIONAL when any is (or there are
     * none: nothing frozen yet), else CLOSED_BEFORE_ROUNDING when any is, else FINAL.
     */
    public static MonthFiguresStatus combine(Collection<MonthFiguresStatus> statuses) {
        if (statuses.isEmpty() || statuses.contains(PROVISIONAL)) {
            return PROVISIONAL;
        }
        return statuses.contains(CLOSED_BEFORE_ROUNDING) ? CLOSED_BEFORE_ROUNDING : FINAL;
    }
}
