package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;

import java.util.UUID;

public record PayrollAnomalySearchCriteria(UUID companyId, UUID workerId, PayrollAnomalyType anomalyType, Boolean resolved) {
}
