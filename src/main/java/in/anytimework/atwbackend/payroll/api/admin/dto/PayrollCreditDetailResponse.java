package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.PayrollCreditDetailView;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.domain.CreditType;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** {@link PayrollCreditResponse}'s fields plus the itemized {@code deductions} breakdown - which deduction(s), how much each actually contributed, and why - for the single-credit detail endpoint only. */
public record PayrollCreditDetailResponse(
        UUID id, UUID vacancyApplicationId, UUID workerId, UUID companyId, UUID attendanceId, LocalDate creditDate,
        CreditType creditType, BigDecimal grossEarning, BigDecimal basic, BigDecimal hra, BigDecimal conveyance,
        BigDecimal bonus, BigDecimal el, BigDecimal employeePf, BigDecimal employeeEsic, BigDecimal employerPfTotal,
        BigDecimal employerEsic, BigDecimal gratuity, BigDecimal totalDeductionsApplied, BigDecimal netAmount,
        Integer overtimeMinutes, PayrollCreditStatus status, UUID payrollMonthCloseId, Instant createdAt,
        List<DeductionAmount> deductions
) {
    public static PayrollCreditDetailResponse from(PayrollCreditDetailView v) {
        return new PayrollCreditDetailResponse(v.id(), v.vacancyApplicationId(), v.workerId(), v.companyId(), v.attendanceId(),
                v.creditDate(), v.creditType(), v.grossEarning(), v.basic(), v.hra(), v.conveyance(), v.bonus(), v.el(),
                v.employeePf(), v.employeeEsic(), v.employerPfTotal(), v.employerEsic(), v.gratuity(),
                v.totalDeductionsApplied(), v.netAmount(), v.overtimeMinutes(), v.status(), v.payrollMonthCloseId(),
                v.createdAt(), v.deductions());
    }
}
