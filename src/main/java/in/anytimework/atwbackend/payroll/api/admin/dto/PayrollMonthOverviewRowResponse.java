package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.PayrollMonthOverviewRowView;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One company on the month overview (see {@link PayrollMonthOverviewRowView}): a company with Pending or Released
 * credits paid in the month, where its month stands, and how much of its Salary pay is still Pending.
 */
public record PayrollMonthOverviewRowResponse(
        UUID companyId,
        @Schema(description = "The company's name; \"Unknown company\" when it was deleted.")
        String companyName,
        @Schema(description = "OPEN (not released yet; also a company with no close row for the month), "
                + "EARNINGS_CLOSED (released) or FULLY_CLOSED.")
        PayrollMonthCloseState state,
        @Schema(description = "When the month was released.", nullable = true)
        Instant earningsClosedAt,
        @Schema(description = "Who released it: an admin, or System for the nightly release on billing day.",
                nullable = true)
        ActorRef earningsClosedBy,
        @Schema(description = "When the month was fully closed.", nullable = true)
        Instant fullyClosedAt,
        @Schema(description = "The net of the month's PENDING credits: each worker's month total rounded up to the "
                + "paisa, then added up.", example = "15000.00")
        BigDecimal pendingNet,
        @Schema(description = "The net of the month's RELEASED credits, added up the same way.", example = "0.00")
        BigDecimal releasedNet,
        @Schema(description = "How many of the month's credits are PENDING.")
        int pendingCredits
) {
    public static PayrollMonthOverviewRowResponse from(PayrollMonthOverviewRowView v) {
        return new PayrollMonthOverviewRowResponse(v.companyId(), v.companyName(), v.state(), v.earningsClosedAt(),
                v.earningsClosedBy(), v.fullyClosedAt(), v.pendingNet(), v.releasedNet(), v.pendingCredits());
    }
}
