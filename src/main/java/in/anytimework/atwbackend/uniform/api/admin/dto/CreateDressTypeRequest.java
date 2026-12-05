package in.anytimework.atwbackend.uniform.api.admin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateDressTypeRequest(
        @NotBlank @Size(max = 100) String name
) {
}
