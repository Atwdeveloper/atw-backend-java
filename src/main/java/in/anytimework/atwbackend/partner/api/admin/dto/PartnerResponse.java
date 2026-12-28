package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.partner.domain.PartnerGender;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** The partner detail page: profile plus KYC, bank details, addresses and today's commission rule. */
public record PartnerResponse(
        UUID id,
        @Schema(example = "PRT0000001") String partnerCode,
        @Schema(example = "Ravi Kumar Patel") String fullName,
        @Schema(example = "1990-05-15") LocalDate dateOfBirth,
        @Schema(example = "MALE") PartnerGender gender,
        @Schema(example = "Ramesh Patel", nullable = true) String fatherName,
        @Schema(example = "9876543210") String mobileNumber,
        @Schema(description = "True when an SMS code proved this number (Aadhaar e-KYC registration).", example = "true")
        boolean mobileVerified,
        @Schema(nullable = true) Instant mobileVerifiedAt,
        @Schema(example = "ravi.patel@example.com", nullable = true) String email,
        @Schema(example = "5", nullable = true) Integer workExperienceYears,
        @Schema(example = "PENDING_APPROVAL") PartnerStatus status,
        @Schema(description = "Reason given with the latest status change.", nullable = true) String statusReason,
        @Schema(description = "First approval time.", nullable = true) Instant approvedAt,
        PartnerKycResponse kyc,
        @Schema(description = "Null until bank details are added.", nullable = true) PartnerBankDetailResponse bankDetail,
        @Schema(description = "0-2 addresses, PERMANENT first.") List<PartnerAddressResponse> addresses,
        @Schema(nullable = true) PartnerCurrentRuleResponse currentRule,
        @Schema(description = "Companies the partner holds today.", example = "3") long currentCompanyLinks,
        @Schema(description = "Workers the partner holds today.", example = "12") long currentWorkerLinks,
        Instant createdAt,
        Instant updatedAt
) {
}
