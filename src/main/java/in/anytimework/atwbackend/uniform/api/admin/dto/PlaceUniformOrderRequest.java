package in.anytimework.atwbackend.uniform.api.admin.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

public record PlaceUniformOrderRequest(
        @NotEmpty @Valid List<UniformOrderLineRequest> lines
) {
}
