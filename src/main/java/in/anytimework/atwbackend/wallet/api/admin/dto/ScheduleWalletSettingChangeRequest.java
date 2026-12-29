package in.anytimework.atwbackend.wallet.api.admin.dto;

import in.anytimework.atwbackend.wallet.application.WalletSettingChangeCommand;
import in.anytimework.atwbackend.wallet.domain.WalletSettingKey;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * "Schedule a change". A missing or wrong value, date or reason comes back as 422 with the screen's texts (e.g.
 * {@code Pick a future date.}), not as a 400, so the dialog can show each next to its field. Only a missing key and a
 * reason over 500 characters are 400 {@code VALIDATION_ERROR}; a value that isn't a JSON number is 400
 * {@code MALFORMED_REQUEST} (the body can't be read).
 */
@Schema(description = "A change to one wallet setting from a future date.")
public record ScheduleWalletSettingChangeRequest(
        @Schema(description = "The setting.", example = "MIN_WITHDRAWAL_AMOUNT")
        @NotNull WalletSettingKey key,
        @Schema(description = "The new value. MIN_WITHDRAWAL_AMOUNT: rupees 0.01 to 100000, at most 2 decimals. "
                + "FREE_WITHDRAWALS_PER_MONTH: a whole number 0 to 100. EXTRA_WITHDRAWAL_CHARGE: rupees 0 to 10000, "
                + "at most 2 decimals. It can't be the value already in force on `effectiveFrom`.", example = "100.00")
        BigDecimal value,
        @Schema(description = "From this date: tomorrow or later (India time). One change per setting and date.",
                example = "2027-02-01")
        LocalDate effectiveFrom,
        @Schema(description = "Why (required). Kept with the change for the history.",
                example = "Bank charges for small transfers")
        @Size(max = 500) String reason) {

    public WalletSettingChangeCommand toCommand() {
        return new WalletSettingChangeCommand(key, value, effectiveFrom, reason);
    }
}
