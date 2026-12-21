package in.anytimework.atwbackend.payroll.engine;

import java.time.LocalDate;
import java.time.Period;
import java.util.Objects;

/**
 * The worker's age for the statutory age rules (plan Example 6, CA list item 6): a rule such as "EPS stops at 58"
 * applies <b>from the 1st of the month after</b> the worker reaches that age. So the age that counts on a credit date
 * is the age the worker had reached by the last day of the month before.
 *
 * <p>Example 6: a worker born on 10 Mar 1968 turns 58 on 10 Mar 2026. On a credit dated 31 Mar 2026 the age for the
 * rules is 57 (EPS is still paid); from a credit dated 1 Apr 2026 it is 58 (EPS 0, Employer EPF 12%).</p>
 *
 * <p>Pure: no clock. The engine only compares this number with each row's {@code stopAtAge}.</p>
 */
public final class StatutoryAge {

    private StatutoryAge() {
    }

    /**
     * The age that counts for the statutory age rules on {@code creditDate}.
     *
     * @param dateOfBirth the worker's date of birth
     * @param creditDate  the credit's date
     * @return the whole years reached by the last day of the month before {@code creditDate}'s month; 0 when the
     *         worker was not born by then
     */
    public static int forRules(LocalDate dateOfBirth, LocalDate creditDate) {
        Objects.requireNonNull(dateOfBirth, "dateOfBirth");
        Objects.requireNonNull(creditDate, "creditDate");
        LocalDate endOfPreviousMonth = creditDate.withDayOfMonth(1).minusDays(1);
        if (endOfPreviousMonth.isBefore(dateOfBirth)) {
            return 0;
        }
        return Period.between(dateOfBirth, endOfPreviousMonth).getYears();
    }
}
