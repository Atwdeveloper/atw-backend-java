package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * One row of the spec §9.4 salary sheet / register ("per company, that company's days only"): one worker's totals over
 * one company's payable credits paid in the month (its payroll month; HELD and FORFEITED left out, plan §18 AI-18),
 * summed by the database (design §20.4). Every money figure is rounded up to the paisa ({@code CEILING}, spec §9.1),
 * each on its own.
 *
 * <p>The month's credits include days of an earlier month that were credited, or released from HELD, after that
 * month was fully closed (plan §18 AJ-17, AL-9); a day of this month credited after this month's full close is on a
 * later month's sheet. The pay slip's line items show each credit's work date and payroll month.</p>
 *
 * @param creditDaysCount the number of distinct work dates among the credits paid this month (a worked week-off's two
 *                        credits are one day). Earlier-month days paid this month count too, so it can exceed the
 *                        days in the month; a day whose extra pay (e.g. overtime) was paid a month later counts in
 *                        both months
 * @param earnings        one per (component, destination), named as on the newest Pay Structure version used
 * @param totalToFunds    the part of the gross paid into the funds (e.g. Salary Bonus and EL)
 * @param statutory       one per (statutory row, payer), worker and company rows together
 * @param totalNet        to the wallet: gross − worker statutory − to funds − deductions
 * @param pendingNet      the part of the net still Pending (Salary pay waiting for its month's release or the
 *                        worker's exit), rounded up on its own
 * @param releasedNet     the part of the net Released, rounded up on its own (with {@code pendingNet} it can differ
 *                        from {@code totalNet} by a paisa)
 */
public record SalarySheetRowView(
        UUID workerId,
        String workerCode,
        String workerName,
        int creditDaysCount,
        BigDecimal totalGross,
        List<EarningAmountView> earnings,
        BigDecimal totalToFunds,
        BigDecimal totalWorkerStatutory,
        BigDecimal totalCompanyStatutory,
        List<Statutory> statutory,
        BigDecimal totalDeductions,
        BigDecimal totalNet,
        BigDecimal pendingNet,
        BigDecimal releasedNet
) {

    /**
     * One statutory row's month total for one payer.
     *
     * @param categoryCode the statutory category, e.g. {@code EPF}
     * @param name         the statutory row's name on the newest rate row used that month
     */
    public record Statutory(UUID statutoryComponentId, String categoryCode, String name, PaidBy paidBy,
                            BigDecimal amount) {
    }
}
