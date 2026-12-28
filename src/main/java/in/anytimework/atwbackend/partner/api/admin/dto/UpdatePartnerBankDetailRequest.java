package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Creates or replaces the payout account (send all four). A real change clears the verification and restarts the 24h payout hold. */
public record UpdatePartnerBankDetailRequest(
        @Schema(description = "Name exactly as the bank has it.", example = "RAVI KUMAR PATEL")
        @NotBlank @Size(max = 150) String accountHolderName,
        @Schema(example = "State Bank of India") @NotBlank @Size(max = 150) String bankName,
        @Schema(description = "9-18 digits. Stored encrypted; shown masked.", example = "33412345678")
        @NotBlank @Pattern(regexp = PartnerFieldRules.ACCOUNT_NUMBER_REGEX, message = PartnerFieldRules.ACCOUNT_NUMBER_MESSAGE)
        String accountNumber,
        @Schema(description = "Lowercase accepted.", example = "SBIN0001234")
        @NotBlank @Pattern(regexp = PartnerFieldRules.IFSC_REGEX, message = PartnerFieldRules.IFSC_MESSAGE)
        String ifscCode
) {
    public UpdatePartnerBankDetailRequest {
        accountNumber = PartnerFieldRules.normalizeDigits(accountNumber);
        ifscCode = PartnerFieldRules.normalizeUpper(ifscCode);
    }
}
