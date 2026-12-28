package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * Creates a new commission rule. The two percentages and the cap can never be edited afterwards - a
 * change of terms is always a new rule. The "both shares together at most 100" rule is checked by the
 * service (it spans two fields), with the database as backstop.
 */
public record CreatePartnerCommissionRuleRequest(
        @Schema(description = "Unique rule name (case-insensitive).", example = "Standard 2027")
        @NotBlank @Size(max = 100) String name,
        @Schema(description = "Optional note shown to admins choosing a rule.",
                example = "Pilot terms from spec 12.3: 10% company + 10% worker.")
        @Size(max = 500) String description,
        @Schema(description = "Percent of ATW's service fee (ex-GST) earned on companies the partner holds. "
                + "0-100, two decimals.", example = "10.00")
        @NotNull @DecimalMin("0.00") @DecimalMax("100.00") @Digits(integer = 3, fraction = 2)
        BigDecimal companySharePercent,
        @Schema(description = "Percent of ATW's service fee (ex-GST) earned on workers the partner sourced. "
                + "0-100, two decimals. companySharePercent + workerSharePercent must not exceed 100.",
                example = "10.00")
        @NotNull @DecimalMin("0.00") @DecimalMax("100.00") @Digits(integer = 3, fraction = 2)
        BigDecimal workerSharePercent,
        @Schema(description = "Optional hard cap, in rupees, on commission from one company in one month. "
                + "Omit or null for no cap. Must be > 0 when given.", example = "25000.00")
        @DecimalMin("0.01") @Digits(integer = 10, fraction = 2)
        BigDecimal monthlyCapPerCompany
) {
}
