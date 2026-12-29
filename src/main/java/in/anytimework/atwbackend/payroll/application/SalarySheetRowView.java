package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.monthend.application.MonthFiguresStatus;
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
 * later month's sheet. The pay slip's line items show each credit's work date and payroll month. Correction credits
 * paid this month are in the money figures like any other credit (their amounts are signed, plan §18 AS-23), and so
 * are month-end adjustments (step 2b, either sign), which add one "Month-end adjustment" earnings row and never a
 * day.</p>
 *
 * @param creditDaysCount the days counted this month (plan §18 AS-64): a date counts only when the worker has a
 *                        {@code DAY} or {@code SALARY_DAY} credit for it paid this month and that credit plus its
 *                        corrections paid this month nets above zero in gross. So a day corrected to Absent drops
 *                        out, a date whose only credit paid this month is extra pay (e.g. overtime approved a month
 *                        late) doesn't count, and a worked week-off is one day. A correction paid in a later month
 *                        never adds or removes a day here: a closed month's count never changes, and the later month
 *                        shows the money only. Earlier-month days paid this month count too, so it can exceed the days
 *                        in the month. Interim, for the CA to confirm (plan §17 item 28)
 * @param earnings        one per (component, destination), named as on the newest Pay Structure version used; then,
 *                        when the worker has month-end adjustments paid this month (step 2b), one "Month-end
 *                        adjustment" row adding them up, whatever months they adjust (no component, no work month)
 * @param totalToFunds    the part of the gross paid into the funds (e.g. Salary Bonus and EL)
 * @param statutory       one per (statutory row, payer), worker and company rows together
 * @param totalNet        to the wallet: gross − worker statutory − to funds − deductions
 * @param pendingNet      the part of the net still Pending (Salary pay waiting for its month's release or the
 *                        worker's exit), rounded up on its own
 * @param releasedNet     the part of the net Released, rounded up on its own (with {@code pendingNet} it can differ
 *                        from {@code totalNet} by a paisa)
 * @param figuresStatus   where the row's figures come from (step 2c, plan §18 AZ-13): PROVISIONAL (month not fully
 *                        closed: rule P worked out live), FINAL (frozen at "Close fully") or CLOSED_BEFORE_ROUNDING
 *                        (fully closed before step 2c: each figure rounded up to the paisa on its own, as before)
 * @param netBeforeRounding gross − worker statutory − to funds − deductions, before the net's rounding; {@code null}
 *                        for CLOSED_BEFORE_ROUNDING
 * @param roundOff        {@code totalNet} − {@code netBeforeRounding}; {@code null} for CLOSED_BEFORE_ROUNDING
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
        BigDecimal releasedNet,
        MonthFiguresStatus figuresStatus,
        BigDecimal netBeforeRounding,
        BigDecimal roundOff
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
