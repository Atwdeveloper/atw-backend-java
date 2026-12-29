package in.anytimework.atwbackend.payroll.festival.api.admin.dto;

import in.anytimework.atwbackend.payroll.festival.application.FestivalCommand;
import in.anytimework.atwbackend.payroll.festival.domain.FestivalScope;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Add or change a company festival (payroll redesign step 2f). Only the list sizes are checked here; every rule comes
 * back as 422 {@code BUSINESS_RULE_VIOLATION} with one {@code fieldErrors} entry per problem.
 */
@Schema(description = "A company festival: its date, name, Festival Pay multiplier and what it covers.")
public record FestivalRequest(
        @Schema(description = "The company. A change can't move a festival to another company.",
                requiredMode = Schema.RequiredMode.REQUIRED)
        UUID companyId,
        @Schema(description = "The festival's date: tomorrow or later (India time).", example = "2027-11-08",
                requiredMode = Schema.RequiredMode.REQUIRED)
        LocalDate date,
        @Schema(description = "1 to 80 characters; spaces are tidied.", example = "Diwali",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @Size(max = 200) String name,
        @Schema(description = "The Festival Pay multiplier: at least 1, at most 4 decimals. A worked festival pays the day"
                + " plus (multiplier − 1) × the day's pay. It must fit the Festival Pay limits of every running vacancy"
                + " the festival covers on its date.", example = "2", requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal multiplier,
        @Schema(description = "ALL (every vacancy of the company), SITE (the vacancies at `siteIds`, published before or"
                + " after the festival) or VACANCY (`vacancyIds`).", requiredMode = Schema.RequiredMode.REQUIRED)
        FestivalScope scope,
        @Schema(description = "SITE only: the company's addresses (at least one).")
        @Size(max = 200) List<UUID> siteIds,
        @Schema(description = "VACANCY only: published vacancies of the company that run on the date (at least one).")
        @Size(max = 500) List<UUID> vacancyIds) {

    public FestivalCommand toCommand() {
        return new FestivalCommand(companyId, date, name, multiplier, scope, siteIds, vacancyIds);
    }
}
