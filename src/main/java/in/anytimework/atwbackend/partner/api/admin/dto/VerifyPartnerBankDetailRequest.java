package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.partner.domain.PartnerBankVerificationMethod;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

public record VerifyPartnerBankDetailRequest(
        @Schema(description = "PENNY_DROP = real check through the bank-verification provider; PASSBOOK = you "
                + "checked the passbook / cancelled cheque yourself.", example = "PENNY_DROP")
        @NotNull PartnerBankVerificationMethod method
) {
}
