package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.EarningAmountView;
import in.anytimework.atwbackend.payroll.application.SalarySheetRowView;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * One spec §9.4 salary sheet / register row: one worker's totals over this company's payable credits paid in the month
 * (its payroll month, see {@link SalarySheetRowView}). The list entries are flat, API-safe records shared with the
 * application layer.
 */
public record SalarySheetRowResponse(
        UUID workerId,
        String workerCode,
        String workerName,
        @Schema(description = "The number of distinct work dates among the credits paid this month (a worked "
                + "week-off's two credits are one day). Days of an earlier month paid this month (credited after that "
                + "month's full close) count too, so it can exceed the days in the month.")
        int creditDaysCount,
        BigDecimal totalGross,
        @Schema(description = "One per (component, destination), named as on the newest Pay Structure version used.")
        List<EarningAmountView> earnings,
        @Schema(description = "The part of the gross paid into the funds (e.g. Salary Bonus and EL).")
        BigDecimal totalToFunds,
        BigDecimal totalWorkerStatutory,
        BigDecimal totalCompanyStatutory,
        @Schema(description = "One per (statutory row, payer), worker and company rows together.")
        List<SalarySheetRowView.Statutory> statutory,
        BigDecimal totalDeductions,
        @Schema(description = "To the wallet: gross − worker statutory − to funds − deductions.")
        BigDecimal totalNet,
        @Schema(description = "The part of the net still Pending: Salary pay waiting for its month's release or the "
                + "worker's exit. Rounded up to the paisa on its own, so with releasedNet it can differ from totalNet "
                + "by a paisa.")
        BigDecimal pendingNet,
        @Schema(description = "The part of the net Released (officially credited). Rounded up to the paisa on its "
                + "own.")
        BigDecimal releasedNet
) {
    public static SalarySheetRowResponse from(SalarySheetRowView v) {
        return new SalarySheetRowResponse(v.workerId(), v.workerCode(), v.workerName(), v.creditDaysCount(),
                v.totalGross(), v.earnings(), v.totalToFunds(), v.totalWorkerStatutory(), v.totalCompanyStatutory(),
                v.statutory(), v.totalDeductions(), v.totalNet(), v.pendingNet(), v.releasedNet());
    }
}
