package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.CreditType;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** The admin-facing read model of one {@code PayrollCredit} row - every field, unmasked (gated by {@code payroll.view_credits} at the controller). */
public record PayrollCreditView(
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
        Instant createdAt
) {
}
