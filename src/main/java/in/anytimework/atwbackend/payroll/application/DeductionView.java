package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record DeductionView(
        UUID id,
        UUID companyId,
        UUID workerId,
        UUID vacancyApplicationId,
        UUID deductionTypeId,
        String deductionTypeName,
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
}
