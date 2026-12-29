package in.anytimework.atwbackend.payroll.monthend.application;

import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.monthend.domain.NetRounding;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * One worker's month at one company, rounded by rule P (step 2c, plan §18 AZ-10): every row with its exact amount (6
 * decimals, from the credits) and its rounded one (the money, 2 decimals), and the month's figures. Worked out live
 * ({@link MonthFiguresStatus#PROVISIONAL}) or read back as frozen at "Close fully" ({@link MonthFiguresStatus#FINAL}).
 *
 * @param earnings         one per (component, destination), and one per work month for step 2b's month-end
 *                         adjustment (no component); the amounts add up to {@code gross}, except in a month with no
 *                         row that can take the leftover paisa (AZ-10), where {@code gross} is their sum anyway
 * @param statutory        one per (statutory row, who pays it), each rounded by its own rule
 * @param deductions       one per worker deduction, in the order they were first taken
 * @param gross            the exact gross rounded half-up to the paisa
 * @param workerStatutory  the sum of the worker's rounded statutory rows
 * @param companyStatutory the sum of the company's rounded statutory rows
 * @param toFunds          the sum of the rounded rows paid into a fund
 * @param deductionTotal   the sum of the rounded deductions
 * @param netBeforeRounding gross − worker statutory − to funds − deductions
 * @param roundOff         net − net before rounding
 * @param net              the net before rounding, rounded by {@code netRounding}: what the worker is paid
 * @param exactNet         the exact net of the month's credits (6 decimals), ROUNDING credits left out
 * @param roundingAmount   net − exact net (6 decimals): the ROUNDING credit's amount, 0 when none is due
 */
public record WorkerMonthFigures(UUID workerId, UUID companyId, YearMonth payrollMonth, MonthFiguresStatus status,
                                 NetRounding netRounding, List<EarningRow> earnings, List<StatutoryRow> statutory,
                                 List<DeductionRow> deductions, BigDecimal gross, BigDecimal workerStatutory,
                                 BigDecimal companyStatutory, BigDecimal toFunds, BigDecimal deductionTotal,
                                 BigDecimal netBeforeRounding, BigDecimal roundOff, BigDecimal net,
                                 BigDecimal exactNet, BigDecimal roundingAmount) {

    public WorkerMonthFigures {
        earnings = List.copyOf(earnings);
        statutory = List.copyOf(statutory);
        deductions = List.copyOf(deductions);
    }

    /** The same figures with another status (a frozen month read back is FINAL). */
    public WorkerMonthFigures withStatus(MonthFiguresStatus newStatus) {
        return new WorkerMonthFigures(workerId, companyId, payrollMonth, newStatus, netRounding, earnings, statutory,
                deductions, gross, workerStatutory, companyStatutory, toFunds, deductionTotal, netBeforeRounding,
                roundOff, net, exactNet, roundingAmount);
    }

    /**
     * One earnings row.
     *
     * @param payComponentId the component; {@code null} for step 2b's month-end adjustment
     * @param workMonth      the month a month-end adjustment adjusts; {@code null} for a component row
     * @param takesLeftover  whether the leftover paisa was put on this row (AZ-7)
     */
    public record EarningRow(UUID payComponentId, YearMonth workMonth, PaySection section, PayDestination goesTo,
                             BigDecimal exact, BigDecimal amount, boolean takesLeftover) {

        /** Whether this is step 2b's month-end adjustment row. */
        public boolean monthEndAdjustment() {
            return payComponentId == null;
        }
    }

    /**
     * One statutory row.
     *
     * @param rateId   the rate row whose rule applied: the one the month's latest credit used for this row (it also
     *                 names the row)
     * @param rounding that rate row's rule
     */
    public record StatutoryRow(UUID statutoryComponentId, PaidBy paidBy, UUID rateId, StatutoryRounding rounding,
                               BigDecimal exact, BigDecimal amount) {
    }

    /** One worker deduction's month total. */
    public record DeductionRow(UUID deductionId, BigDecimal exact, BigDecimal amount) {
    }
}
