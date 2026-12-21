package in.anytimework.atwbackend.payroll.settings.application;

import java.util.List;

/**
 * The outcome of scheduling or cancelling a change.
 *
 * @param setting  the setting as it now stands (as of today)
 * @param message  the toast, e.g. {@code Normal working-day hours changes to 9 hours from 01-Jan-2027. Until then the
 *                 current value stays.}
 * @param warnings things to check that never block
 */
public record PayrollSettingChangeResult(PayrollSettingView setting, String message, List<String> warnings) {

    public PayrollSettingChangeResult {
        warnings = List.copyOf(warnings);
    }
}
