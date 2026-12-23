package in.anytimework.atwbackend.payroll.statutory.domain;

/**
 * Who pays a statutory row (plan §4.2, D10). A WORKER row is deducted from the worker's payout; a COMPANY row is
 * added to the company bill on top of the wage. The worker's own share is never subtracted from the company bill.
 */
public enum PaidBy {
    WORKER,
    COMPANY
}
