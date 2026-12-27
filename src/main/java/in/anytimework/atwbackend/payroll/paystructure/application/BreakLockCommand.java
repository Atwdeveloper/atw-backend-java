package in.anytimework.atwbackend.payroll.paystructure.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * A Super Admin's lock break (payroll redesign step 2e): set some company values of one running vacancy's current Pay
 * Structure version from {@code effectiveFrom}, every other value staying as it is. The preview and the save take the
 * same command; the preview ignores the reason.
 *
 * @param vacancyId     the vacancy
 * @param effectiveFrom the first day of the new values: tomorrow (IST) or later, any day of the month
 * @param reason        why; required to save, kept for the audit trail, never emailed to companies
 * @param values        the values to set (1 to 20), each a company choice of the vacancy's version, inside its limits.
 *                      Kept as sent, a {@code null} entry included, so a refusal names the entry by its position
 *                      ({@code values[i].componentId})
 */
public record BreakLockCommand(UUID vacancyId, LocalDate effectiveFrom, String reason, List<Value> values) {

    public BreakLockCommand {
        values = values == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(values));
    }

    /**
     * One value to set.
     *
     * @param componentId      the component, from the vacancy's pay terms ({@code breakable} values only)
     * @param value            the new value, in the component's unit
     * @param startsAfterHours Overtime Pay only: the new "starts after" hours; {@code null} keeps the current hours
     */
    public record Value(UUID componentId, BigDecimal value, Integer startsAfterHours) {
    }
}
