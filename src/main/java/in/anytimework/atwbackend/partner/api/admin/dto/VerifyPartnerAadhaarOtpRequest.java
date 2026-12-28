package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/** Step 4: the OTP UIDAI sent to the partner's Aadhaar-linked mobile number. */
public record VerifyPartnerAadhaarOtpRequest(
        @Schema(description = "The verificationId returned by step 3.") @NotNull UUID verificationId,
        @Schema(description = "The Aadhaar OTP. With the local stub provider only 123456 is accepted.",
                example = "123456")
        @NotBlank @Size(max = 10) String otp
) {
    public VerifyPartnerAadhaarOtpRequest {
        otp = otp == null ? null : otp.strip();
    }
}
