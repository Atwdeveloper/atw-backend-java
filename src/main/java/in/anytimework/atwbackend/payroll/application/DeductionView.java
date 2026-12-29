package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;
import in.anytimework.atwbackend.payroll.domain.DeductionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One deduction as the admin screens show it.
 *
 * @param vacancyId       the assignment's vacancy; {@code null} only for a legacy row the V96 upgrade could not link
 * @param totalDeducted   what it has taken so far: its lines on credits that aren't FORFEITED
 * @param amountRemaining one-time only: what is still owed ({@code amount - totalDeducted}, never below zero);
 *                        {@code null} for a recurring deduction
 */
public record DeductionView(
        UUID id,
        UUID companyId,
        UUID workerId,
        UUID vacancyApplicationId,
        UUID vacancyId,
        String vacancyCode,
        UUID deductionTypeId,
        String deductionTypeName,
        BigDecimal amount,
        boolean recurring,
        LocalDate deductFrom,
        LocalDate deductUntil,
        DeductionStatus status,
        BigDecimal totalDeducted,
        BigDecimal amountRemaining,
        DeductionApprovalStatus approvalStatus,
        UUID requestedByAdminId,
        UUID decidedByAdminId,
        Instant decidedAt,
        Instant fullyRecoveredAt,
        Instant stoppedAt,
        UUID stoppedByAdminId,
        String stopReason,
        String reason,
        Instant createdAt
) {
}
