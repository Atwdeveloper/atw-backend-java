package in.anytimework.atwbackend.worker.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/**
 * Every field below is masked unless the caller holds workers.view_bank_details - a dedicated unmask
 * permission, independent of the kyc module's workers.kyc.view_sensitive. accountHolderName/bankName
 * keep their last 4 characters (same rule as accountNumber); ifscCode keeps its first 2 and last 2
 * characters, since its middle segment is what actually identifies a branch.
 */
@Schema(description = "A worker's bank/payout detail. When none has been saved yet, every field is "
        + "returned as null/false - not a 404, since the sub-resource simply doesn't exist yet.")
public record WorkerBankDetailResponse(
        @Schema(description = "Masked to the last 4 characters (e.g. \"***********Sharma\") unless the "
                + "caller also holds workers.view_bank_details.", example = "***************arma") String accountHolderName,
        @Schema(description = "Masked to the last 4 characters unless the caller also holds workers.view_bank_details.",
                example = "***************ndia") String bankName,
        @Schema(description = "Masked (e.g. \"**********1234\") unless the caller also holds "
                + "workers.view_bank_details, in which case the full decrypted number is returned.",
                example = "**********5678") String accountNumber,
        @Schema(description = "Masked to its first 2 and last 2 characters (the bank-code prefix stays "
                + "visible; the branch-identifying middle doesn't) unless the caller also holds "
                + "workers.view_bank_details.", example = "SB*******34") String ifscCode,
        @Schema(description = "Not modifiable through this endpoint - reflects verification performed "
                + "elsewhere, if any.") boolean verified,
        @Schema(nullable = true) Instant verifiedAt
) {
}
