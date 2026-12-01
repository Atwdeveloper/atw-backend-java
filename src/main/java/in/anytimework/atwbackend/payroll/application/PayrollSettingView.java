package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;

import java.time.LocalDate;
import java.util.UUID;

/** Full detail for a payroll setting row. Mirrors {@link PayrollRateView}'s role exactly. */
public record PayrollSettingView(UUID id, PayrollSettingKey settingKey, String settingValue, LocalDate effectiveFrom, ActiveStatus status) {
}
