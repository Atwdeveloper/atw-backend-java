package in.anytimework.atwbackend.wallet.application;

import java.util.List;

/**
 * The outcome of scheduling or cancelling a change.
 *
 * @param setting  the row that was scheduled or cancelled, as it now stands
 * @param message  the toast, e.g. {@code Minimum withdrawal changes to ₹100.00 from 01-Feb-2027. Until then the
 *                 current value stays.}
 * @param warnings things to check that never block
 */
public record WalletSettingChangeResult(WalletSettingView setting, String message, List<String> warnings) {

    public WalletSettingChangeResult {
        warnings = List.copyOf(warnings);
    }
}
