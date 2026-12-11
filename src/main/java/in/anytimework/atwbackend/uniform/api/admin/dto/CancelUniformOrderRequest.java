package in.anytimework.atwbackend.uniform.api.admin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CancelUniformOrderRequest(
        @NotBlank @Size(max = 500) String reason
) {
}
