package in.anytimework.atwbackend.payroll.cancellation.api.admin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Why a Super Admin cancels a charge (ATW's own mistake). */
public record VoidCancellationChargeRequest(@NotBlank @Size(max = 500) String reason) {
}
