package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.domain.CreditType;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Every {@link PayrollCreditView} field, plus the itemized {@link #deductions} breakdown ({@link
 * DeductionBreakdownResolver}) - the single-credit admin detail view only (never the paginated list, to
 * avoid an extra query per row there - same "split the view from the list" reasoning as every other
 * Summary/full-Response pair in this codebase).
 */
public record PayrollCreditDetailView(
        UUID id,
        UUID vacancyApplicationId,
        UUID workerId,
        UUID companyId,
        UUID attendanceId,
        LocalDate creditDate,
        CreditType creditType,
        BigDecimal grossEarning,
        BigDecimal basic,
        BigDecimal hra,
        BigDecimal conveyance,
        BigDecimal bonus,
        BigDecimal el,
        BigDecimal employeePf,
        BigDecimal employeeEsic,
        BigDecimal employerPfTotal,
        BigDecimal employerEsic,
        BigDecimal gratuity,
        BigDecimal totalDeductionsApplied,
        BigDecimal netAmount,
        Integer overtimeMinutes,
        PayrollCreditStatus status,
        UUID payrollMonthCloseId,
        Instant createdAt,
        List<DeductionAmount> deductions
) {
}
