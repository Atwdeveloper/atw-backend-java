package in.anytimework.atwbackend.payroll.statutory.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** A new statutory category with its first version. It starts OFF in every Pay Structure. */
public record CreateStatutoryCategoryRequest(
        @Schema(description = "Stable code used by government files; never changes. Capital letters, digits and _, "
                + "starting with a letter.", example = "LWF")
        @NotBlank @Size(max = 30)
        @Pattern(regexp = "^[A-Z][A-Z0-9_]*$", message = "must be capital letters, digits and _, starting with a letter")
        String code,
        @Schema(description = "Display name, unique (case and spaces ignored).", example = "Labour Welfare Fund")
        @NotBlank @Size(max = 100) String name,
        @Schema(description = "The first version: rules and one or more rows. It must be active. An age rule can be "
                + "added in a later change, once the rows exist.")
        @NotNull @Valid StatutoryVersionRequest firstVersion
) {
}
