package in.anytimework.atwbackend.payroll.settings.domain;

/**
 * The Month days setting (plan §4.4): Calendar, or Fixed N days. It changes only the salary cut for one unpaid
 * absence (salary ÷ M); everything else always uses the real days in the month.
 *
 * @param mode {@link MonthDaysMode#CALENDAR} or {@link MonthDaysMode#FIXED}
 * @param days N for {@code FIXED}; {@code null} for {@code CALENDAR}
 */
public record MonthDays(MonthDaysMode mode, Integer days) {

    public static final MonthDays CALENDAR = new MonthDays(MonthDaysMode.CALENDAR, null);
}
