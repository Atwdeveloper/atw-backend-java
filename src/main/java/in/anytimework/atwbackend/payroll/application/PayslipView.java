package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * Spec §9.4 pay slip, built from the credit lines (design §20.4): one ATW slip per worker per month, across every
 * company the worker had credits at that month (not one per company). Only payable credits count (OPEN,
 * EARNINGS_CLOSED, PENDING_WALLET_CREDIT): a HELD credit (unpaid trial not decided yet) and a FORFEITED one are left
 * out (plan §18 AI-18).
 *
 * <p>Every money figure except {@link #lineItems} is a month total, rounded up to the paisa ({@code CEILING}, spec
 * §9.1 "rounded once at month end, per worker, upward"), each on its own, so the totals may differ from the sum of
 * the rounded lists by a paisa or two.</p>
 *
 * @param earnings         one per (component, destination), labelled with the payslip name of the newest Pay
 *                         Structure version used; a Bonus or EL paid into its fund is its own entry with
 *                         {@code goesTo = FUND}
 * @param workerStatutory  the worker's statutory rows (e.g. Employee PF, Employee ESIC), one per statutory row
 * @param companyStatutory the company's statutory rows (e.g. Employer EPF, EPS, Employer ESIC, Gratuity)
 * @param deductions       one per worker deduction applied this month, with its payslip name and reason
 * @param totalToFunds     the part of the gross paid into the funds instead of the wallet
 * @param totalNet         to the wallet: gross − worker statutory − to funds − deductions
 * @param lineItems        the payable credits themselves, oldest first, unrounded (6 decimals)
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
