package in.anytimework.atwbackend.payroll.paystructure.application;

import java.math.BigDecimal;
import java.util.List;

/**
 * What a pay terms change would change per day in money (payroll redesign step 2e, the preview only): for each quoted
 * vacancy, the new terms' quote on the change date minus its current terms' quote on that date, times the workers
 * assigned to it today (a Salary quote is for a month, so it is divided by the quote's days in the month). Exact for
 * the first {@value VacancyPayChangePlanner#MAX_QUOTED} changing vacancies by vacancy code; the rest are counted, not
 * quoted. Per day only: how many days each vacancy still runs is not worked out. The quote is one ordinary shift (a
 * month of them for Salary), so pay per event (overtime hours, week-off or festival days worked, late cancellations)
 * isn't in the figures, and a Piece Rate vacancy (quoted for one piece) is left out; the notes name both.
 *
 * @param companyBillChangePerDay the change of the companies' bills per day, with GST, rounded to 2 decimals;
 *                                {@code null} when no vacancy was quoted
 * @param workerWagesChangePerDay the change of the workers' wages per day, rounded to 2 decimals: only the pay lines
 *                                the Pay Structure counts as wages; {@code null} when no vacancy was quoted
 * @param vacanciesQuoted         the changing vacancies in the figures
 * @param vacanciesNotQuoted      the changing vacancies left out of them (after the first
 *                                {@value VacancyPayChangePlanner#MAX_QUOTED}, Piece Rate ones, or whose current
 *                                terms can't be quoted);
 *                                with {@code vacanciesQuoted} it always adds up to the changing vacancies
 * @param notes                   how the figures were worked out and what was left out, in plain sentences
 */
public record PayChangeMoney(BigDecimal companyBillChangePerDay, BigDecimal workerWagesChangePerDay,
                             int vacanciesQuoted, int vacanciesNotQuoted, List<String> notes) {

    public PayChangeMoney {
        notes = notes == null ? List.of() : List.copyOf(notes);
    }
}
