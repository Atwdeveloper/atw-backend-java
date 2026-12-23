package in.anytimework.atwbackend.payroll.settings.application;

import in.anytimework.atwbackend.payroll.settings.domain.NumberRule;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.SettingChoice;

import java.util.List;

/**
 * One setting on the Payroll Settings screen: what it is, the value in force on the asked date and the changes
 * scheduled after it.
 *
 * @param current  the row in force on the date; {@code null} when the setting has no value then
 * @param upcoming the live rows after the date, nearest first
 */
public record PayrollSettingView(PayrollSettingKey key, List<SettingChoice> choices, NumberRule numberRule,
                                 PayrollSettingRowView current, List<PayrollSettingRowView> upcoming) {

    public PayrollSettingView {
        upcoming = List.copyOf(upcoming);
    }
}
