package in.anytimework.atwbackend.payroll.credit.api.admin.dto;

import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.ReleaseKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

/**
 * One payroll credit in the admin list (and a pay slip's {@code lineItems}). Amounts keep 6 decimals; every total is
 * the sum of the credit's lines, so {@code netAmount = grossAmount − workerStatutoryTotal − fundTotal −
 * totalDeductionsApplied}. {@code creditDate} is the day worked and {@code payrollMonth} ({@code yyyy-MM}) the month
 * the credit is paid in; {@code status} is its money state, with {@code releaseKind} and {@code releasedAt} once it is
 * RELEASED (see {@link PayrollCreditView}).
 */
public record PayrollCreditResponse(
        UUID id,
        UUID vacancyApplicationId,
        UUID workerId,
        UUID companyId,
        @Schema(description = "The attendance row the credit came from; empty for a Salary week-off with no "
                + "attendance row (the paid day off of an unworked WEEK_OFF row keeps that row's id) and for a "
                + "MONTH_END_ADJUSTMENT (a month line, not a day).", nullable = true)
        UUID attendanceId,
        @Schema(description = "The day worked (the work date). The earning calendar lists the credit on this date. A "
                + "MONTH_END_ADJUSTMENT is dated on the last employed day of the month it adjusts.")
        LocalDate creditDate,
        @Schema(description = "The month the credit is paid in (yyyy-MM): its pay slip, salary sheet, ECR/ESIC file "
                + "and month close. Normally the work month; a credit made, or released from HELD, after the "
                + "company's work month was fully closed is paid in the first later month that isn't fully closed.",
                example = "2026-12")
        YearMonth payrollMonth,
        @Schema(description = "DAY, SALARY_DAY, OVERTIME, WEEK_OFF_WORK, FESTIVAL_WORK (not produced yet), "
                + "CORRECTION, made by an approved attendance correction (step 2a-2), or MONTH_END_ADJUSTMENT, the "
                + "Fixed-mode month-end adjustment: one per Salary assignment and month, plus a difference row per "
                + "later change; no statutory (step 2b; either sign, net = gross).", example = "SALARY_DAY")
        CreditType creditType,
        @Schema(description = "The vacancy type the credit was paid under: SALARY, DAILY, HOURLY or PIECE_RATE. Only "
                + "Salary pay waits (PENDING) for its month's release or the worker's exit; the others are RELEASED "
                + "at once.", example = "SALARY")
        PayStructureType vacancyType,
        @Schema(description = "The day falls in the vacancy's trial window. Whether it is paid is the status: HELD "
                + "while an unpaid trial is undecided, FORFEITED if it failed. A MONTH_END_ADJUSTMENT is marked when "
                + "it is held with the month's undecided unpaid-trial days (released or forfeited with them).")
        boolean trial,
        @Schema(description = "The credit's money state: HELD (unpaid trial, not payable yet), PENDING (Salary, waits "
                + "for its month's release or the exit), RELEASED (officially credited; the worker's wallet "
                + "counts these) or FORFEITED (the unpaid trial failed).", example = "PENDING")
        PayrollCreditStatus status,
        @Schema(description = "Every earning line added up.")
        BigDecimal grossAmount,
        @Schema(description = "The worker's statutory lines (e.g. Employee PF, Employee ESIC).")
        BigDecimal workerStatutoryTotal,
        @Schema(description = "The company's statutory lines (e.g. Employer EPF/EPS, Employer ESIC, Gratuity), "
                + "billed on top of the wage.")
        BigDecimal companyStatutoryTotal,
        @Schema(description = "The part of the gross paid into the funds (Benefits sent to a fund, e.g. Salary Bonus "
                + "and EL), not to the wallet.")
        BigDecimal fundTotal,
        @Schema(description = "What the deduction walls let through.")
        BigDecimal totalDeductionsApplied,
        @Schema(description = "To the wallet: gross − worker statutory − fund total − deductions.")
        BigDecimal netAmount,
        @Schema(description = "What the engine added to reach the minimum wage (already inside the lines).")
        BigDecimal minWageTopUp,
        @Schema(description = "A Piece Rate day that earned less than the minimum wage and got no top-up (the Piece Rate "
                + "top-up switch is Off); it is on the minimum-wage report. False on every other credit, a topped-up "
                + "day included.")
        boolean belowMinimumWage,
        @Schema(description = "Approved overtime minutes of an OVERTIME credit; empty for every other type.",
                nullable = true)
        Integer overtimeMinutes,
        @Schema(description = "Why a RELEASED credit was released: AT_ONCE (Daily, Hourly or Piece Rate pay, released "
                + "when credited), MONTH_RELEASE (Salary pay, released with its payroll month) or EXIT (Salary pay, "
                + "released at the worker's exit). Empty unless the status is RELEASED.", nullable = true,
                example = "MONTH_RELEASE")
        ReleaseKind releaseKind,
        @Schema(description = "When the credit was released. Empty unless the status is RELEASED.", nullable = true)
        Instant releasedAt,
        @Schema(description = "The credit a CORRECTION fixes (a CORRECTION is made by an approved attendance "
                + "correction, step 2a-2); empty for every other type.", nullable = true) UUID correctsCreditId,
        Instant createdAt
) {
    public static PayrollCreditResponse from(PayrollCreditView v) {
        return new PayrollCreditResponse(v.id(), v.vacancyApplicationId(), v.workerId(), v.companyId(),
                v.attendanceId(), v.creditDate(), v.payrollMonth(), v.creditType(), v.vacancyType(), v.trial(),
                v.status(), v.grossAmount(), v.workerStatutoryTotal(), v.companyStatutoryTotal(), v.fundTotal(),
                v.totalDeductionsApplied(), v.netAmount(), v.minWageTopUp(), v.belowMinimumWage(), v.overtimeMinutes(),
                v.releaseKind(), v.releasedAt(), v.correctsCreditId(), v.createdAt());
    }
}
