package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.EarningAmountView;
import in.anytimework.atwbackend.payroll.application.SalarySheetRowView;
import in.anytimework.atwbackend.payroll.monthend.application.MonthFiguresStatus;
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
        @Schema(description = "The days counted this month: a date counts only when the worker has a DAY or "
                + "SALARY_DAY credit for it paid this month and that credit plus its corrections paid this month nets "
                + "above zero in gross. A day corrected to Absent drops out; a date whose only credit paid this month "
                + "is extra pay (e.g. overtime approved a month late) doesn't count; a worked week-off is one day. A "
                + "correction paid in a later month never adds or removes a day here (a closed month never changes; "
                + "the later month shows the money only). Days of an earlier month paid this month (credited after "
                + "that month's full close) count too, so it can exceed the days in the month. A month-end adjustment "
                + "is never a day. Interim rule, for the CA to confirm.")
        int creditDaysCount,
        BigDecimal totalGross,
        @Schema(description = "One per (component, destination), named as on the newest Pay Structure version used "
                + "(lineKind COMPONENT). Then, when the worker has Fixed-mode month-end adjustments paid this month "
                + "(step 2b), one \"Month-end adjustment\" entry adding them up whatever months they adjust: lineKind "
                + "MONTH_END_ADJUSTMENT, no payComponentId, kind or workMonth, either sign.")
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
        BigDecimal releasedNet,
        @Schema(description = "Where the row's figures come from (month-end rounding, step 2c): PROVISIONAL (month "
                + "not fully closed: worked out live, can still change), FINAL (frozen at Close fully) or "
                + "CLOSED_BEFORE_ROUNDING (fully closed before month-end rounding existed: shown as before).")
        MonthFiguresStatus figuresStatus,
        @Schema(description = "Gross − worker statutory − to funds − deductions, before the net is rounded. Left out "
                + "for CLOSED_BEFORE_ROUNDING.", nullable = true, example = "2340.62")
        BigDecimal netBeforeRounding,
        @Schema(description = "The Round off line: totalNet − netBeforeRounding. Left out for "
                + "CLOSED_BEFORE_ROUNDING.", nullable = true, example = "0.38")
        BigDecimal roundOff
) {
    public static SalarySheetRowResponse from(SalarySheetRowView v) {
        return new SalarySheetRowResponse(v.workerId(), v.workerCode(), v.workerName(), v.creditDaysCount(),
                v.totalGross(), v.earnings(), v.totalToFunds(), v.totalWorkerStatutory(), v.totalCompanyStatutory(),
                v.statutory(), v.totalDeductions(), v.totalNet(), v.pendingNet(), v.releasedNet(), v.figuresStatus(),
                v.netBeforeRounding(), v.roundOff());
    }
}
