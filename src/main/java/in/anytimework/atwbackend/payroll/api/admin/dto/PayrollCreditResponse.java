package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.domain.CreditType;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record PayrollCreditResponse(
        UUID id, UUID vacancyApplicationId, UUID workerId, UUID companyId, UUID attendanceId, LocalDate creditDate,
        CreditType creditType, BigDecimal grossEarning, BigDecimal basic, BigDecimal hra, BigDecimal conveyance,
        BigDecimal bonus, BigDecimal el, BigDecimal employeePf, BigDecimal employeeEsic, BigDecimal employerPfTotal,
        BigDecimal employerEsic, BigDecimal gratuity, BigDecimal totalDeductionsApplied, BigDecimal netAmount,
        Integer overtimeMinutes, PayrollCreditStatus status, UUID payrollMonthCloseId, Instant createdAt
) {
    public static PayrollCreditResponse from(PayrollCreditView v) {
        return new PayrollCreditResponse(v.id(), v.vacancyApplicationId(), v.workerId(), v.companyId(), v.attendanceId(),
                v.creditDate(), v.creditType(), v.grossEarning(), v.basic(), v.hra(), v.conveyance(), v.bonus(), v.el(),
                v.employeePf(), v.employeeEsic(), v.employerPfTotal(), v.employerEsic(), v.gratuity(),
                v.totalDeductionsApplied(), v.netAmount(), v.overtimeMinutes(), v.status(), v.payrollMonthCloseId(), v.createdAt());
    }
}
