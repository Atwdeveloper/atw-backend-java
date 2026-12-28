package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * Status-update body for partner-module concepts with an ACTIVE/INACTIVE lifecycle. Same shape as
 * {@code payroll.api.admin.dto.UpdateActiveStatusRequest}; not reused directly because another module's
 * {@code api} DTO package is not part of its public (named-interface) surface.
 */
public record UpdateActiveStatusRequest(
        @Schema(description = "Target status to set. Always an explicit value, never a blind toggle, so two "
                + "concurrent calls cannot race into an unpredictable end state.", example = "INACTIVE")
        @NotNull ActiveStatus status
) {
}
