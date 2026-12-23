package in.anytimework.atwbackend.payroll.settings.application;

import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One dated value of a setting.
 *
 * @param value        the value in its API shape ({@link PayrollSettingValues#apiValue}); {@code null} only when the
 *                     stored row can't be read (a data bug, logged)
 * @param displayValue how the screen prints it, e.g. {@code 8 hours}
 */
public record PayrollSettingRowView(UUID id, PayrollSettingKey key, Object value, String displayValue,
                                    LocalDate effectiveFrom, String reason, PayrollSettingStatus status,
                                    ActorRef createdBy, Instant createdAt) {
}
