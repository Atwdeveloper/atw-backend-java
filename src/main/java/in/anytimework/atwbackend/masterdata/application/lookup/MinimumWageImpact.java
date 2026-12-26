package in.anytimework.atwbackend.masterdata.application.lookup;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Who a minimum wage change touches (payroll redesign step 2d), as a {@link MinimumWageImpactPort} works it out for
 * the admin preview. It mirrors the {@code impact} block the statutory and Payroll Settings previews show; the admin
 * API prints {@link #money} as {@code minimumWageMoney}, so the three previews share one shape.
 *
 * <p>The counts are today's: the vacancies published and running on or after {@code countedOn}, matched by their
 * designation's skill category and their company address's state as they are now, and the workers assigned to them
 * now.</p>
 *
 * @param countedOn         the date the change starts, which the counts are for
 * @param scope             which vacancies count, in plain words
 * @param vacancies         the running vacancies the change touches
 * @param workers           their distinct active workers
 * @param companies         their distinct companies
 * @param companiesNotified whether saving the change emails the affected companies' owners
 * @param topCompanies      up to ten of those companies, most workers first
 * @param money             what bills and wages change by per day; {@code null} when not worked out
 * @param alreadyCredited   for a late government notice: the credits already made from its date; otherwise {@code null}
 * @param notes             caveats about the figures, in plain words
 */
public record MinimumWageImpact(LocalDate countedOn, String scope, int vacancies, int workers, int companies,
                                boolean companiesNotified, List<CompanyCount> topCompanies, Money money,
                                AlreadyCredited alreadyCredited, List<String> notes) {

    public MinimumWageImpact {
        topCompanies = topCompanies == null ? List.of() : List.copyOf(topCompanies);
        notes = notes == null ? List.of() : List.copyOf(notes);
    }

    /**
     * One affected company.
     *
     * @param vacancies its running vacancies the change touches
     * @param workers   their distinct active workers
     */
    public record CompanyCount(UUID companyId, String companyName, int vacancies, int workers) {
    }

    /**
     * What the affected vacancies' bills and wages change by per day, from the pay engine's quotes with the old and the
     * new minimum wage. Rupees at 2 decimals.
     *
     * @param vacanciesBelow          vacancies whose pay falls below the new minimum wage
     * @param workersBelow            the active workers of those vacancies
     * @param companyBillChangePerDay the change of the companies' bills per day, all affected workers together
     * @param workerWagesChangePerDay the change of the workers' wages per day, all affected workers together
     * @param vacanciesQuoted         vacancies the figures were worked out for
     * @param vacanciesNotQuoted      vacancies left out of the figures (see {@code notes})
     * @param notes                   what the figures leave out, in plain words
     */
    public record Money(int vacanciesBelow, int workersBelow, BigDecimal companyBillChangePerDay,
                        BigDecimal workerWagesChangePerDay, int vacanciesQuoted, int vacanciesNotQuoted,
                        List<String> notes) {

        public Money {
            notes = notes == null ? List.of() : List.copyOf(notes);
        }
    }

    /**
     * The credits already made for a late government notice's dates: they were worked out with the old minimum wage,
     * and staff settle them by hand.
     *
     * @param from      the notice's date
     * @param to        the last day counted: today, or the day before a later rate starts
     * @param credits   the credits counted (originals only, not forfeited)
     * @param workers   their distinct workers
     * @param companies their distinct companies
     * @param text      the same, in one plain-words sentence
     */
    public record AlreadyCredited(LocalDate from, LocalDate to, int credits, int workers, int companies, String text) {
    }
}
