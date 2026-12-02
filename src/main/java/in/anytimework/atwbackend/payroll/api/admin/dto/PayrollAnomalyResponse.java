package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.PayrollAnomalyView;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;

import java.time.Instant;
import java.util.UUID;

public record PayrollAnomalyResponse(
        UUID id, UUID workerId, UUID companyId, UUID payrollCreditId, PayrollAnomalyType anomalyType, Instant detectedAt,
        String details, boolean resolved, Instant resolvedAt, UUID resolvedByAdminId, String resolutionNote
) {
    public static PayrollAnomalyResponse from(PayrollAnomalyView v) {
        return new PayrollAnomalyResponse(v.id(), v.workerId(), v.companyId(), v.payrollCreditId(), v.anomalyType(),
                v.detectedAt(), v.details(), v.resolved(), v.resolvedAt(), v.resolvedByAdminId(), v.resolutionNote());
    }
}
