package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Used by "end one link" and by "end all links". */
public record EndPartnerLinkRequest(
        @Schema(example = "Partner left ATW") @NotBlank @Size(max = 500) String reason
) {
}
