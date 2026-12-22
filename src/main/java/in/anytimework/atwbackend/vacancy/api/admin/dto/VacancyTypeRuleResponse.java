package in.anytimework.atwbackend.vacancy.api.admin.dto;

import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import io.swagger.v3.oas.annotations.media.Schema;

/** One vacancy type's fixed rules, for the vacancy form. */
@Schema(description = "One vacancy type's fixed rules. Changed only by a database migration, never by an admin.")
public record VacancyTypeRuleResponse(
        VacancyType vacancyType,
        @Schema(description = "Every vacancy of this type is paid out at this frequency (SALARY: MONTHLY; DAILY, "
                + "HOURLY and PIECE_RATE: DAILY). The vacancy form shows it read-only.") PayoutFrequency payoutFrequency) {
}
