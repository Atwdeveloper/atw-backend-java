package in.anytimework.atwbackend.wallet.application.lookup;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A withdrawal got a new status (wallet v1, build spec D18): it was requested, taken to the bank, paid, failed,
 * returned, rejected or cancelled. Published by the withdrawal service in the transaction that saved the change, after
 * the row is written, once for every status change including the first REQUESTED. Nothing listens in v1; SMS and the
 * worker app will.
 *
 * <p><b>Stored contract.</b> Spring Modulith's event publication registry saves this class's fully-qualified name and
 * its fields once a listener exists: never rename, move or reshape it without migrating the stored rows. The
 * withdrawal id with the status keeps each serialized event unique.</p>
 *
 * @param withdrawalId    the {@code wallet_withdrawal} row
 * @param referenceNumber the withdrawal's reference, for example WDR0000012
 * @param status          the new status: a {@code WithdrawalStatus} name, for example PAID
 * @param amount          what left Available, the charge included (2 decimals)
 * @param chargeAmount    the charge inside {@code amount}; 0.00 when the withdrawal was free
 * @param bankAmount      what the bank receives: {@code amount} less {@code chargeAmount}
 * @param at              when the status changed (the application clock)
 */
public record WithdrawalStatusChangedEvent(UUID withdrawalId, UUID workerId, String referenceNumber, String status,
                                           BigDecimal amount, BigDecimal chargeAmount, BigDecimal bankAmount,
                                           Instant at) {

    public WithdrawalStatusChangedEvent {
        Objects.requireNonNull(withdrawalId, "withdrawalId");
        Objects.requireNonNull(workerId, "workerId");
        Objects.requireNonNull(referenceNumber, "referenceNumber");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(chargeAmount, "chargeAmount");
        Objects.requireNonNull(bankAmount, "bankAmount");
        Objects.requireNonNull(at, "at");
    }
}
