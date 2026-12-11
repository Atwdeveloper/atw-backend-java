package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.DeductionView;
import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;
import in.anytimework.atwbackend.payroll.domain.DeductionType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record DeductionResponse(
        UUID id,
        UUID companyId,
        UUID workerId,
        UUID vacancyApplicationId,
        DeductionType deductionType,
        BigDecimal amount,
        boolean recurring,
        DeductionApprovalStatus approvalStatus,
        UUID requestedByAdminId,
        UUID decidedByAdminId,
        Instant decidedAt,
        Instant appliedAt,
        String reason,
        Instant createdAt
) {
    public static DeductionResponse from(DeductionView v) {
        return new DeductionResponse(v.id(), v.companyId(), v.workerId(), v.vacancyApplicationId(), v.deductionType(),
                v.amount(), v.recurring(), v.approvalStatus(), v.requestedByAdminId(), v.decidedByAdminId(), v.decidedAt(),
                v.appliedAt(), v.reason(), v.createdAt());
    }
}
