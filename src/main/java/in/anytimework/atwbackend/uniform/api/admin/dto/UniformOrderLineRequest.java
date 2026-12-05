package in.anytimework.atwbackend.uniform.api.admin.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record UniformOrderLineRequest(
        @NotNull UUID uniformItemId,
        @NotBlank @Size(max = 30) String size,
        @NotNull @Min(1) Integer quantity
) {
}
