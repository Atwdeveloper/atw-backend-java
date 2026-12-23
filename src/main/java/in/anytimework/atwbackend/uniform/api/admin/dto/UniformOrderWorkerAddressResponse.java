package in.anytimework.atwbackend.uniform.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One of the worker's addresses, read live from the worker's profile (not a snapshot "
        + "taken when the order was placed). City/state are names, not ids. Any field may be null.")
public record UniformOrderWorkerAddressResponse(
        @Schema(example = "Worker Hostel") String line1,
        @Schema(example = "Sector 18", nullable = true) String line2,
        @Schema(example = "Gurugram", nullable = true) String city,
        @Schema(example = "Haryana", nullable = true) String state,
        @Schema(example = "122001", nullable = true) String pincode
) {
}
