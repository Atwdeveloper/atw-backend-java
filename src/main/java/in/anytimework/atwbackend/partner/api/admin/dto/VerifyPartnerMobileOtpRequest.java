package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.util.UUID;

/** Step 2: the code the partner received by SMS. */
public record VerifyPartnerMobileOtpRequest(
        @Schema(description = "The otpId returned by step 1.") @NotNull UUID otpId,
        @Schema(description = "The 6-digit code from the SMS. Locally (atw.sms.provider=log) the SMS is not sent: "
                + "read the code from the application log ('[DEV SMS] ...').", example = "482913")
        @NotBlank @Pattern(regexp = PartnerFieldRules.SMS_CODE_REGEX, message = PartnerFieldRules.SMS_CODE_MESSAGE)
        String code
) {
    public VerifyPartnerMobileOtpRequest {
        code = code == null ? null : code.strip();
    }
}
