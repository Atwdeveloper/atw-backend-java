package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One company on the month overview ({@link PayrollMonthCloseService#list}): a company with payable credits (PENDING or
 * RELEASED) paid in the month, where its month stands and how much of its Salary pay is still Pending.
 *
 * @param companyName      the company's name, or "Unknown company" when it no longer exists (deleted)
 * @param state            the month's state; OPEN also when the company has no close row for it
 * @param earningsClosedAt when the month was released; {@code null} while OPEN
 * @param earningsClosedBy who released it (the System for the nightly release); {@code null} while OPEN
 * @param fullyClosedAt    when the month was fully closed; {@code null} until then
 * @param pendingNet       the net of the month's PENDING credits: each worker's month total rounded up to the paisa,
 *                         then added up
 * @param releasedNet      the same for the RELEASED credits
 * @param pendingCredits   how many of the month's credits are PENDING
 */
public record PayrollMonthOverviewRowView(
        UUID companyId,
        String companyName,
        PayrollMonthCloseState state,
        Instant earningsClosedAt,
        ActorRef earningsClosedBy,
        Instant fullyClosedAt,
        BigDecimal pendingNet,
        BigDecimal releasedNet,
        int pendingCredits
) {
}
