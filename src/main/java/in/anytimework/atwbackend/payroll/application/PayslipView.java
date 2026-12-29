package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.monthend.application.MonthFiguresStatus;
import in.anytimework.atwbackend.payroll.monthend.domain.NetRounding;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * Spec §9.4 pay slip, built from the credit lines (design §20.4): one ATW slip per worker per month, across every
 * company the worker had credits at that month (not one per company). Only payable credits count (PENDING and
 * RELEASED): a HELD credit (unpaid trial not decided yet) and a FORFEITED one are left out (plan §18 AI-18).
 *
 * <p>The month is the payroll month: the slip holds the credits paid in it. Normally those are the days worked in it;
 * a day of an earlier month credited, or released from HELD, after that month was fully closed is paid here too, and a
 * day of this month credited after this month's full close is on a later slip (plan §18 AJ-17, AL-9). Each line item
 * keeps its work date ({@code creditDate}) and shows its {@code payrollMonth}.</p>
 *
 * <p><b>Rounding</b> (rule P, step 2c, plan §18 AZ). Each company's month is rounded on its own
 * ({@code companies}): each earnings row half-up to the paisa (the leftover paisa on Balance of Pay Rate), each
 * statutory row by its own rule, each deduction to the paisa, and the net by the "Month-end net rounding" setting as
 * its own Round off line. The slip adds up the companies' rounded figures, so its lists add up to its totals. Those
 * figures are frozen at "Close fully" ({@code FINAL}) and worked out live before ({@code PROVISIONAL}). A month fully
 * closed before step 2c ({@code CLOSED_BEFORE_ROUNDING}) keeps the interim rule: every figure rounded up to the paisa
 * on its own (plan §18 AI-18), no round off. {@link #lineItems} and {@link #corrections} keep 6 decimals.</p>
 *
 * <p><b>Corrections</b> (plan §18 AS-23, step 2a-2). A correction credit paid in this month is a credit like any other,
 * so the month totals and the lists above include it (its amounts are signed). The {@link #corrections} block then
 * shows each one on its own: the day it corrects, what changed and the amounts. It is a breakdown of what the totals
 * already hold, never added to them again.</p>
 *
 * <p><b>Month-end adjustments</b> (step 2b, plan §18 AU). A Fixed-mode month-end adjustment paid in this month is a
 * credit too (either sign), so the totals and the line items include it. Its earnings are rows of their own, one per
 * month it adjusts ("Month-end adjustment (Jan 2027)", see {@link EarningAmountView}), and a RELEASED one below zero
 * is in {@link #toRecover}.</p>
 *
 * @param yearMonth        the payroll month (the month the credits are paid in)
 * @param earnings         one per (component, destination), labelled with the payslip name of the newest Pay
 *                         Structure version used; a Bonus or EL paid into its fund is its own entry with
 *                         {@code goesTo = FUND}. Then one per (month adjusted, destination) for the month-end
 *                         adjustments paid this month, named after the month they adjust, with no component
 * @param workerStatutory  the worker's statutory rows (e.g. Employee PF, Employee ESIC), one per statutory row
 * @param companyStatutory the company's statutory rows (e.g. Employer EPF, EPS, Employer ESIC, Gratuity)
 * @param deductions       one per worker deduction applied this month, with its payslip name and reason
 * @param totalToFunds     the part of the gross paid into the funds instead of the wallet
 * @param totalNet         to the wallet: gross − worker statutory − to funds − deductions
 * @param totalPendingNet  the part of the net still Pending (Salary pay waiting for its month's release or the
 *                         worker's exit), a month total rounded up on its own
 * @param totalReleasedNet the part of the net Released, a month total rounded up on its own; with
 *                         {@code totalPendingNet} it can differ from {@code totalNet} by a paisa
 * @param toRecover        pay already released that is owed back (plan §18 AS-10, AS-65): the net of this month's
 *                         RELEASED correction and month-end adjustment credits that are below zero (an adjustment only
 *                         when some of its month's Salary day pay was released before it: PayrollCreditView#isToRecover),
 *                         as a positive amount; 0.00 when none. It
 *                         is already inside {@code totalReleasedNet}, and no money moves until the wallet exists.
 *                         Rounded like a negative net (toward zero, spec §9.1), then shown positive
 * @param corrections      this month's correction credits, one per credit, by work date (then when posted), unrounded
 *                         (6 decimals); an empty list when none
 * @param lineItems        the payable credits themselves, oldest work date first, unrounded (6 decimals); after
 *                         "Close fully", a company's ROUNDING credit too
 * @param figuresStatus    PROVISIONAL while any company's month isn't fully closed; else CLOSED_BEFORE_ROUNDING when
 *                         any was fully closed before step 2c; else FINAL. PROVISIONAL for a slip with no credit
 * @param netBeforeRounding gross − worker statutory − to funds − deductions, before the net's rounding; {@code null}
 *                         when every company's month was fully closed before step 2c
 * @param roundOff         {@code totalNet} − {@code netBeforeRounding}; {@code null} like it
 * @param companies        each company's own rounded month, by company; empty when every company's month was fully
 *                         closed before step 2c
 */
public record PayslipView(
        UUID workerId,
        String workerCode,
        String workerName,
        YearMonth yearMonth,
        List<EarningAmountView> earnings,
        List<StatutoryAmountView> workerStatutory,
        List<StatutoryAmountView> companyStatutory,
        List<Deduction> deductions,
        BigDecimal totalGross,
        BigDecimal totalWorkerStatutory,
        BigDecimal totalCompanyStatutory,
        BigDecimal totalDeductions,
        BigDecimal totalToFunds,
        BigDecimal totalNet,
        BigDecimal totalPendingNet,
        BigDecimal totalReleasedNet,
        BigDecimal toRecover,
        List<Correction> corrections,
        List<PayrollCreditView> lineItems,
        MonthFiguresStatus figuresStatus,
        BigDecimal netBeforeRounding,
        BigDecimal roundOff,
        List<CompanyFigures> companies
) {

    /**
     * One company's rounded month on the slip (step 2c).
     *
     * @param netRounding how the net was rounded (the setting); {@code null} for a month closed before step 2c
     */
    public record CompanyFigures(UUID companyId, String companyName, MonthFiguresStatus figuresStatus,
                                 NetRounding netRounding, BigDecimal gross, BigDecimal netBeforeRounding,
                                 BigDecimal roundOff, BigDecimal net) {
    }

    /**
     * One worker deduction's month total.
     *
     * @param payslipName the deduction type's payslip name (its name when the payslip name is blank)
     * @param reason      why the deduction was raised
     */
    public record Deduction(UUID deductionId, UUID deductionTypeId, String payslipName, String reason,
                            BigDecimal amount) {
    }

    /**
     * One correction credit of the month (plan §18 AS-23): its amounts are the signed changes to the day it corrects,
     * unrounded (6 decimals).
     *
     * @param creditId              the correction credit
     * @param payrollCorrectionId   the correction it was posted under
     * @param workDate              the corrected day (it can be in an earlier month than the slip's)
     * @param correctedCreditType   the type of the credit it corrects (e.g. SALARY_DAY, OVERTIME)
     * @param changeSummary         what changed, as attendance wrote it (times in IST; a late government notice's
     *                              arrears: the rate changes, step 2a-3); empty when the correction has none
     * @param reason                why the day was corrected (arrears: the notice and its reason)
     * @param grossChange           the change in gross (either sign)
     * @param workerStatutoryChange the change in the worker's statutory deductions (the sum of its worker-paid
     *                              statutory lines, either sign)
     * @param netChange             the change in net (either sign)
     * @param status                PENDING or RELEASED (the slip shows payable credits only)
     * @param toRecover             a RELEASED correction with a negative net: pay already released that is owed back
     */
    public record Correction(UUID creditId, UUID payrollCorrectionId, LocalDate workDate,
                             CreditType correctedCreditType, String changeSummary, String reason,
                             BigDecimal grossChange, BigDecimal workerStatutoryChange, BigDecimal netChange,
                             PayrollCreditStatus status, boolean toRecover) {
    }
}
