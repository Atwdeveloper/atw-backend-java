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
import java.util.function.Supplier;

/**
 * One payroll credit as the admin screens list it (design §20.4): who, which day, the month it is paid in, which kind
 * of credit, the trial flag, the money state and the money totals. Every total is the sum of the credit's own lines, so
 * {@code netAmount = grossAmount − workerStatutoryTotal − fundTotal − totalDeductionsApplied} always holds. Amounts keep
 * the stored 6 decimals (a single day is never rounded; the month reports round). Unmasked: the controller gates it with
 * {@code payroll.view_credits}. Built from a saved credit only ({@link #from}).
 *
 * @param attendanceId          the attendance row the credit came from; empty for a Salary week-off without one and
 *                              for a month-end adjustment
 * @param creditDate            the day worked (the work date): it picks the rates, the minimum wage and the settings;
 *                              for a month-end adjustment, the last employed day of the month it adjusts
 * @param payrollMonth          the month the credit is paid in (its pay slip, salary sheet, ECR / ESIC file and month
 *                              close): the work month, unless the company's work month was already fully closed when
 *                              the credit was made or released from HELD; then the first later month that isn't
 *                              (plan §18 AJ-17, AL-9)
 * @param vacancyType           the vacancy type the credit was paid under (SALARY, DAILY, HOURLY, PIECE_RATE): only
 *                              Salary pay waits for a release (plan §18 AJ-19)
 * @param trial                 whether the day falls in the vacancy's trial window (whether it is paid is the status:
 *                              HELD while an unpaid trial is undecided, FORFEITED if it failed); a month-end adjustment
 *                              is labelled trial exactly when it was saved HELD, with the month's undecided trial days
 * @param status                the money state (plan §18 AR-1): HELD, PENDING (Salary pay waiting for its month's
 *                              release or the worker's exit), RELEASED (officially credited; the worker's wallet
 *                              counts these) or FORFEITED
 * @param fundTotal             the part of the gross paid into the funds (e.g. Salary Bonus and EL), not the wallet
 * @param minWageTopUp          what the engine added to reach the minimum wage (already inside the lines)
 * @param belowMinimumWage      a Piece Rate day below the minimum wage with no top-up (the switch is Off)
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
     * Whether a credit is "to recover" (plan §18 AS-10, AS-65): a RELEASED credit whose net is below zero and that
     * lowers pay released before it, so that pay is owed back. It is already inside the released totals, so it already
     * lowers what the worker can withdraw. Only a correction, a month-end adjustment and a rounding can have a negative net.
     * <ul>
     *   <li>A correction always lowers pay released before it (its original's).</li>
     *   <li>A rounding (step 2c, plan §18 AZ-11) always does too: it is posted at Close fully, when the whole month was
     *       already released.</li>
     *   <li>A month-end adjustment (step 2b) only when some of its month's Salary day pay was released before it
     *       was ({@code monthSalaryFirstReleasedAt} before its own release): a leaver's adjustment posted after the
     *       exit released the month's days, or a difference posted after its month's release and paid in a later
     *       month. One released in the same batch as the month's Salary days (the month's release, the exit, or a
     *       trial's release: each stamps one time on everything it releases) was netted there, so nothing is owed
     *       back.</li>
     * </ul>
     * The credit detail and the pay slip use this rule; the corrections list spells it for corrections in its SQL
     * ({@code PayrollCreditRepository#findCorrectionRows}).
     *
     * @param monthSalaryFirstReleasedAt when the first Salary day credit of the adjustment's work month was released
     *                                   ({@code PayrollCreditRepository#findFirstSalaryDayRelease}), {@code null} when
     *                                   none is; asked only for a RELEASED month-end adjustment below zero
     */
    public static boolean isToRecover(PayrollCredit c, Supplier<Instant> monthSalaryFirstReleasedAt) {
        if (c.getStatus() != PayrollCreditStatus.RELEASED || c.getNetAmount().signum() >= 0) {
            return false;
        }
        if (c.isCorrection() || c.isRounding()) {
            // A rounding below zero (step 2c, AZ-11) is posted at Close fully, after the whole month was released.
            return true;
        }
        if (!c.isMonthEndAdjustment()) {
            return false;
        }
        Instant firstSalaryRelease = monthSalaryFirstReleasedAt.get();
        return firstSalaryRelease != null && firstSalaryRelease.isBefore(c.getReleasedAt());
    }

    /**
     * {@link #isToRecover(PayrollCredit, Supplier)} for a credit that can't be a month-end adjustment (a correction's
     * chain, the pay slip's Corrections block).
     *
     * @throws IllegalArgumentException for a month-end adjustment, whose answer needs its month's Salary pay
     */
    public static boolean isToRecover(PayrollCredit c) {
        if (c.isMonthEndAdjustment()) {
            throw new IllegalArgumentException("Whether month-end adjustment " + c.getId() + " is to recover depends on"
                    + " its month's Salary day credits");
        }
        return isToRecover(c, () -> null);
    }
}
