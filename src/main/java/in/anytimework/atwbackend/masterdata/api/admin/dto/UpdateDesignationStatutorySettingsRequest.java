package in.anytimework.atwbackend.masterdata.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/**
 * Super-Admin-only (see {@code AdminDesignationController}'s {@code PUT /{id}/statutory-settings} -
 * no {@code designation.edit}/{@code designation.*} permission grants this). Always a full replace of
 * all four fields, same "explicit target state, not a partial patch" shape as
 * {@link UpdateActiveStatusRequest} - there is no implicit carry-forward of whatever was set before.
 *
 * <p>{@code pfEnabled}/{@code esicEnabled}/{@code gratuityEnabled} are boxed {@link Boolean}, not
 * primitive {@code boolean}, specifically so a caller that omits one of them gets a clean 400
 * VALIDATION_ERROR instead of Jackson silently defaulting the missing field to {@code false} - an easy
 * way to accidentally switch off a statutory contribution platform-wide for a designation.</p>
 */
public record UpdateDesignationStatutorySettingsRequest(
        @Schema(description = "Whether a vacancy posted under this designation includes employer PF "
                + "contribution in its cost calculation.", example = "true")
        @NotNull Boolean pfEnabled,
        @Schema(description = "Whether a vacancy posted under this designation includes employer ESIC "
                + "contribution in its cost calculation.", example = "true")
        @NotNull Boolean esicEnabled,
        @Schema(description = "Whether a vacancy posted under this designation includes employer Gratuity "
                + "contribution in its cost calculation.", example = "true")
        @NotNull Boolean gratuityEnabled,
        @Schema(description = "Optional ceiling on the total DAILY gross pay a vacancy posted under this "
                + "designation may offer. Omit or send null for no cap. When provided, must be greater than "
                + "zero - up to 8 integer and 2 fraction digits.", nullable = true, example = "25000.00")
        @DecimalMin(value = "0.01") @Digits(integer = 8, fraction = 2) BigDecimal maxDailyGrossPayCap
) {
}
