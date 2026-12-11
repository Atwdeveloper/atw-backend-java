package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** Shared status-update body for every payroll-module concept (rates/settings/components/mappings) - an explicit target, not a blind toggle. Mirrors {@code masterdata.api.admin.dto.UpdateActiveStatusRequest}'s identical shape; not reused directly across modules since {@code masterdata.api.admin.dto} is not an exposed named interface. */
public record UpdateActiveStatusRequest(
        @Schema(description = "Target status to set. Always an explicit value, never a blind toggle, so two "
                + "concurrent calls cannot race into an unpredictable end state.", example = "INACTIVE")
        @NotNull ActiveStatus status
) {
}
