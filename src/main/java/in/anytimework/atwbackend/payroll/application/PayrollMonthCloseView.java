package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

/**
 * One company's payroll month as the month-close screen shows it (plan §18 AJ-20, AR-4): where the month stands, who
 * moved it and when, and its Salary money split into Pending and Released. Every read returns one, also for a month
 * with no close row yet (then OPEN, with no id and no times).
 *
 * @param id               the month's close row; {@code null} while the month has none (it is OPEN)
 * @param state            OPEN, EARNINGS_CLOSED (released: "Release last month" was done) or FULLY_CLOSED
 * @param earningsClosedAt when the month was released (its earnings closed); {@code null} while OPEN
 * @param earningsClosedBy who released it (the System for the nightly release on billing day); {@code null} while
 *                         OPEN
 * @param fullyClosedAt    when the month was fully closed; {@code null} until then
 * @param fullyClosedBy    who fully closed it; {@code null} until then
 * @param pendingNet       the net of the month's PENDING credits: each worker's month total rounded up to the paisa,
 *                         then added up (the salary sheet's rule)
 * @param releasedNet      the same for the month's RELEASED credits
 * @param pendingCredits   how many of the month's credits are PENDING
 * @param changed          {@code true} when this call moved the month on (released it, or fully closed it); always
 *                         {@code false} on a read
 * @param creditsReleased  how many PENDING credits this call made RELEASED; 0 on a read and on a full close
 */
public record PayrollMonthCloseView(
        UUID id,
        UUID companyId,
        YearMonth yearMonth,
        PayrollMonthCloseState state,
        Instant earningsClosedAt,
        ActorRef earningsClosedBy,
        Instant fullyClosedAt,
        ActorRef fullyClosedBy,
        String trrn,
        String challanNumber,
        LocalDate challanFiledAt,
        BigDecimal pendingNet,
        BigDecimal releasedNet,
        int pendingCredits,
        boolean changed,
        int creditsReleased
) {
}
