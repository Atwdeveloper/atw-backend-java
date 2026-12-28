package in.anytimework.atwbackend.payroll.credit.application;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * What a month-end adjustment credit was worked out from (payroll redesign step 2b; spec §0.2: every amount can be
 * explained later), saved as JSON in its {@code payroll_credit.settings_snapshot}, like {@link CreditSnapshot} and
 * {@link CorrectionSnapshot} for the other credits. The credit links its versions by id (copied from the month's latest
 * Salary day credit); this keeps the month's facts and every step of the arithmetic, so staff can follow the
 * difference from the salary to the amount posted.
 *
 * <p>Read back in two places: the credit detail shows it ({@link #fromJson}), and the month's later adjustments read the
 * {@link #salary} of its first one (the salary is pinned there: corrections fix facts, never prices).</p>
 *
 * @param kind               always {@value #KIND} (what kind of snapshot this is)
 * @param workMonth          the month adjusted
 * @param trigger            what asked for the check ({@code MonthEndAdjustmentTrigger} name)
 * @param salary             S, the monthly salary used
 * @param salarySource       where S came from: {@value #LATEST_SALARY_DAY} (the pay rate saved with the month's latest
 *                           Salary day credit, for the month's first adjustment) or {@value #FIRST_ADJUSTMENT} (pinned
 *                           from the month's first adjustment)
 * @param salaryCreditId     the credit whose snapshot S was read from: the latest Salary day credit, or the month's
 *                           first adjustment credit
 * @param daysInMonth        the calendar days of the work month
 * @param fixedDays          N when the Month days saved with the latest Salary day credit is Fixed; {@code null} when
 *                           Calendar
 * @param absenceDivisor     M: N in Fixed mode, else the days in the month
 * @param firstDay           the first employed day of the month (the window's start)
 * @param lastDay            the last employed day of the month (the window's end, and the credit's date)
 * @param employedDays       E: the window's days
 * @param unpaidAbsenceDates the window's unpaid absences (U is their count)
 * @param paidLeaveDates     the window's days paid as Earned Leave (L is their count)
 * @param waitingDates       the window's days still waiting (not counted yet)
 * @param paidSalary         what the month's Salary day credits and their corrections paid to the wallet in their Pay
 *                           Rate Breakup (not forfeited): the adjustment never takes back more
 * @param formulaAdjustment  the Salary month formula's adjustment
 * @param floorApplied       whether the "never take back more than was paid" floor raised it
 * @param target             what the month's adjustments should add up to
 * @param postedBefore       what the month's earlier adjustments had posted (not forfeited)
 * @param difference         the amount of this credit: {@code target − postedBefore}
 */
public record MonthEndAdjustmentSnapshot(String kind, YearMonth workMonth, String trigger, BigDecimal salary,
                                         String salarySource, UUID salaryCreditId, int daysInMonth, Integer fixedDays,
                                         int absenceDivisor, LocalDate firstDay, LocalDate lastDay, int employedDays,
                                         List<LocalDate> unpaidAbsenceDates, List<LocalDate> paidLeaveDates,
                                         List<LocalDate> waitingDates, BigDecimal paidSalary,
                                         BigDecimal formulaAdjustment, boolean floorApplied, BigDecimal target,
                                         BigDecimal postedBefore, BigDecimal difference) {

    /** The {@link #kind} of every month-end adjustment snapshot. */
    public static final String KIND = "MONTH_END_ADJUSTMENT";
    /** {@link #salarySource}: the pay rate saved with the month's latest Salary day credit. */
    public static final String LATEST_SALARY_DAY = "LATEST_SALARY_DAY";
    /** {@link #salarySource}: the salary saved with the month's first adjustment. */
    public static final String FIRST_ADJUSTMENT = "FIRST_ADJUSTMENT";

    /** The date lists are copied and can't be changed; a missing one reads as empty. */
    public MonthEndAdjustmentSnapshot {
        unpaidAbsenceDates = unpaidAbsenceDates == null ? List.of() : List.copyOf(unpaidAbsenceDates);
        paidLeaveDates = paidLeaveDates == null ? List.of() : List.copyOf(paidLeaveDates);
        waitingDates = waitingDates == null ? List.of() : List.copyOf(waitingDates);
    }

    /** The snapshot as the JSON saved with the credit, written by the application's JSON mapper. */
    public String toJson(ObjectMapper objectMapper) {
        return objectMapper.writeValueAsString(this);
    }

    /**
     * A saved snapshot read back with the application's JSON mapper.
     *
     * @throws tools.jackson.core.JacksonException when the JSON isn't a month-end adjustment snapshot
     */
    public static MonthEndAdjustmentSnapshot fromJson(ObjectMapper objectMapper, String json) {
        return objectMapper.readValue(json, MonthEndAdjustmentSnapshot.class);
    }
}
