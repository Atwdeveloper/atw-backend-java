package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * Spec §9.4 pay slip, built from the credit lines (design §20.4): one ATW slip per worker per month, across every
 * company the worker had credits at that month (not one per company). Only payable credits count (PENDING and
 * RELEASED): a HELD credit (unpaid trial not decided yet) and a FORFEITED one are left out (plan §18 AI-18).
 *
 * <p>The month is the payroll month: the slip holds the credits paid in it. Normally those are the days worked in it;
 * a day of an earlier month credited, or released from HELD, after that month was fully closed is paid here too, and a
 * day of this month credited after this month's full close is on a later slip (plan §18 AJ-17, AL-9). Each line item
 * keeps its work date ({@code creditDate}) and shows its {@code payrollMonth}.</p>
 *
 * <p>Every money figure except {@link #lineItems} is a month total, rounded up to the paisa ({@code CEILING}, spec
 * §9.1 "rounded once at month end, per worker, upward"), each on its own, so the totals may differ from the sum of
 * the rounded lists by a paisa or two.</p>
 *
 * @param yearMonth        the payroll month (the month the credits are paid in)
 * @param earnings         one per (component, destination), labelled with the payslip name of the newest Pay
 *                         Structure version used; a Bonus or EL paid into its fund is its own entry with
 *                         {@code goesTo = FUND}
 * @param workerStatutory  the worker's statutory rows (e.g. Employee PF, Employee ESIC), one per statutory row
 * @param companyStatutory the company's statutory rows (e.g. Employer EPF, EPS, Employer ESIC, Gratuity)
 * @param deductions       one per worker deduction applied this month, with its payslip name and reason
 * @param totalToFunds     the part of the gross paid into the funds instead of the wallet
 * @param totalNet         to the wallet: gross − worker statutory − to funds − deductions
 * @param totalPendingNet  the part of the net still Pending (Salary pay waiting for its month's release or the
 *                         worker's exit), a month total rounded up on its own
 * @param totalReleasedNet the part of the net Released, a month total rounded up on its own; with
 *                         {@code totalPendingNet} it can differ from {@code totalNet} by a paisa
 * @param lineItems        the payable credits themselves, oldest work date first, unrounded (6 decimals)
 */
public record PayslipView(
        UUID workerId,
        String workerCode,
        String workerName,
        YearMonth yearMonth,
        List<EarningAmountView> earnings,
        List<StatutoryAmountView> workerStatutory,
        List<StatutoryAmountView> companyStatutory,
        List<Deduction> deductions,
        BigDecimal totalGross,
        BigDecimal totalWorkerStatutory,
        BigDecimal totalCompanyStatutory,
        BigDecimal totalDeductions,
        BigDecimal totalToFunds,
        BigDecimal totalNet,
        BigDecimal totalPendingNet,
        BigDecimal totalReleasedNet,
        List<PayrollCreditView> lineItems
) {

    /**
     * One worker deduction's month total.
     *
     * @param payslipName the deduction type's payslip name (its name when the payslip name is blank)
     * @param reason      why the deduction was raised
     */
    public record Deduction(UUID deductionId, UUID deductionTypeId, String payslipName, String reason,
                            BigDecimal amount) {
    }
}
