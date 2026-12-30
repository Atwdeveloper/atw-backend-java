package in.anytimework.atwbackend.payroll.cancellation.api.admin.dto;

import in.anytimework.atwbackend.payroll.cancellation.application.CancellationChargeView;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** One Cancellation Compensation (step 2h). The list leaves `shares` empty and `workersCharged` out. */
public record CancellationChargeResponse(
        UUID id,
        UUID companyId,
        String companyName,
        UUID vacancyId,
        String vacancyCode,
        @Schema(description = "DAILY, HOURLY, SALARY or PIECE_RATE.") String vacancyType,
        @Schema(description = "CANCEL (the vacancy ended now) or SHORTEN (its end date moved earlier).") String action,
        @Schema(description = "The vacancy's end date before the change.") LocalDate oldEndDate,
        @Schema(description = "Its last kept day after the change; null for a cancel that kept no day.",
                nullable = true) LocalDate lastKeptDay,
        @Schema(description = "The first removed working day (week-offs skipped), the day charged; null when only "
                + "week-offs (or nothing) were removed.", nullable = true) LocalDate firstRemovedDay,
        @Schema(description = "That day's shift start.", nullable = true) Instant shiftStartsAt,
        @Schema(description = "Hours left before that shift start at confirm, in whole minutes (2 decimals, rounded "
                + "down).", nullable = true, example = "13.00") BigDecimal hoursBefore,
        @Schema(description = "The window's % for those hours (Payroll Settings → Cancellation windows).",
                example = "25.00") BigDecimal windowPercent,
        @Schema(description = "The vacancy's pay rate at confirm.") BigDecimal payRate,
        @Schema(description = "One booked worker's one-day wage: Daily = the day rate; Hourly = the rate × the "
                + "shift's paid hours; Salary = the salary ÷ the days in that month; Piece Rate = the setting.")
        BigDecimal oneDayWage,
        @Schema(description = "Workers booked on the first removed day (those on approved leave not counted).")
        int workersBooked,
        @Schema(description = "Booked workers left out because they were on approved leave that day.")
        int workersOnLeave,
        @Schema(description = "Workers with a share (detail only).", nullable = true) Integer workersCharged,
        @Schema(description = "What the company owes: the sum of the shares.", example = "1250.00") BigDecimal total,
        @Schema(description = "AWAITING_PAYMENT (billed to the company; workers paid once it pays), NO_CHARGE "
                + "(nothing to pay) or VOIDED (cancelled by a Super Admin).") String status,
        @Schema(description = "Who at the company asked, when and how, as the admin typed it.") String requestedBy,
        UUID confirmedByAdminId,
        String confirmedBy,
        Instant confirmedAt,
        @Schema(nullable = true) String voidReason,
        @Schema(nullable = true) UUID voidedByAdminId,
        @Schema(nullable = true) String voidedBy,
        @Schema(nullable = true) Instant voidedAt,
        @Schema(description = "One per worker charged, by worker name (detail only).") List<Share> shares
) {

    public static CancellationChargeResponse from(CancellationChargeView v) {
        return new CancellationChargeResponse(v.id(), v.companyId(), v.companyName(), v.vacancyId(), v.vacancyCode(),
                v.vacancyType(), v.action(), v.oldEndDate(), v.lastKeptDay(), v.firstRemovedDay(), v.shiftStartsAt(),
                v.hoursBefore(), v.windowPercent(), v.payRate(), v.oneDayWage(), v.workersBooked(),
                v.workersOnLeave(), v.workersCharged() < 0 ? null : v.workersCharged(), v.total(), v.status(),
                v.requestedBy(), v.confirmedByAdminId(), v.confirmedBy(), v.confirmedAt(), v.voidReason(),
                v.voidedByAdminId(), v.voidedBy(), v.voidedAt(),
                v.shares().stream().map(s -> new Share(s.vacancyApplicationId(), s.workerId(), s.workerCode(),
                        s.workerName(), s.amount())).toList());
    }

    /** One worker's share: the one-day wage × the window's %, to the paisa. */
    public record Share(UUID vacancyApplicationId, UUID workerId, String workerCode, String workerName,
                        BigDecimal amount) {
    }
}
