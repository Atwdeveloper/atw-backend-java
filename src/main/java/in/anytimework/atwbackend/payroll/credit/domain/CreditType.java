package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.payroll.engine.CreditKind;

/**
 * The kind of earning one {@link PayrollCredit} is (plan §5, §18 AI-1). Together with the assignment and the date it
 * is an original credit's identity: the sweep never creates the same (assignment, date, type) twice. A
 * {@link #CORRECTION} is left out of that key (the partial unique index {@code uq_payroll_credit_app_date_type}): a day
 * may be corrected any number of times, once per approved correction (plan §18 AS). So is a
 * {@link #MONTH_END_ADJUSTMENT}: its key is its number within its assignment and work month
 * ({@link PayrollCredit#getAdjustmentSeq()}, {@code uq_payroll_credit_adjustment_seq}).
 *
 * <ul>
 *   <li>{@link #DAY} - a worked day of a Daily, Hourly or Piece Rate assignment.</li>
 *   <li>{@link #SALARY_DAY} - one calendar day of a Salary month: every employed day gets one, worked days and
 *       week-offs alike, so a full month pays the whole salary (plan §5 "Salary month").</li>
 *   <li>{@link #OVERTIME} - approved overtime on a worked day (an Extra Pay credit).</li>
 *   <li>{@link #WEEK_OFF_WORK} - the extra pay for working on a week-off (an Extra Pay credit, on top of the day's own
 *       credit).</li>
 *   <li>{@link #FESTIVAL_WORK} - the extra pay for working on a festival, at the festival's own multiplier
 *       (step 2f, plan §18 AY-3; an Extra Pay credit, on top of the day's own credit).</li>
 *   <li>{@link #CORRECTION} - the change an approved correction of a credited day makes to one of the day's original
 *       credits (step 2a, plan §18 AS): positive or negative, linked to the credit it corrects and to its
 *       {@link PayrollCorrection} header, made only by {@link PayrollCredit#correction}. It is paid in the original's
 *       payroll month while that isn't released, else in the first later month that isn't.</li>
 *   <li>{@link #MONTH_END_ADJUSTMENT} - the Fixed-mode month-end adjustment of a Salary assignment's work month (step
 *       2b, plan §18 AU): what Fixed Month days changes in the month's unpaid absences, positive or negative, made
 *       only by {@link PayrollCredit#monthEndAdjustment}. A month line, not a day: it is dated on the month's last
 *       employed day, has no attendance row, and every day-level read leaves it out. A later change posts a new one
 *       for the difference.</li>
 *   <li>{@link #ROUNDING} - the month-end rounding of one worker's month at one company (step 2c, plan §18 AZ): the
 *       pay slip's net minus the exact net of the month's credits, either sign, made only by
 *       {@link PayrollCredit#rounding} when the company's month is fully closed. A month line, not a day: dated on the
 *       payroll month's last day, no attendance row, no lines, RELEASED at once, and every day-level read leaves it
 *       out. One per worker, company and payroll month ({@code uq_payroll_credit_rounding_worker_company_month}).</li>
 * </ul>
 * A trial is not a type: a trial day is a normal credit with {@link PayrollCredit#isTrial()} set (a correction keeps
 * its original's label). The constants are in the order a day's credits are listed (the earning calendar), so a new
 * one goes last.
 */
public enum CreditType {
    DAY(CreditKind.DAY),
    SALARY_DAY(CreditKind.SALARY_DAY),
    OVERTIME(CreditKind.OVERTIME),
    WEEK_OFF_WORK(CreditKind.WEEK_OFF_WORK),
    FESTIVAL_WORK(CreditKind.FESTIVAL_WORK),
    CORRECTION(null),
    MONTH_END_ADJUSTMENT(null),
    ROUNDING(null);

    private final CreditKind engineKind;

    CreditType(CreditKind engineKind) {
        this.engineKind = engineKind;
    }

    /**
     * The engine's credit kind for this type ({@code null} for a correction: the engine works out the original's kind
     * again for the corrected facts, and the correction carries the difference; {@code null} for a month-end
     * adjustment too, which the engine's Salary month formula works out, never a day's run; and for a rounding, which
     * the month-end figures work out).
     */
    public CreditKind engineKind() {
        return engineKind;
    }

    /**
     * Whether this is a month line, never a day of its own: a {@link #MONTH_END_ADJUSTMENT} or a {@link #ROUNDING}. The
     * day-level reads leave these out.
     */
    public boolean monthLine() {
        return this == MONTH_END_ADJUSTMENT || this == ROUNDING;
    }

    /** Whether this is an Extra Pay credit (paid on top of the day's own credit). */
    public boolean extraPay() {
        return this == OVERTIME || this == WEEK_OFF_WORK || this == FESTIVAL_WORK;
    }
}
