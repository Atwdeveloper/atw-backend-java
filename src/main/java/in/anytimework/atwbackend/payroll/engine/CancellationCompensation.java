package in.anytimework.atwbackend.payroll.engine;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.settings.domain.CancellationWindow;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * The Cancellation Compensation arithmetic (plan §4.7, Example 14): each worker booked for the first removed day gets
 * that worker's one-day wage × the window's %, picked by the hours left before that day's shift start. It is
 * compensation, not wages: no statutory, no deductions, never part of a base (so it never goes through
 * {@link PayCalculator}).
 *
 * <p>Pure: the caller passes the windows and the Piece Rate one-day wage in force when the company confirms (Payroll
 * Settings → Cancellation). The quote/confirm flow, its tables and the payout after the company pays are Phase 2.</p>
 *
 * <p>Example 14: Daily ₹1,000, 5 booked workers, cancelled 10 h before: the 12 h window (50%) → ₹500 each, ₹2,500.00
 * in total.</p>
 */
public final class CancellationCompensation {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private CancellationCompensation() {
    }

    /**
     * The % for {@code hoursLeft} hours before the shift start: the smallest window whose hours are {@code hoursLeft}
     * or more ("within 12 h" includes exactly 12 h), else the first window (more than every other window's hours).
     *
     * @param windows the setting's windows as saved: the first has no hours, the others' hours go down
     */
    public static BigDecimal windowPercent(List<CancellationWindow> windows, BigDecimal hoursLeft) {
        Objects.requireNonNull(windows, "windows");
        Objects.requireNonNull(hoursLeft, "hoursLeft");
        if (windows.isEmpty()) {
            throw new IllegalArgumentException("The cancellation windows can't be empty");
        }
        for (int i = windows.size() - 1; i >= 1; i--) {
            if (hoursLeft.compareTo(windows.get(i).withinHours()) <= 0) {
                return windows.get(i).percent();
            }
        }
        return windows.get(0).percent();
    }

    /**
     * One booked worker's one-day wage (plan §4.7): Daily = the day rate; Hourly = rate × the shift's paid hours;
     * Salary = salary ÷ days in that month; Piece Rate = the flat setting "Piece Rate one-day wage".
     *
     * @param paidHours         Hourly only: the planned shift's paid hours
     * @param daysInMonth       Salary only: the days in the removed day's month
     * @param pieceRateDayWage  Piece Rate only: the setting in force when the company confirms
     */
    public static BigDecimal oneDayWage(PayStructureType type, BigDecimal payRate, BigDecimal paidHours,
                                        int daysInMonth, BigDecimal pieceRateDayWage) {
        Objects.requireNonNull(type, "type");
        return switch (type) {
            case DAILY -> Objects.requireNonNull(payRate, "payRate");
            case HOURLY -> Objects.requireNonNull(payRate, "payRate")
                    .multiply(Objects.requireNonNull(paidHours, "paidHours"), PayCalculator.MC);
            case SALARY -> {
                if (daysInMonth <= 0) {
                    throw new IllegalArgumentException("daysInMonth must be above 0");
                }
                yield Objects.requireNonNull(payRate, "payRate").divide(BigDecimal.valueOf(daysInMonth),
                        PayCalculator.MC);
            }
            case PIECE_RATE -> Objects.requireNonNull(pieceRateDayWage, "pieceRateDayWage");
        };
    }

    /** One booked worker's share: one-day wage × the window's % ÷ 100. */
    public static BigDecimal share(BigDecimal oneDayWage, BigDecimal percent) {
        Objects.requireNonNull(oneDayWage, "oneDayWage");
        Objects.requireNonNull(percent, "percent");
        return oneDayWage.multiply(percent, PayCalculator.MC).divide(HUNDRED, PayCalculator.MC);
    }
}
