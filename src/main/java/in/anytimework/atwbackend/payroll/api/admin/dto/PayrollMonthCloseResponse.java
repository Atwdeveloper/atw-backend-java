package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseView;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.payroll.monthend.application.MonthFiguresStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

/**
 * One company's payroll month on the month-close screen (see {@link PayrollMonthCloseView}): its state, who moved it
 * and when, its Salary money split into Pending and Released, and what the call just did. Empty fields are left out of
 * the JSON (a month with no close row has no id and no times).
 */
public record PayrollMonthCloseResponse(
        @Schema(description = "The month's close row; left out while the month has none (it is OPEN).",
                nullable = true)
        UUID id,
        UUID companyId,
        @Schema(description = "The payroll month.", example = "2026-12")
        YearMonth yearMonth,
        @Schema(description = "OPEN (not released yet; also a month with no close row), EARNINGS_CLOSED (released: "
                + "its Salary pay is Released) or FULLY_CLOSED.")
        PayrollMonthCloseState state,
        @Schema(description = "When the month was released (its earnings closed).", nullable = true)
        Instant earningsClosedAt,
        @Schema(description = "Who released it: an admin, or System for the nightly release on billing day. Left out "
                + "while the month is OPEN.", nullable = true)
        ActorRef earningsClosedBy,
        @Schema(description = "When the month was fully closed.", nullable = true)
        Instant fullyClosedAt,
        @Schema(description = "Who fully closed it. Left out until then.", nullable = true)
        ActorRef fullyClosedBy,
        String trrn,
        String challanNumber,
        LocalDate challanFiledAt,
        @Schema(description = "The net of the month's PENDING credits (Salary pay waiting for the release or the "
                + "worker's exit): each worker's month total rounded up to the paisa, then added up.",
                example = "15000.00")
        BigDecimal pendingNet,
        @Schema(description = "The net of the month's RELEASED credits, added up the same way.", example = "0.00")
        BigDecimal releasedNet,
        @Schema(description = "How many of the month's credits are PENDING.")
        int pendingCredits,
        @Schema(description = "true when this call moved the month on (released it, or fully closed it); false on a "
                + "read and on a repeat.")
        boolean changed,
        @Schema(description = "How many PENDING credits this call made RELEASED (0 on a read, a repeat and a full "
                + "close).")
        int creditsReleased,
        @Schema(description = "Where the month's report figures come from (month-end rounding, step 2c): PROVISIONAL "
                + "until the month is fully closed (worked out live, can still change), FINAL once \"Close fully\" "
                + "froze them, CLOSED_BEFORE_ROUNDING for a month fully closed before month-end rounding existed "
                + "(shown as before, no round off).")
        MonthFiguresStatus figuresStatus,
        @Schema(description = "What \"Close fully\" froze and paid as month-end rounding. Left out unless "
                + "figuresStatus is FINAL.", nullable = true)
        Rounding rounding
) {

    /** The month-end rounding of a fully closed month (step 2c). */
    public record Rounding(
            @Schema(description = "How many workers' months were frozen.", example = "42")
            int workers,
            @Schema(description = "The total of their Round off lines (each worker's net minus net before "
                    + "rounding).", example = "21.37")
            BigDecimal roundOff,
            @Schema(description = "How many ROUNDING credits were posted (none for a worker whose rounding was "
                    + "zero).", example = "41")
            int roundingCredits,
            @Schema(description = "The total of those credits, 6 decimals like every credit: what the round off "
                    + "added to the month's released money. Can differ from roundOff by a few paise fractions.",
                    example = "21.364219")
            BigDecimal roundingTotal
    ) {
    }

    public static PayrollMonthCloseResponse from(PayrollMonthCloseView v) {
        PayrollMonthCloseView.Rounding r = v.rounding();
        return new PayrollMonthCloseResponse(v.id(), v.companyId(), v.yearMonth(), v.state(), v.earningsClosedAt(),
                v.earningsClosedBy(), v.fullyClosedAt(), v.fullyClosedBy(), v.trrn(), v.challanNumber(),
                v.challanFiledAt(), v.pendingNet(), v.releasedNet(), v.pendingCredits(), v.changed(),
                v.creditsReleased(), v.figuresStatus(),
                r == null ? null : new Rounding(r.workers(), r.roundOff(), r.roundingCredits(), r.roundingTotal()));
    }
}
