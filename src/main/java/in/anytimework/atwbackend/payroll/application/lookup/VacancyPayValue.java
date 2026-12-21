package in.anytimework.atwbackend.payroll.application.lookup;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One value the company picked on the vacancy form (plan §12 {@code payValues}): a Benefit or Extra Pay component of
 * the vacancy type's Pay Structure, its value in the component's unit (%, ₹, × or days), and for Overtime Pay the
 * "starts after" hours. Payroll checks it against the version in force ({@link VacancyPayTermsService}).
 *
 * @param startsAfterHours only for Overtime Pay; {@code null} keeps the Pay Structure's default
 */
public record VacancyPayValue(UUID componentId, BigDecimal value, Integer startsAfterHours) {
}
