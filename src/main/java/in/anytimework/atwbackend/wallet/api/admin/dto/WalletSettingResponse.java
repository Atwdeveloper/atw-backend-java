package in.anytimework.atwbackend.wallet.api.admin.dto;

import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.wallet.application.WalletSettingView;
import in.anytimework.atwbackend.wallet.domain.WalletSettingKey;
import in.anytimework.atwbackend.wallet.domain.WalletSettingStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Schema(description = "One dated value of a wallet setting: the value in force, a scheduled change, or (in the "
        + "history) an earlier or cancelled one.")
public record WalletSettingResponse(
        @Schema(description = "Use it to cancel a future change.") UUID id,
        @Schema(example = "MIN_WITHDRAWAL_AMOUNT") WalletSettingKey key,
        @Schema(example = "Minimum withdrawal") String label,
        @Schema(description = "RUPEES (2 decimals) or COUNT (a whole number).") WalletSettingKey.Unit unit,
        @Schema(description = "Rupees with 2 decimals, or a whole number for a count.", example = "100.00")
        BigDecimal value,
        @Schema(description = "How the screen prints it.", example = "₹100.00") String displayValue,
        LocalDate effectiveFrom,
        @Schema(description = "ACTIVE, or CANCELLED for a future change that was cancelled.")
        WalletSettingStatus status,
        String reason,
        @Schema(description = "Who scheduled it (\"System\" for the starting values).") ActorRef createdBy,
        Instant createdAt,
        @Schema(description = "Who cancelled it; absent unless `status` is CANCELLED.", nullable = true)
        ActorRef cancelledBy,
        @Schema(description = "When it was cancelled; absent unless `status` is CANCELLED.", nullable = true)
        Instant cancelledAt,
        @Schema(description = "true for the value in force on the date asked for: the list's `asOf`, or today for "
                + "the history and after a change.")
        boolean inForce,
        @Schema(description = "true for a live change whose date is after that date.") boolean upcoming,
        @Schema(description = "What the setting is used for, in plain words.") String usedFor,
        @Schema(description = "The values a change to this setting can take.") Limits limits) {

    @Schema(name = "WalletSettingLimits", description = "The values a change can take, both ends allowed.")
    public record Limits(@Schema(example = "0.01") BigDecimal min,
                         @Schema(example = "100000.00") BigDecimal max,
                         @Schema(description = "true: a whole number (a count). false: rupees with at most 2 "
                                 + "decimals.") boolean wholeNumber) {

        static Limits of(WalletSettingKey key) {
            return new Limits(key.min(), key.max(), key.wholeNumber());
        }
    }

    public static WalletSettingResponse from(WalletSettingView view) {
        WalletSettingKey key = view.key();
        return new WalletSettingResponse(view.id(), key, key.label(), key.unit(), view.value(),
                key.format(view.value()), view.effectiveFrom(), view.status(), view.reason(), view.createdBy(),
                view.createdAt(), view.cancelledBy(), view.cancelledAt(), view.inForce(), view.upcoming(),
                key.usedFor(), Limits.of(key));
    }
}
