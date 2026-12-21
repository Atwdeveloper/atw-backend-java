package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.application.BaseCandidate;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/** One tick box of "Of which components?" (design §8.1 shared record). */
public record BaseCandidateResponse(
        UUID componentId,
        String name,
        @Schema(description = "An Extra Pay item offered to a Breakup or Benefits component.") boolean extraPay,
        @Schema(description = "The tick box text: the name, plus ` (Extra Pay)` when `extraPay`.") String label
) {
    public static BaseCandidateResponse from(BaseCandidate c) {
        return new BaseCandidateResponse(c.componentId(), c.name(), c.extraPay(), c.label());
    }
}
