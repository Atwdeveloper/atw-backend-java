package in.anytimework.atwbackend.payroll.domain;

/**
 * One {@link PayrollCredit}'s own settlement progress - independent of, but advanced BY,
 * {@link PayrollMonthClose}'s own company-level {@link PayrollMonthCloseState} state machine (Sec 9.2).
 *
 * <ul>
 *   <li>{@link #OPEN} - just computed by the sweep; this credit's company+month is still open (nothing
 *       has closed yet).</li>
 *   <li>{@link #EARNINGS_CLOSED} - this credit's company+month reached Sec 9.2's first close ("earnings
 *       close... salary workers' approved pending earnings become withdrawable"). Stamped alongside
 *       {@link PayrollCredit#getPayrollMonthCloseId()} by {@code PayrollMonthCloseService.closeEarnings}.</li>
 *   <li>{@link #PENDING_WALLET_CREDIT} - this credit's company+month reached Sec 9.2's full/billing close
 *       ("Net -&gt; wallet... per the disbursement setting" - Sec 9.1 step 5). Named for what SHOULD
 *       happen next, not what this codebase can yet do: no wallet module exists (Sec 11, explicitly out of
 *       scope this round - see {@code PayrollCreditService}'s own Javadoc) to actually move money, so this
 *       is this credit's final, stable state for now - a real wallet-crediting step is a follow-up that
 *       reads credits in this state, never a redesign of this status itself.</li>
 * </ul>
 */
public enum PayrollCreditStatus {
    OPEN,
    EARNINGS_CLOSED,
    PENDING_WALLET_CREDIT
}
