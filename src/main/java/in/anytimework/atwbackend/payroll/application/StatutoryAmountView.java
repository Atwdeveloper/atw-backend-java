package in.anytimework.atwbackend.payroll.application;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One statutory row's amount on a report (design §20.4): the pay slip's worker and company lists (a month total) and
 * the earning calendar's worker lines (one credit). The name and category are the rate row's
 * ({@code statutory_component_rate}); on a month total, the newest rate row used that month.
 *
 * @param categoryCode the statutory category, e.g. {@code EPF}, {@code ESIC}, {@code GRATUITY}
 * @param name         the statutory row's name, e.g. {@code Employee PF}
 */
public record StatutoryAmountView(UUID statutoryComponentId, String categoryCode, String name, BigDecimal amount) {
}
