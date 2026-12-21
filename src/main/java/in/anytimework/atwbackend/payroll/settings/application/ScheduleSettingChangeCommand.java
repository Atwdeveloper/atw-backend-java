package in.anytimework.atwbackend.payroll.settings.application;

import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;

/**
 * "Schedule a change" (plan §10 {@code POST /settings}): {@code key} becomes {@code value} from {@code effectiveFrom}.
 *
 * @param value  the new value in its JSON shape (see {@code SettingType}); checked by {@link PayrollSettingValues#parse}
 * @param reason why; required to save, not needed for the impact preview
 */
public record ScheduleSettingChangeCommand(PayrollSettingKey key, JsonNode value, LocalDate effectiveFrom,
                                           String reason) {
}
