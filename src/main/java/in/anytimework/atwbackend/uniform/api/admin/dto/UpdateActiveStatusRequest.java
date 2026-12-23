package in.anytimework.atwbackend.uniform.api.admin.dto;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * Module-local copy of the same tiny shape {@code masterdata.api.admin.dto.UpdateActiveStatusRequest}
 * already defines - not reused directly, since that type lives in masterdata's own {@code api.admin.dto}
 * package (not a published cross-module interface) and this module should not depend on masterdata's
 * internals for a one-field DTO. Mirrors it exactly.
 */
public record UpdateActiveStatusRequest(
        @Schema(description = "Target status to set. Always an explicit value, never a blind toggle, so two "
                + "concurrent calls cannot race into an unpredictable end state.", example = "INACTIVE")
        @NotNull ActiveStatus status
) {
}
