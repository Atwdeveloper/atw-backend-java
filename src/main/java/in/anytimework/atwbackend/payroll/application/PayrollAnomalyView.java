package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;

import java.time.Instant;
import java.time.YearMonth;
import java.util.UUID;

/**
 * One anomaly of the worklist.
 *
 * @param periodMonth                the payroll month a {@link PayrollAnomalyType#MONTH_NET_NEGATIVE} is about (plan
 *                                   §18 AS-62); {@code null} on every other kind
 * @param statutoryCategoryVersionId the late notice an {@link PayrollAnomalyType#ARREARS_NOT_AUTOMATIC} is about (plan
 *                                   §18 AT-2); {@code null} on every other kind
 */
public record PayrollAnomalyView(
        UUID id,
        UUID workerId,
        UUID companyId,
        UUID payrollCreditId,
        PayrollAnomalyType anomalyType,
        Instant detectedAt,
        String details,
        boolean resolved,
        Instant resolvedAt,
        UUID resolvedByAdminId,
        String resolutionNote,
        YearMonth periodMonth,
        UUID statutoryCategoryVersionId
) {
}
