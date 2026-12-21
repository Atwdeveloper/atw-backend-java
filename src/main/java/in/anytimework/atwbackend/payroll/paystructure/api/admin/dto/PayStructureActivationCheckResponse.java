package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.application.ActivationItem;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureActivationCheckView;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/** The Activate dialog's checks for a date (#13), ✅ lines included, in the screen's order. */
public record PayStructureActivationCheckResponse(
        List<Item> items,
        @Schema(description = "No BLOCK line: Activate would succeed with this date.") boolean canActivate,
        int blockCount,
        int warnCount,
        @Schema(description = "The structure's lock token now, for the Activate call.") long revision
) {
    public record Item(
            @Schema(description = "OK (✅), WARN (⚠️) or BLOCK (⛔).") ActivationItem.Status status,
            String text,
            @Schema(description = "The rule code; empty on OK lines.", nullable = true) String code,
            List<UUID> componentIds) {
    }

    public static PayStructureActivationCheckResponse from(PayStructureActivationCheckView v) {
        return new PayStructureActivationCheckResponse(
                v.items().stream().map(i -> new Item(i.status(), i.text(), i.code(), i.componentIds())).toList(),
                v.canActivate(), v.blockCount(), v.warnCount(), v.revision());
    }
}
