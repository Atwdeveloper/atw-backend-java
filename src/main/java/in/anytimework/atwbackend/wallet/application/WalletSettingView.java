package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.wallet.domain.WalletSettingKey;
import in.anytimework.atwbackend.wallet.domain.WalletSettingStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One dated value of a wallet setting, as the settings screen and the history show it.
 *
 * @param value       rupees with 2 decimals, or a whole count with none
 * @param createdBy   who scheduled it ("System" for the starting values)
 * @param cancelledBy who cancelled it; {@code null} unless {@code status} is CANCELLED
 * @param cancelledAt when it was cancelled; {@code null} unless {@code status} is CANCELLED
 * @param inForce     {@code true} for the value in force on the date asked for (today for the history and after a
 *                    change)
 * @param upcoming    {@code true} for a live value whose date is after that date
 */
public record WalletSettingView(UUID id, WalletSettingKey key, BigDecimal value, LocalDate effectiveFrom,
                                WalletSettingStatus status, String reason, ActorRef createdBy, Instant createdAt,
                                ActorRef cancelledBy, Instant cancelledAt, boolean inForce, boolean upcoming) {
}
