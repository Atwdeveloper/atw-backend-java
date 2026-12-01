package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollRateType;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Input to {@link PayrollRateService#create} - the service's own command shape, built by
 * {@code AdminPayrollRateController} from the wire-level {@code CreatePayrollRateRequest}, never that
 * Request DTO itself. Fills the same input-shaping role this pattern always serves between a controller and its service.
 */
public record CreatePayrollRateCommand(PayrollRateType rateType, BigDecimal rateValue, LocalDate effectiveFrom) {
}
