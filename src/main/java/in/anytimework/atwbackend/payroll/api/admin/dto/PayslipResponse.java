package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.EarningAmountView;
import in.anytimework.atwbackend.payroll.application.PayslipView;
import in.anytimework.atwbackend.payroll.application.StatutoryAmountView;
import in.anytimework.atwbackend.payroll.credit.api.admin.dto.PayrollCreditResponse;
import in.anytimework.atwbackend.payroll.monthend.application.MonthFiguresStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * Spec §9.4 pay slip, from the credit lines (see {@link PayslipView}): one worker's month across every company, payable
 * credits only, with a Corrections block (plan §18 AS-23). The list entries are flat, API-safe records shared with the
 * application layer (no entity inside).
 */
public record PayslipResponse(
        UUID workerId,
        String workerCode,
        String workerName,
        @Schema(description = "The payroll month: the month these credits are paid in. A day is normally paid in the "
                + "month it was worked; one credited after its month was fully closed is paid in the first later month "
                + "that isn't (each line item shows its work date and payroll month).", example = "2026-12")
        YearMonth yearMonth,
        @Schema(description = "One per (component, destination), labelled with the payslip name of the newest Pay "
                + "Structure version used this month; a Benefit paid into its fund is its own entry with goesTo = FUND "
                + "(lineKind COMPONENT). After them, one per (month adjusted, destination) for the Fixed-mode "
                + "month-end adjustments paid this month (step 2b): lineKind MONTH_END_ADJUSTMENT, named \"Month-end "
                + "adjustment (Jan 2027)\" after the month it adjusts (workMonth), no payComponentId or kind, either "
                + "sign.")
        List<EarningAmountView> earnings,
        @Schema(description = "The worker's statutory rows (e.g. Employee PF, Employee ESIC), one per statutory row.")
        List<StatutoryAmountView> workerStatutory,
        @Schema(description = "The company's statutory rows (e.g. Employer EPF, EPS, Employer ESIC, Gratuity).")
        List<StatutoryAmountView> companyStatutory,
        @Schema(description = "One per worker deduction applied this month: its type's payslip name, its reason and "
                + "what it took in total.")
        List<PayslipView.Deduction> deductions,
        BigDecimal totalGross,
        BigDecimal totalWorkerStatutory,
        BigDecimal totalCompanyStatutory,
        BigDecimal totalDeductions,
        @Schema(description = "The part of the gross paid into the funds (e.g. Salary Bonus and EL), not the wallet.")
        BigDecimal totalToFunds,
        @Schema(description = "To the wallet: gross − worker statutory − to funds − deductions.")
        BigDecimal totalNet,
        @Schema(description = "The part of the net still Pending: Salary pay waiting for its month's release or the "
                + "worker's exit. A month total rounded up to the paisa on its own, so with totalReleasedNet it can "
                + "differ from totalNet by a paisa.")
        BigDecimal totalPendingNet,
        @Schema(description = "The part of the net Released (officially credited): Daily, Hourly and Piece Rate pay "
                + "at once, Salary pay with its month's release or at the worker's exit. Rounded up on its own.")
        BigDecimal totalReleasedNet,
        @Schema(description = "Pay already released that is owed back: the net of this month's RELEASED correction "
                + "and month-end adjustment credits that are below zero, as a positive amount; 0.00 when none. An "
                + "adjustment counts only when some of its month's Salary day pay was released before it was (not one "
                + "released together with the month's Salary days). It is already inside totalReleasedNet, so it "
                + "already lowers what the worker can withdraw (wallet v1).", example = "0.00")
        BigDecimal toRecover,
        @Schema(description = "This month's correction credits (made by approved attendance corrections), one per "
                + "credit, by work date: the corrected day, the type of the credit corrected, what changed "
                + "(changeSummary, times in IST), the reason, the signed changes in gross, worker statutory and net "
                + "(6 decimals), the status and toRecover. The month totals above already include them; this block "
                + "only shows them on their own. An empty list when none.")
        List<PayslipView.Correction> corrections,
        @Schema(description = "The payable credits of the month (PENDING and RELEASED), oldest first, unrounded "
                + "(6 decimals). After a company's month is fully closed, its ROUNDING credit (creditType ROUNDING) is "
                + "one of them.")
        List<PayrollCreditResponse> lineItems,
        @Schema(description = "Where the figures come from (month-end rounding, step 2c): PROVISIONAL while any "
                + "company's month isn't fully closed (worked out live, can still change; also a slip with no credit), "
                + "else CLOSED_BEFORE_ROUNDING when any company's month was fully closed before month-end rounding "
                + "existed, else FINAL (frozen at Close fully).")
        MonthFiguresStatus figuresStatus,
        @Schema(description = "Gross − worker statutory − to funds − deductions, before the net is rounded. Left out "
                + "when every company's month was fully closed before month-end rounding existed.",
                nullable = true, example = "2340.62")
        BigDecimal netBeforeRounding,
        @Schema(description = "The Round off line: totalNet − netBeforeRounding (up to the next rupee by default). "
                + "Left out like netBeforeRounding.", nullable = true, example = "0.38")
        BigDecimal roundOff,
        @Schema(description = "Each company's own rounded month (the slip adds them up): its status, how its net was "
                + "rounded, gross, net before rounding, round off and net. Empty when every company's month was fully "
                + "closed before month-end rounding existed.")
        List<PayslipView.CompanyFigures> companies
) {
    public static PayslipResponse from(PayslipView v) {
        return new PayslipResponse(v.workerId(), v.workerCode(), v.workerName(), v.yearMonth(), v.earnings(),
                v.workerStatutory(), v.companyStatutory(), v.deductions(), v.totalGross(), v.totalWorkerStatutory(),
                v.totalCompanyStatutory(), v.totalDeductions(), v.totalToFunds(), v.totalNet(), v.totalPendingNet(),
                v.totalReleasedNet(), v.toRecover(), v.corrections(),
                v.lineItems().stream().map(PayrollCreditResponse::from).toList(), v.figuresStatus(),
                v.netBeforeRounding(), v.roundOff(), v.companies());
    }
}
