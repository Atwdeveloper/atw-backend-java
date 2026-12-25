package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.EarningCalendarRowView;
import in.anytimework.atwbackend.payroll.application.StatutoryAmountView;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * One spec §9.4 earning calendar row: one credit for a day worked in the worker's month, any status (see
 * {@link EarningCalendarRowView}, including why check-in / check-out are not here and why the calendar goes by work
 * date). {@code workerStatutory} and {@code deductions} are flat, API-safe records shared with the application layer.
 */
public record EarningCalendarRowResponse(
        UUID creditId,
        @Schema(description = "The day worked; the calendar is by work date.")
        LocalDate creditDate,
        @Schema(description = "The month the credit is paid in (yyyy-MM): its pay slip, salary sheet and ECR/ESIC "
                + "file. Normally the work month; a credit made, or released from HELD, after the work month was "
                + "fully closed is paid in the first later month that isn't fully closed.", example = "2026-12")
        YearMonth payrollMonth,
        UUID companyId,
        String companyName,
        @Schema(description = "The credit type (DAY, SALARY_DAY, OVERTIME, WEEK_OFF_WORK, ..., CORRECTION).")
        CreditType jobType,
        @Schema(description = "True for a correction credit (made by an approved attendance correction): a row of its "
                + "own on the day it corrects, with signed amounts; payrollMonth is the month it is paid in.")
        boolean correction,
        @Schema(description = "The credit a correction row corrects; empty for every other row.", nullable = true)
        UUID correctsCreditId,
        @Schema(description = "The day falls in the vacancy's trial window.")
        boolean trial,
        PayrollCreditStatus status,
        BigDecimal gross,
        @Schema(description = "The worker's own statutory lines on this credit (e.g. Employee PF, Employee ESIC).")
        List<StatutoryAmountView> workerStatutory,
        BigDecimal workerStatutoryTotal,
        @Schema(description = "The part of the gross paid into the funds (e.g. Salary Bonus and EL).")
        BigDecimal fundTotal,
        @Schema(description = "What each worker deduction took from this credit, with its reason.")
        List<DeductionAmount> deductions,
        BigDecimal totalDeductionsApplied,
        BigDecimal net
) {
    public static EarningCalendarRowResponse from(EarningCalendarRowView v) {
        return new EarningCalendarRowResponse(v.creditId(), v.creditDate(), v.payrollMonth(), v.companyId(),
                v.companyName(), v.jobType(), v.correction(), v.correctsCreditId(), v.trial(), v.status(), v.gross(),
                v.workerStatutory(),
                v.workerStatutoryTotal(), v.fundTotal(), v.deductions(), v.totalDeductionsApplied(), v.net());
    }
}
