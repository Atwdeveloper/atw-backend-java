package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;

import java.time.Instant;
import java.util.UUID;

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
        String resolutionNote
) {
}
