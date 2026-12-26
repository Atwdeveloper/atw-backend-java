package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * One row of the spec §9.4 earning calendar ("day-wise - company, in, out, job type, gross, PF, ESIC, each deduction
 * with reason, net"), one per credit for a day worked in the worker's month, whatever its status (design §20.4): a
 * worked week-off has two rows (the day and the week-off work), an unpaid trial's HELD rows are listed with their
 * status. Day figures keep their 6 decimals (a single day is never "month end").
 *
 * <p>The calendar goes by work date ({@code creditDate}), not by the month a credit is paid in: it is day-wise and is
 * read next to the attendance register by date. A credit made, or released from HELD, after its work month was fully
 * closed is paid in a later month (plan §18 AJ-17, AL-9); its row stays on its work date and shows that month in
 * {@code payrollMonth}, and it is on that later month's pay slip, salary sheet and ECR / ESIC file.</p>
 *
 * <p>A correction credit (plan §18 AS-23, step 2a-2) is a row of its own on the day it corrects, marked
 * {@code correction} and pointing at the credit it corrects ({@code correctsCreditId}); its amounts are the signed
 * changes, and its {@code payrollMonth} is the month it is paid in (the corrected day's month, or a later one when that
 * month was already released).</p>
 *
 * <p>A month-end adjustment credit (step 2b, plan §18 AU: in Fixed Month days mode, the change to the cut for the
 * month's unpaid absences) is a month line, not a day worked: a row of its own dated on the month's last employed
 * day, listed after everything else on that date ({@code jobType} = {@code MONTH_END_ADJUSTMENT}, either sign, no
 * statutory and no deductions). A later difference row of the same month is dated the same way, after the earlier
 * ones on that date.</p>
 *
 * <p>Check-in and check-out ("in, out") are not here on purpose: they live in the attendance module's monthly register
 * ({@code GET /admin/attendance/reports/monthly}), and payroll never reads attendance code (the module rules). The
 * frontend joins the two reports by date.</p>
 *
 * @param creditDate       the day worked; for a month-end adjustment, the month's last employed day
 * @param payrollMonth     the month the credit is paid in: the work month, or a later one (see above)
 * @param jobType          the credit's type (DAY, SALARY_DAY, OVERTIME, WEEK_OFF_WORK, ..., CORRECTION,
 *                         MONTH_END_ADJUSTMENT)
 * @param correction       whether the row is a correction credit (its amounts are signed changes)
 * @param correctsCreditId the credit a correction row corrects; empty for every other row
 * @param trial            whether the day falls in the vacancy's trial window (a month-end adjustment: whether it was
 *                         saved HELD with the month's undecided unpaid-trial days)
 * @param workerStatutory  the worker's own statutory lines on this credit (e.g. Employee PF, Employee ESIC)
 * @param fundTotal        the part of the gross paid into the funds (e.g. Salary Bonus and EL)
 * @param deductions       what each worker deduction took from this credit, with its reason
 */
public record EarningCalendarRowView(
        UUID creditId,
        LocalDate creditDate,
        YearMonth payrollMonth,
        UUID companyId,
        String companyName,
        CreditType jobType,
        boolean correction,
        UUID correctsCreditId,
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
