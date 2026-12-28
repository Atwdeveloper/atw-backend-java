package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/** Used by "transfer one link" and by "transfer all links". */
public record TransferPartnerLinkRequest(
        @Schema(description = "The ACTIVE partner who takes over the link(s).") @NotNull UUID toPartnerId,
        @Schema(example = "Partner is leaving ATW") @NotBlank @Size(max = 500) String reason
) {
}
