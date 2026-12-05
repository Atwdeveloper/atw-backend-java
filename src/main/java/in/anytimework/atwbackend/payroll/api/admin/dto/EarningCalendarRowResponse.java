package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.EarningCalendarRowView;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.domain.CreditType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Sec 9.4 earning calendar row - see {@link EarningCalendarRowView}'s own Javadoc for the deliberate
 * check-in/check-out omission (that lives in the attendance module's own monthly register report).
 * {@code deductions} is {@link DeductionAmount} straight from the lookup seam, not re-wrapped in another
 * DTO - it is already a flat, API-safe shape (no entity reference) shared with the admin deduction surface.
 */
public record EarningCalendarRowResponse(
        LocalDate creditDate, UUID companyId, String companyName, CreditType jobType, BigDecimal gross,
        BigDecimal employeePf, BigDecimal employeeEsic, List<DeductionAmount> deductions,
        BigDecimal totalDeductionsApplied, BigDecimal net
) {
    public static EarningCalendarRowResponse from(EarningCalendarRowView v) {
        return new EarningCalendarRowResponse(v.creditDate(), v.companyId(), v.companyName(), v.jobType(), v.gross(),
                v.employeePf(), v.employeeEsic(), v.deductions(), v.totalDeductionsApplied(), v.net());
    }
}
