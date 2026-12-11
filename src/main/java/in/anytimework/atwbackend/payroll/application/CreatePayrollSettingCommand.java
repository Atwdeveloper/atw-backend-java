package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollSettingKey;

import java.time.LocalDate;

/** Input to {@link PayrollSettingService#create}. Mirrors {@link CreatePayrollRateCommand}'s role exactly. */
public record CreatePayrollSettingCommand(PayrollSettingKey settingKey, String settingValue, LocalDate effectiveFrom) {
}
