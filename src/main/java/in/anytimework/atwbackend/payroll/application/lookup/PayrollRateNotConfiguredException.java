package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.shared.exception.ApplicationException;
import org.springframework.http.HttpStatus;

/**
 * Thrown by {@link PayrollRateLookupService} when no {@code ACTIVE} row's {@code effectiveFrom} is on or
 * before the requested date - i.e. nobody has ever configured this statutory rate/setting.
 *
 * <p>Deliberately NOT a {@code BusinessRuleException}/{@code ResourceNotFoundException}: those model an
 * END USER doing something the system correctly rejects (a bad request, an unknown id). A missing payroll
 * rate is the opposite - a configuration gap on ATW's own side, never a valid zero and never something the
 * caller's input could have avoided - so {@link PayrollRateLookupService}/{@link PayComponentLookupService}
 * fail loudly here rather than silently returning {@code null}/zero (which a payroll calculation could
 * then silently treat as "no deduction"/"no cap", a financial-correctness bug far worse than a thrown
 * exception). Maps to HTTP 500 - this is an operational/configuration problem to fix in the admin screens,
 * not a client mistake.</p>
 */
public class PayrollRateNotConfiguredException extends ApplicationException {

    public PayrollRateNotConfiguredException(String message) {
        super(HttpStatus.INTERNAL_SERVER_ERROR, "PAYROLL_RATE_NOT_CONFIGURED", message);
    }
}
