package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.DeductionView;
import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;
import in.anytimework.atwbackend.payroll.domain.DeductionStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record DeductionResponse(
        UUID id,
        UUID companyId,
        UUID workerId,
        @Schema(description = "The vacancy assignment whose pay it comes out of.") UUID vacancyApplicationId,
        UUID vacancyId,
        @Schema(example = "VAC0000009") String vacancyCode,
        UUID deductionTypeId,
        @Schema(description = "The type's current name.", example = "Food") String deductionTypeName,
        @Schema(description = "One-time: the whole amount. Recurring: the amount per worked day.") BigDecimal amount,
        boolean recurring,
        LocalDate deductFrom,
        @Schema(description = "Recurring only; null = until the worker leaves the vacancy.") LocalDate deductUntil,
        @Schema(description = "Where it stands today: PENDING_APPROVAL, REJECTED, STOPPED, SCHEDULED (starts later), "
                + "ACTIVE, RECOVERED (one-time, all taken), ENDED (recurring, past its end date or the worker left), "
                + "NOT_RECOVERED (one-time, the worker left before all of it was taken: see `amountRemaining`).")
        DeductionStatus status,
        @Schema(description = "What it has taken so far from the worker's pay.") BigDecimal totalDeducted,
        @Schema(description = "One-time only: what is still owed (null for recurring). With status NOT_RECOVERED or "
                + "STOPPED, this is the amount that won't be collected.") BigDecimal amountRemaining,
        DeductionApprovalStatus approvalStatus,
        UUID requestedByAdminId,
        UUID decidedByAdminId,
        Instant decidedAt,
        @Schema(description = "One-time only: when the last of it was taken.") Instant fullyRecoveredAt,
        Instant stoppedAt,
        @Schema(description = "Null when the system stopped it (the 29 Dec 2026 upgrade).") UUID stoppedByAdminId,
        String stopReason,
        String reason,
        Instant createdAt
) {
    public static DeductionResponse from(DeductionView v) {
        return new DeductionResponse(v.id(), v.companyId(), v.workerId(), v.vacancyApplicationId(), v.vacancyId(),
                v.vacancyCode(), v.deductionTypeId(), v.deductionTypeName(), v.amount(), v.recurring(), v.deductFrom(),
                v.deductUntil(), v.status(), v.totalDeducted(), v.amountRemaining(), v.approvalStatus(),
                v.requestedByAdminId(), v.decidedByAdminId(), v.decidedAt(), v.fullyRecoveredAt(), v.stoppedAt(),
                v.stoppedByAdminId(), v.stopReason(), v.reason(), v.createdAt());
    }
}
