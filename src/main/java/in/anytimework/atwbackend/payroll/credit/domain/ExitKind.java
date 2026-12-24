package in.anytimework.atwbackend.payroll.credit.domain;

/**
 * How a Salary assignment's worker left, as its {@link PayrollExitRelease} marker records it (plan §18 AJ-21, AR-10,
 * AR-11). It decides which days the exit releases.
 *
 * <ul>
 *   <li>{@link #ENDED} - the assignment ended (an auto-exit, a removal by the company, a day-1 no-show, an extension
 *       clash): every credit it has or ever gets is released. Final: a marker never goes back from ENDED.</li>
 *   <li>{@link #VACANCY_END_DATE} - the assignment didn't end, but its vacancy's end date passed (App Flow §13.3 lists
 *       "vacancy end" as an exit): the credits for days up to that end date are released. An extension moves the end
 *       date later, so the added days wait for their month's release again until the new end date passes too.</li>
 * </ul>
 */
public enum ExitKind {
    ENDED,
    VACANCY_END_DATE
}
