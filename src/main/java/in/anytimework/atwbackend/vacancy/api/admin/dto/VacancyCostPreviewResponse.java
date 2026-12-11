package in.anytimework.atwbackend.vacancy.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * The per-worker cost breakdown plus a grand total for a vacancy's CURRENT {@code headcountRequired} -
 * mirrors {@code vacancy.application.VacancyCostPreviewView} field-for-field. See that type's own Javadoc
 * for why {@code grandTotal} is always computed live (never a stored, pre-multiplied figure) and why a
 * {@code DRAFT} vacancy and a {@code PUBLISHED} one compute identically.
 */
@Schema(description = "Per-worker cost breakdown and a grand total for this vacancy's CURRENT headcountRequired "
        + "(always read live, never a stored pre-multiplied total). Works the same for a DRAFT vacancy (computed "
        + "from today's rates) and a PUBLISHED one (uses the percentages frozen at publish time).")
public record VacancyCostPreviewResponse(
        UUID vacancyId,
        int headcountRequired,
        @Schema(description = "The vacancy's own payRate, in its own pay period.") BigDecimal rate,
        @Schema(description = "Bonus amount (payRate x bonusPercent%), zero if bonusPercent is unset.") BigDecimal bonus,
        @Schema(description = "EL amount, zero if unset.") BigDecimal el,
        @Schema(description = "Employer PF rupee amount, PF-wage-ceiling applied; zero if this designation has PF disabled.") BigDecimal employerPf,
        @Schema(description = "Employer ESI rupee amount; zero if this designation has ESIC disabled.") BigDecimal employerEsi,
        @Schema(description = "Gratuity rupee amount; zero if this designation has gratuity disabled.") BigDecimal gratuity,
        @Schema(description = "rate + bonus + el + employerPf + employerEsi + gratuity, for ONE worker. Excludes platform fee/GST (resolved only at monthly billing).")
        BigDecimal perWorkerSubtotal,
        @Schema(description = "perWorkerSubtotal x headcountRequired.") BigDecimal grandTotal
) {
}
