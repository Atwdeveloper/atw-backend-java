package in.anytimework.atwbackend.payroll.credit.api.admin.dto;

import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One payroll credit in the admin list (and a pay slip's {@code lineItems}). Amounts keep 6 decimals; every total is
 * the sum of the credit's lines, so {@code netAmount = grossAmount − workerStatutoryTotal − fundTotal −
 * totalDeductionsApplied}.
 */
public record PayrollCreditResponse(
        UUID id,
        UUID vacancyApplicationId,
        UUID workerId,
        UUID companyId,
        @Schema(description = "The attendance row the credit came from; empty for a Salary week-off.", nullable = true)
        UUID attendanceId,
        LocalDate creditDate,
        @Schema(description = "DAY, SALARY_DAY, OVERTIME, WEEK_OFF_WORK, FESTIVAL_WORK (not produced yet) or "
                + "CORRECTION (Phase 2).", example = "SALARY_DAY")
        CreditType creditType,
        @Schema(description = "The day falls in the vacancy's trial window. Whether it is paid is the status: HELD "
                + "while an unpaid trial is undecided, FORFEITED if it failed.")
        boolean trial,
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
        @Schema(description = "The day earned less than the minimum wage before the top-up.")
        boolean belowMinimumWage,
        @Schema(description = "Approved overtime minutes of an OVERTIME credit; empty for every other type.",
                nullable = true)
        Integer overtimeMinutes,
        @Schema(nullable = true) UUID payrollMonthCloseId,
        @Schema(description = "The credit a CORRECTION fixes (Phase 2).", nullable = true) UUID correctsCreditId,
        Instant createdAt
) {
    public static PayrollCreditResponse from(PayrollCreditView v) {
        return new PayrollCreditResponse(v.id(), v.vacancyApplicationId(), v.workerId(), v.companyId(),
                v.attendanceId(), v.creditDate(), v.creditType(), v.trial(), v.status(), v.grossAmount(),
                v.workerStatutoryTotal(), v.companyStatutoryTotal(), v.fundTotal(), v.totalDeductionsApplied(),
                v.netAmount(), v.minWageTopUp(), v.belowMinimumWage(), v.overtimeMinutes(), v.payrollMonthCloseId(),
                v.correctsCreditId(), v.createdAt());
    }
}
