package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

/**
 * One payroll credit as the admin screens list it (design §20.4): who, which day, the month it is paid in, which kind
 * of credit, the trial flag, the status and the money totals. Every total is the sum of the credit's own lines, so
 * {@code netAmount = grossAmount − workerStatutoryTotal − fundTotal − totalDeductionsApplied} always holds. Amounts keep
 * the stored 6 decimals (a single day is never rounded; the month reports round). Unmasked: the controller gates it with
 * {@code payroll.view_credits}.
 *
 * @param creditDate            the day worked (the work date): it picks the rates, the minimum wage and the settings
 * @param payrollMonth          the month the credit is paid in (its pay slip, salary sheet, ECR / ESIC file and month
 *                              close): the work month, unless the company's work month was already fully closed when
 *                              the credit was made or released from HELD; then the first later month that isn't
 *                              (plan §18 AJ-17, AL-9)
 * @param trial                 whether the day falls in the vacancy's trial window (whether it is paid is the status:
 *                              HELD while an unpaid trial is undecided, FORFEITED if it failed)
 * @param fundTotal             the part of the gross paid into the funds (e.g. Salary Bonus and EL), not the wallet
 * @param minWageTopUp          what the engine added to reach the minimum wage (already inside the lines)
 * @param belowMinimumWage      the day earned less than the minimum wage before the top-up
 * @param overtimeMinutes       the approved overtime minutes of an OVERTIME credit; empty for every other type
 * @param correctsCreditId      the credit a CORRECTION fixes (Phase 2); empty otherwise
 */
public record PayrollCreditView(
        UUID id,
        UUID vacancyApplicationId,
        UUID workerId,
        UUID companyId,
        UUID attendanceId,
        LocalDate creditDate,
        YearMonth payrollMonth,
        CreditType creditType,
        boolean trial,
        PayrollCreditStatus status,
        BigDecimal grossAmount,
        BigDecimal workerStatutoryTotal,
        BigDecimal companyStatutoryTotal,
        BigDecimal fundTotal,
        BigDecimal totalDeductionsApplied,
        BigDecimal netAmount,
        BigDecimal minWageTopUp,
        boolean belowMinimumWage,
        Integer overtimeMinutes,
        UUID payrollMonthCloseId,
        UUID correctsCreditId,
        Instant createdAt
) {

    /** The view of one saved credit (the list, the detail header and the pay slip's line items share it). */
    public static PayrollCreditView from(PayrollCredit c) {
        return new PayrollCreditView(c.getId(), c.getVacancyApplicationId(), c.getWorkerId(), c.getCompanyId(),
                c.getAttendanceId(), c.getCreditDate(), c.getPayrollYearMonth(), c.getCreditType(), c.isTrial(),
                c.getStatus(), c.getGrossAmount(), c.getWorkerStatutoryTotal(), c.getCompanyStatutoryTotal(),
                c.getFundTotal(), c.getTotalDeductionsApplied(), c.getNetAmount(), c.getMinWageTopUp(),
                c.isBelowMinimumWage(), c.getOvertimeMinutes(), c.getPayrollMonthCloseId(), c.getCorrectsCreditId(),
                c.getCreatedAt());
    }
}
