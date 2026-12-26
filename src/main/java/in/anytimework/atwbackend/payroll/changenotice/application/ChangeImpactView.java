package in.anytimework.atwbackend.payroll.changenotice.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * What a payroll change touches (payroll redesign step 2d, owner decision Q4 of 26 Dec 2026): the running vacancies,
 * workers and companies it reaches, the companies with the most workers, the money where it is cheap to work out, and,
 * for a late government notice, the credits already made under the old values. The statutory, Payroll Settings and
 * minimum wage previews each carry one as their {@code impact}, built by {@link ChangeImpactService}. Nothing is saved.
 *
 * <p>At most one money block is set, by the kind of change: {@code statutoryMoney} for a statutory change,
 * {@code minimumWageMoney} for a minimum wage change, neither for a Payroll Setting (its preview keeps its worked
 * examples). {@code alreadyCredited} is set for a late notice only.</p>
 *
 * @param countedOn         the change's start date: the vacancies counted are published and run on or after it
 * @param scope             which running vacancies the change reaches, in plain words
 * @param vacancies         how many running vacancies it reaches
 * @param workers           how many different workers are assigned to them today (one on two of them counts once)
 * @param companies         how many different companies posted them
 * @param companiesNotified whether saving the change emails the companies it reaches (a Payroll Setting used only for
 *                          new Pay Structures, new vacancies or internal checks emails nobody)
 * @param topCompanies      up to 10 of those companies, the most workers first, then by name
 * @param statutoryMoney    the monthly money change worked out from last month's credits; {@code null} unless the change
 *                          is a statutory one
 * @param minimumWageMoney  the money per day worked out from the vacancies' engine quotes; {@code null} unless the change
 *                          is a minimum wage one
 * @param alreadyCredited   the credits already made from the change's date under the old values; {@code null} unless
 *                          the change is a late government notice
 * @param notes             plain-words caveats about the figures
 */
public record ChangeImpactView(LocalDate countedOn, String scope, int vacancies, int workers, int companies,
                               boolean companiesNotified, List<CompanyCount> topCompanies,
                               StatutoryMoney statutoryMoney, MinimumWageMoney minimumWageMoney,
                               AlreadyCredited alreadyCredited, List<String> notes) {

    public ChangeImpactView {
        Objects.requireNonNull(countedOn, "countedOn");
        Objects.requireNonNull(scope, "scope");
        topCompanies = topCompanies == null ? List.of() : List.copyOf(topCompanies);
        notes = notes == null ? List.of() : List.copyOf(notes);
    }

    /**
     * One company the change reaches.
     *
     * @param companyName its name; a placeholder when the company is no longer found
     * @param vacancies   its running vacancies the change reaches
     * @param workers     the different workers assigned to those vacancies today
     */
    public record CompanyCount(UUID companyId, String companyName, int vacancies, int workers) {
    }

    /**
     * A statutory change's money for one month (owner decision Q4: "exact where cheap"), worked out from the statutory
     * lines of last month's credits ({@link StatutoryMoneyEstimator}). Both changes are monthly totals over every
     * company, rounded to 2 decimals (HALF_UP); a positive change is more money.
     *
     * @param basedOn               the month the credits are from: the last full calendar month before today (IST)
     * @param from                  its first day
     * @param to                    its last day
     * @param credits               how many credits of that month have a line of the category (FORFEITED ones left
     *                              out)
     * @param workerDeductionChange how much more (or, below zero, less) the workers' statutory deductions would be
     * @param companyCostChange     how much more (or, below zero, less) the companies' statutory cost would be
     * @param notEstimated          the parts of the change that are not in the two figures, in plain words
     */
    public record StatutoryMoney(YearMonth basedOn, LocalDate from, LocalDate to, int credits,
                                 BigDecimal workerDeductionChange, BigDecimal companyCostChange,
                                 List<String> notEstimated) {

        public StatutoryMoney {
            notEstimated = notEstimated == null ? List.of() : List.copyOf(notEstimated);
        }
    }

    /**
     * A minimum wage change's money per day, from each affected vacancy's engine quote with the old and with the new
     * minimum wage ({@link MinimumWageMoneyEstimator}). Amounts at 2 decimals (HALF_UP).
     *
     * @param vacanciesBelow          the quoted vacancies whose pay falls below the new minimum wage
     * @param workersBelow            the workers assigned to those vacancies today
     * @param companyBillChangePerDay the change of the companies' bills per day, all affected workers together;
     *                                {@code null} when no change per day is worked out
     * @param workerWagesChangePerDay the change of the workers' wages per day, all affected workers together;
     *                                {@code null} when no change per day is worked out
     * @param vacanciesQuoted         the vacancies the figures were worked out for
     * @param vacanciesNotQuoted      the vacancies left out of the figures ({@code notes} says why)
     * @param notes                   what the figures leave out, in plain words
     */
    public record MinimumWageMoney(int vacanciesBelow, int workersBelow, BigDecimal companyBillChangePerDay,
                                   BigDecimal workerWagesChangePerDay, int vacanciesQuoted, int vacanciesNotQuoted,
                                   List<String> notes) {

        public MinimumWageMoney {
            notes = notes == null ? List.of() : List.copyOf(notes);
        }
    }

    /**
     * The credits a late government notice reaches back to: made from its date, worked out under the old values.
     * Originals only (a correction or a month-end adjustment is never counted), FORFEITED ones left out.
     *
     * @param from      the notice's date
     * @param to        the last day counted: today, or the day before a later change already starts
     * @param credits   how many credits
     * @param workers   for how many different workers
     * @param companies of how many different companies
     * @param text      the same in one plain-words sentence
     */
    public record AlreadyCredited(LocalDate from, LocalDate to, int credits, int workers, int companies, String text) {
    }
}
