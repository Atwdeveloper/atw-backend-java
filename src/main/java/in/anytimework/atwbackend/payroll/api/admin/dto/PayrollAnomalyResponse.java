package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.PayrollAnomalyView;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.YearMonth;
import java.util.UUID;

public record PayrollAnomalyResponse(
        UUID id, UUID workerId, UUID companyId, UUID payrollCreditId, PayrollAnomalyType anomalyType, Instant detectedAt,
        String details, boolean resolved, Instant resolvedAt, UUID resolvedByAdminId, String resolutionNote,
        @Schema(description = "The payroll month a MONTH_NET_NEGATIVE is about (yyyy-MM); left out for every other "
                + "kind.", example = "2026-10") YearMonth periodMonth
) {
    public static PayrollAnomalyResponse from(PayrollAnomalyView v) {
        return new PayrollAnomalyResponse(v.id(), v.workerId(), v.companyId(), v.payrollCreditId(), v.anomalyType(),
                v.detectedAt(), v.details(), v.resolved(), v.resolvedAt(), v.resolvedByAdminId(), v.resolutionNote(),
                v.periodMonth());
    }
}
