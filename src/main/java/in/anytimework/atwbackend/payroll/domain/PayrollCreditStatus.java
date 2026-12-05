package in.anytimework.atwbackend.payroll.domain;

/**
 * One {@link PayrollCredit}'s own settlement progress - independent of, but advanced BY,
 * {@link PayrollMonthClose}'s own company-level {@link PayrollMonthCloseState} state machine (Sec 9.2).
 *
 * <ul>
 *   <li>{@link #HELD} - computed and saved with its real, final amount, but not yet payable: this credit
 *       belongs to an UNPAID trial window ({@code Vacancy.trialPeriodPaid == false}) whose pass/fail
 *       outcome is not yet known. Flips to {@link #OPEN} the moment {@code
 *       attendance.application.AttendanceService#isTrialPassed} reports the trial passed, or to
 *       {@link #FORFEITED} if the assignment ends first without passing - both transitions are driven by
 *       {@code attendance.application.PayrollCreditSweepService}'s own daily sweep (Sec 5.5's "trial
 *       outcome is only ever finally settled at that point" rule). Excluded from both
 *       {@code PayrollMonthCloseService} queries automatically (they only ever select {@code OPEN}/
 *       {@code EARNINGS_CLOSED}) and from {@link PayrollCreditRepository#sumEmployeePf}'s running monthly
 *       PF cap (nothing has actually been deducted from anyone yet) - so a held credit can never be swept
 *       into a month-close, or reserve PF-cap headroom against other credits, while its outcome is still
 *       pending.</li>
 *   <li>{@link #OPEN} - just computed by the sweep (or just released from {@link #HELD}); this credit's
 *       company+month is still open (nothing has closed yet).</li>
 *   <li>{@link #EARNINGS_CLOSED} - this credit's company+month reached Sec 9.2's first close ("earnings
 *       close... salary workers' approved pending earnings become withdrawable"). Stamped alongside
 *       {@link PayrollCredit#getPayrollMonthCloseId()} by {@code PayrollMonthCloseService.closeEarnings}.</li>
 *   <li>{@link #PENDING_WALLET_CREDIT} - this credit's company+month reached Sec 9.2's full/billing close
 *       ("Net -&gt; wallet... per the disbursement setting" - Sec 9.1 step 5). Named for what SHOULD
 *       happen next, not what this codebase can yet do: no wallet module exists (Sec 11, explicitly out of
 *       scope this round - see {@code PayrollCreditService}'s own Javadoc) to actually move money, so this
 *       is this credit's final, stable state for now - a real wallet-crediting step is a follow-up that
 *       reads credits in this state, never a redesign of this status itself.</li>
 *   <li>{@link #FORFEITED} - this credit's unpaid trial failed (the assignment ended before passing): the
 *       worker never receives this amount. A genuinely TERMINAL state, like {@link #PENDING_WALLET_CREDIT} -
 *       never read by any month-close/wallet/PF-cap step, kept purely for audit/traceability (so a report
 *       can show "this day was worked and computed, but forfeited on trial failure" rather than the row
 *       simply vanishing).</li>
 * </ul>
 */
public enum PayrollCreditStatus {
    HELD,
    OPEN,
    EARNINGS_CLOSED,
    PENDING_WALLET_CREDIT,
    FORFEITED
}
