package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.shared.exception.ApplicationException;
import org.springframework.http.HttpStatus;

/**
 * Thrown by {@link PayrollSettingLookup} when a Payroll Setting has no value on the asked date - a configuration gap
 * on ATW's side. (Until step 1f the old engine's statutory-rate lookup threw it too; that lookup is deleted.)
 *
 * <p>Deliberately NOT a {@code BusinessRuleException}/{@code ResourceNotFoundException}: those model an END USER
 * doing something the system correctly rejects. A missing payroll value is never a valid zero and never something
 * the caller's input could have avoided, so the lookups fail loudly rather than return {@code null}/zero (which a
 * calculation could silently treat as "no deduction"/"no cap"). HTTP 500, code {@code PAYROLL_RATE_NOT_CONFIGURED}
 * (the code predates step 1c and is kept for the frontend): fix it in the admin screens.</p>
 */
public class PayrollRateNotConfiguredException extends ApplicationException {

    public PayrollRateNotConfiguredException(String message) {
        super(HttpStatus.INTERNAL_SERVER_ERROR, "PAYROLL_RATE_NOT_CONFIGURED", message);
    }
}
