package in.anytimework.atwbackend.payroll.changenotice.api.admin.dto;

import in.anytimework.atwbackend.payroll.changenotice.application.ChangeImpactView;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * The {@code impact} of the statutory and Payroll Settings previews (payroll redesign step 2d) and of the vacancy pay
 * terms change previews (step 2e): who and what a change touches, in the shape the minimum wage preview's
 * {@code impact} has too. The nested records are named apart from the
 * minimum wage preview's own: springdoc names a schema by its simple class name, so two records of one name would
 * share one schema.
 */
@Schema(description = "Who and what the change touches. Counts are today's: the vacancies published and running on or "
        + "after the change's date that the change applies to, and the workers assigned to them now. Same shape in "
        + "the statutory, Payroll Settings, minimum wage and vacancy pay terms change previews.")
public record ChangeImpactResponse(
        @Schema(description = "The date the change starts; the counts are for that date.", example = "2027-04-01")
        LocalDate countedOn,
        @Schema(description = "Which vacancies count, in plain words.",
                example = "Running vacancies whose Pay Structure and designation have EPF switched on")
        String scope,
        @Schema(description = "Running vacancies the change touches.", example = "12") int vacancies,
        @Schema(description = "Their distinct workers assigned today.", example = "85") int workers,
        @Schema(description = "Their distinct companies.", example = "4") int companies,
        @Schema(description = "Whether saving the change emails the owner of each company it touches (false for a "
                + "Payroll Setting that only new Pay Structures, new vacancies or internal checks use).",
                example = "true")
        boolean companiesNotified,
        @Schema(description = "Up to 10 of those companies, most workers first, then by name.")
        List<ChangeImpactCompanyResponse> topCompanies,
        @Schema(nullable = true, description = "Statutory previews only: the monthly money of the change, worked out "
                + "from last month's credits. Absent for other changes.")
        ChangeImpactStatutoryMoneyResponse statutoryMoney,
        @Schema(nullable = true, description = "Minimum wage previews only: the money per day from the pay engine's "
                + "quotes. Always absent here.")
        ChangeImpactMinimumWageMoneyResponse minimumWageMoney,
        @Schema(nullable = true, description = "Late government notices only: the credits already made from the "
                + "notice's date under the old values. Absent otherwise.")
        ChangeImpactAlreadyCreditedResponse alreadyCredited,
        @Schema(description = "Caveats about the figures, in plain words.") List<String> notes
) {

    /** {@code view} as the API shows it; {@code null} for {@code null}. */
    public static ChangeImpactResponse from(ChangeImpactView view) {
        if (view == null) {
            return null;
        }
        ChangeImpactView.StatutoryMoney s = view.statutoryMoney();
        ChangeImpactView.MinimumWageMoney m = view.minimumWageMoney();
        ChangeImpactView.AlreadyCredited a = view.alreadyCredited();
        return new ChangeImpactResponse(view.countedOn(), view.scope(), view.vacancies(), view.workers(),
                view.companies(), view.companiesNotified(),
                view.topCompanies().stream().map(c -> new ChangeImpactCompanyResponse(c.companyId(), c.companyName(),
                        c.vacancies(), c.workers())).toList(),
                s == null ? null : new ChangeImpactStatutoryMoneyResponse(s.basedOn(), s.from(), s.to(), s.credits(),
                        s.workerDeductionChange(), s.companyCostChange(), s.notEstimated()),
                m == null ? null : new ChangeImpactMinimumWageMoneyResponse(m.vacanciesBelow(), m.workersBelow(),
                        m.companyBillChangePerDay(), m.workerWagesChangePerDay(), m.vacanciesQuoted(),
                        m.vacanciesNotQuoted(), m.notes()),
                a == null ? null : new ChangeImpactAlreadyCreditedResponse(a.from(), a.to(), a.credits(), a.workers(),
                        a.companies(), a.text()),
                view.notes());
    }

    @Schema(description = "One company the change touches.")
    public record ChangeImpactCompanyResponse(
            UUID companyId,
            @Schema(description = "Its name; \"(company not found)\" when it no longer exists.",
                    example = "Acme Packaging Pvt Ltd")
            String companyName,
            @Schema(description = "Its running vacancies the change touches.", example = "3") int vacancies,
            @Schema(description = "Their distinct workers assigned today.", example = "40") int workers
    ) {
    }

    @Schema(description = "A statutory change's money for one month: the category's statutory lines on every credit of "
            + "last month (forfeited ones and arrears lines left out), each line re-priced from the rate it was worked "
            + "out at to the row's rate before the change and to its new rate; the side paying the row before gives up "
            + "the first amount and the side paying it after takes on the second. Rupees at 2 decimals; above 0 = more "
            + "money, below 0 = less.")
    public record ChangeImpactStatutoryMoneyResponse(
            @Schema(description = "The month the credits are from: the last full month before today (IST).",
                    example = "2026-11")
            YearMonth basedOn,
            @Schema(description = "Its first day.", example = "2026-11-01") LocalDate from,
            @Schema(description = "Its last day.", example = "2026-11-30") LocalDate to,
            @Schema(description = "That month's credits with a line of this category.", example = "1840") int credits,
            @Schema(description = "How much the workers' statutory deductions change in such a month.",
                    example = "0.00")
            BigDecimal workerDeductionChange,
            @Schema(description = "How much the companies' statutory cost changes in such a month.",
                    example = "-912.40")
            BigDecimal companyCostChange,
            @Schema(description = "What the two figures leave out, in plain words (e.g. \"A wage ceiling change "
                    + "isn't in this figure.\").")
            List<String> notEstimated
    ) {
    }

    @Schema(description = "A minimum wage change's money per day, from the pay engine's quotes with the old and the new "
            + "minimum wage. Rupees at 2 decimals.")
    public record ChangeImpactMinimumWageMoneyResponse(
            @Schema(description = "Vacancies whose pay falls below the new minimum wage.", example = "2")
            int vacanciesBelow,
            @Schema(description = "The workers of those vacancies assigned today.", example = "18") int workersBelow,
            @Schema(nullable = true, description = "The change of the companies' bills per day, all affected workers "
                    + "together; absent when not worked out.", example = "1450.00")
            BigDecimal companyBillChangePerDay,
            @Schema(nullable = true, description = "The change of the workers' wages per day, all affected workers "
                    + "together; absent when not worked out.", example = "1260.00")
            BigDecimal workerWagesChangePerDay,
            @Schema(description = "Vacancies the figures were worked out for.", example = "12") int vacanciesQuoted,
            @Schema(description = "Vacancies left out of the figures (see `notes`).", example = "0")
            int vacanciesNotQuoted,
            @Schema(description = "What the figures leave out, in plain words.") List<String> notes
    ) {
    }

    @Schema(description = "The credits already made for a late government notice's dates, worked out under the old "
            + "values. Originals only (corrections and month-end adjustments aren't counted), forfeited ones left out.")
    public record ChangeImpactAlreadyCreditedResponse(
            @Schema(description = "The notice's date.", example = "2026-12-01") LocalDate from,
            @Schema(description = "The last day counted: today, or the day before a later change starts.",
                    example = "2026-12-26")
            LocalDate to,
            @Schema(description = "Credits counted.", example = "310") int credits,
            @Schema(description = "Their distinct workers.", example = "25") int workers,
            @Schema(description = "Their distinct companies.", example = "3") int companies,
            @Schema(description = "The same in one plain-words sentence.") String text
    ) {
    }
}
