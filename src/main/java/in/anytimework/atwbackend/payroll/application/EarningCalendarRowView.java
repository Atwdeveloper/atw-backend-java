package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One row of the spec §9.4 earning calendar ("day-wise - company, in, out, job type, gross, PF, ESIC, each deduction
 * with reason, net"), one per credit of the worker's month, whatever its status (design §20.4): a worked week-off has
 * two rows (the day and the week-off work), an unpaid trial's HELD rows are listed with their status. Day figures keep
 * their 6 decimals (a single day is never "month end").
 *
 * <p>Check-in and check-out ("in, out") are not here on purpose: they live in the attendance module's monthly register
 * ({@code GET /admin/attendance/reports/monthly}), and payroll never reads attendance code (the module rules). The
 * frontend joins the two reports by date.</p>
 *
 * @param jobType         the credit's type (DAY, SALARY_DAY, OVERTIME, WEEK_OFF_WORK, ...)
 * @param trial           whether the day falls in the vacancy's trial window
 * @param workerStatutory the worker's own statutory lines on this credit (e.g. Employee PF, Employee ESIC)
 * @param fundTotal       the part of the gross paid into the funds (e.g. Salary Bonus and EL)
 * @param deductions      what each worker deduction took from this credit, with its reason
 */
public record EarningCalendarRowView(
        UUID creditId,
        LocalDate creditDate,
        UUID companyId,
        String companyName,
        CreditType jobType,
        boolean trial,
        PayrollCreditStatus status,
        BigDecimal gross,
        List<StatutoryAmountView> workerStatutory,
        BigDecimal workerStatutoryTotal,
        BigDecimal fundTotal,
        List<DeductionAmount> deductions,
        BigDecimal totalDeductionsApplied,
        BigDecimal net
) {
}
