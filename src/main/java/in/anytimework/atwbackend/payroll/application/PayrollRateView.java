package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollRateType;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Full detail for a payroll rate row - used for every {@link PayrollRateService} read method and every
 * mutation's return value, converted into the wire-level {@code PayrollRateResponse} by
 * {@code AdminPayrollRateController}. Fills the same read-model role this pattern always serves for an effective-dated rate.
 */
public record PayrollRateView(UUID id, PayrollRateType rateType, BigDecimal rateValue, LocalDate effectiveFrom, ActiveStatus status) {
}
