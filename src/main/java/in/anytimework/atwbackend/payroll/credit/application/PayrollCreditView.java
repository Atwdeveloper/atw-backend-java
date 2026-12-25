package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.ReleaseKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

/**
 * One payroll credit as the admin screens list it (design §20.4): who, which day, the month it is paid in, which kind
 * of credit, the trial flag, the money state and the money totals. Every total is the sum of the credit's own lines, so
 * {@code netAmount = grossAmount − workerStatutoryTotal − fundTotal − totalDeductionsApplied} always holds. Amounts keep
 * the stored 6 decimals (a single day is never rounded; the month reports round). Unmasked: the controller gates it with
 * {@code payroll.view_credits}. Built from a saved credit only ({@link #from}).
 *
 * @param creditDate            the day worked (the work date): it picks the rates, the minimum wage and the settings
 * @param payrollMonth          the month the credit is paid in (its pay slip, salary sheet, ECR / ESIC file and month
 *                              close): the work month, unless the company's work month was already fully closed when
 *                              the credit was made or released from HELD; then the first later month that isn't
 *                              (plan §18 AJ-17, AL-9)
 * @param vacancyType           the vacancy type the credit was paid under (SALARY, DAILY, HOURLY, PIECE_RATE): only
 *                              Salary pay waits for a release (plan §18 AJ-19)
 * @param trial                 whether the day falls in the vacancy's trial window (whether it is paid is the status:
 *                              HELD while an unpaid trial is undecided, FORFEITED if it failed)
 * @param status                the money state (plan §18 AR-1): HELD, PENDING (Salary pay waiting for its month's
 *                              release or the worker's exit), RELEASED (officially credited; the future wallet reads
 *                              these) or FORFEITED
 * @param fundTotal             the part of the gross paid into the funds (e.g. Salary Bonus and EL), not the wallet
 * @param minWageTopUp          what the engine added to reach the minimum wage (already inside the lines)
 * @param belowMinimumWage      the day earned less than the minimum wage before the top-up
 * @param overtimeMinutes       the approved overtime minutes of an OVERTIME credit; empty for every other type
 * @param releaseKind           why a RELEASED credit was released: AT_ONCE (Daily, Hourly, Piece Rate), MONTH_RELEASE
 *                              (with its payroll month) or EXIT (at the worker's exit); empty unless RELEASED
 * @param releasedAt            when it was released; empty unless RELEASED
 * @param correctsCreditId      the credit a CORRECTION fixes (a CORRECTION is made by an approved attendance
 *                              correction, step 2a-2); empty otherwise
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
        PayStructureType vacancyType,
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
        ReleaseKind releaseKind,
        Instant releasedAt,
        UUID correctsCreditId,
        Instant createdAt
) {

    /** The view of one saved credit (the list, the detail header and the pay slip's line items share it). */
    public static PayrollCreditView from(PayrollCredit c) {
        return new PayrollCreditView(c.getId(), c.getVacancyApplicationId(), c.getWorkerId(), c.getCompanyId(),
                c.getAttendanceId(), c.getCreditDate(), c.getPayrollYearMonth(), c.getCreditType(), c.getVacancyType(),
                c.isTrial(), c.getStatus(), c.getGrossAmount(), c.getWorkerStatutoryTotal(),
                c.getCompanyStatutoryTotal(), c.getFundTotal(), c.getTotalDeductionsApplied(), c.getNetAmount(),
                c.getMinWageTopUp(), c.isBelowMinimumWage(), c.getOvertimeMinutes(), c.getReleaseKind(),
                c.getReleasedAt(), c.getCorrectsCreditId(), c.getCreatedAt());
    }

    /**
     * Whether a credit is "to recover" (plan §18 AS-10, AS-65): a RELEASED correction whose net is below zero, so pay
     * already released is owed back. It is already inside the released totals, and no money moves until the wallet
     * exists. Only a correction can have a negative net. The credit detail and the pay slip use this rule; the
     * corrections list spells the same rule in its SQL ({@code PayrollCreditRepository#findCorrectionRows}).
     */
    public static boolean isToRecover(PayrollCredit c) {
        return c.isCorrection() && c.getStatus() == PayrollCreditStatus.RELEASED && c.getNetAmount().signum() < 0;
    }
}
