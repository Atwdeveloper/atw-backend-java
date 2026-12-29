package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.wallet.domain.WalletSettingKey;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * "Schedule a change": {@code key} becomes {@code value} from {@code effectiveFrom}. The service checks the value, the
 * date and the reason and answers each problem with the screen's text (422), so any of them may arrive missing.
 *
 * @param value  rupees with at most 2 decimals, or a whole count, inside the key's limits
 * @param reason why; required, kept with the row
 */
public record WalletSettingChangeCommand(WalletSettingKey key, BigDecimal value, LocalDate effectiveFrom,
                                         String reason) {
}
