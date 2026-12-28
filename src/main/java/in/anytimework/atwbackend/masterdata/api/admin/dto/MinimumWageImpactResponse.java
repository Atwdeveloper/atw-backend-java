package in.anytimework.atwbackend.masterdata.api.admin.dto;

import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageImpact;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Who a minimum wage change touches (payroll redesign step 2d): the same {@code impact} shape as the statutory and
 * Payroll Settings previews, with the money block named {@code minimumWageMoney} and {@code statutoryMoney} always
 * absent. The nested records are named apart from the payroll previews' own: springdoc names a schema by its simple
 * class name, so two records of one name would share one schema.
 */
@Schema(description = "Who the change touches. Counts are today's: the vacancies published and running on or after "
        + "the change's date whose designation has this skill category and whose company address is in this state, "
        + "and the workers assigned to them now. Same shape as the statutory and Payroll Settings previews' `impact`.")
public record MinimumWageImpactResponse(
        @Schema(description = "The date the change starts; the counts are for that date.", example = "2027-04-01")
        LocalDate countedOn,
        @Schema(description = "Which vacancies count, in plain words.") String scope,
        @Schema(description = "Running vacancies the change touches.", example = "12") int vacancies,
        @Schema(description = "Their distinct active workers.", example = "85") int workers,
        @Schema(description = "Their distinct companies.", example = "4") int companies,
        @Schema(description = "Whether saving the change emails the affected companies' owners (always true for a "
                + "minimum wage change).", example = "true")
        boolean companiesNotified,
        @Schema(description = "Up to 10 affected companies, most workers first, then by name.")
        List<MinimumWageImpactCompanyResponse> topCompanies,
        @Schema(nullable = true, description = "Statutory previews only: always absent for a minimum wage change. "
                + "Listed so the three previews share one shape.")
        Object statutoryMoney,
        @Schema(nullable = true, description = "What the affected vacancies' bills and wages change by per day, from "
                + "the pay engine's quotes with the old and the new minimum wage. Always present on a minimum wage preview; its "
                + "two money figures are absent when they aren't worked out (see its notes).")
        MinimumWageImpactMoneyResponse minimumWageMoney,
        @Schema(nullable = true, description = "Late government notices only: the credits already made from the "
                + "notice's date, which keep the old minimum wage and are settled by hand. Absent otherwise.")
        MinimumWageImpactAlreadyCreditedResponse alreadyCredited,
        @Schema(description = "Caveats about the figures, in plain words.") List<String> notes
) {

    public static MinimumWageImpactResponse from(MinimumWageImpact impact) {
        MinimumWageImpact.Money money = impact.money();
        MinimumWageImpact.AlreadyCredited credited = impact.alreadyCredited();
        return new MinimumWageImpactResponse(impact.countedOn(), impact.scope(), impact.vacancies(), impact.workers(),
                impact.companies(), impact.companiesNotified(),
                impact.topCompanies().stream().map(c -> new MinimumWageImpactCompanyResponse(c.companyId(),
                        c.companyName(), c.vacancies(), c.workers())).toList(),
                null,
                money == null ? null : new MinimumWageImpactMoneyResponse(money.vacanciesBelow(), money.workersBelow(),
                        money.companyBillChangePerDay(), money.workerWagesChangePerDay(), money.vacanciesQuoted(),
                        money.vacanciesNotQuoted(), money.notes()),
                credited == null ? null : new MinimumWageImpactAlreadyCreditedResponse(credited.from(), credited.to(),
                        credited.credits(), credited.workers(), credited.companies(), credited.text()),
                impact.notes());
    }

    @Schema(description = "One affected company.")
    public record MinimumWageImpactCompanyResponse(
            UUID companyId,
            @Schema(example = "Acme Packaging Pvt Ltd") String companyName,
            @Schema(description = "Its running vacancies the change touches.", example = "3") int vacancies,
            @Schema(description = "Their distinct active workers.", example = "40") int workers
    ) {
    }

    @Schema(description = "What the affected vacancies' bills and wages change by per day. Rupees at 2 decimals.")
    public record MinimumWageImpactMoneyResponse(
            @Schema(description = "Vacancies whose pay falls below the new minimum wage.", example = "2")
            int vacanciesBelow,
            @Schema(description = "The active workers of those vacancies.", example = "18") int workersBelow,
            @Schema(description = "The change of the companies' bills per day, all affected workers together.",
                    example = "1450.00")
            BigDecimal companyBillChangePerDay,
            @Schema(description = "The change of the workers' wages per day, all affected workers together.",
                    example = "1260.00")
            BigDecimal workerWagesChangePerDay,
            @Schema(description = "Vacancies the figures were worked out for.", example = "12") int vacanciesQuoted,
            @Schema(description = "Vacancies left out of the figures (see `notes`).", example = "0")
            int vacanciesNotQuoted,
            @Schema(description = "What the figures leave out, in plain words.") List<String> notes
    ) {
    }

    @Schema(description = "The credits already made for a late government notice's dates.")
    public record MinimumWageImpactAlreadyCreditedResponse(
            @Schema(description = "The notice's date.", example = "2026-12-01") LocalDate from,
            @Schema(description = "The last day counted: today, or the day before a later rate starts.",
                    example = "2026-12-26")
            LocalDate to,
            @Schema(description = "Credits counted (originals only, not forfeited).", example = "310") int credits,
            @Schema(example = "25") int workers,
            @Schema(example = "3") int companies,
            @Schema(description = "The same, in one plain-words sentence.") String text
    ) {
    }
}
