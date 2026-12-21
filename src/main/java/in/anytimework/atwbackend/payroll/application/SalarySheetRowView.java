package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * One row of the spec §9.4 salary sheet / register ("per company, that company's days only"): one worker's totals over
 * one company's payable credits of the month (HELD and FORFEITED left out, plan §18 AI-18), summed by the database
 * (design §20.4). Every money figure is rounded up to the paisa ({@code CEILING}, spec §9.1), each on its own.
 *
 * @param creditDaysCount the number of distinct days with a credit (a worked week-off's two credits are one day)
 * @param earnings        one per (component, destination), named as on the newest Pay Structure version used
 * @param totalToFunds    the part of the gross paid into the funds (e.g. Salary Bonus and EL)
 * @param statutory       one per (statutory row, payer), worker and company rows together
 * @param totalNet        to the wallet: gross − worker statutory − to funds − deductions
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
        BigDecimal totalNet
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
