package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.domain.CreditType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Sec 9.4: "Earning calendar: day-wise - company, in, out, job type, gross, PF, ESIC, each deduction with
 * reason, net." {@code companyName}/{@code jobType} (this credit's {@link CreditType}) are here;
 * check-in/check-out ("in, out") are DELIBERATELY NOT - they live in the attendance module's own existing
 * {@code AttendanceReportService.monthlyRegister}, and this module cannot depend on attendance's
 * lookup/application layer without recreating the Spring Modulith cycle {@code PayrollCreditService}'s own
 * Javadoc documents hitting and resolving. A caller (e.g. the admin frontend) combines both reports by
 * date for the full picture - a deliberate, documented boundary, not an oversight.
 */
public record EarningCalendarRowView(
        LocalDate creditDate,
        UUID companyId,
        String companyName,
        CreditType jobType,
        BigDecimal gross,
        BigDecimal employeePf,
        BigDecimal employeeEsic,
        List<DeductionAmount> deductions,
        BigDecimal totalDeductionsApplied,
        BigDecimal net
) {
}
