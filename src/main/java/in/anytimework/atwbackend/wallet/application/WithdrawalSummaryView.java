package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One withdrawal in a list (the worker's withdrawals and the finance queue). It shows only the last 4 characters of
 * the account number; {@link WithdrawalView} has the rest. Names are read once per page.
 *
 * @param workerName       the worker's full name; "Deleted worker" for a deleted worker (still payable)
 * @param workerCode       the worker's code; {@code null} for a deleted worker
 * @param amount           what left Available, the charge included
 * @param chargeAmount     the charge inside {@code amount}; 0.00 for a free withdrawal
 * @param bankAmount       what the bank sends: {@code amount − chargeAmount}
 * @param requestedBy      the admin who asked for it; {@code null} if none is recorded
 * @param bankAccountLast4 the last 4 characters of the account number it is paid to
 * @param utr              the bank's reference; {@code null} until it is paid
 * @param paidAt           when it was marked paid; {@code null} until then
 * @param closedAt         when it failed, was returned, rejected or cancelled; {@code null} otherwise
 * @param version          send it back with the next action on this withdrawal
 */
public record WithdrawalSummaryView(UUID id, String referenceNumber, UUID workerId, String workerName,
                                    String workerCode, BigDecimal amount, BigDecimal chargeAmount,
                                    BigDecimal bankAmount, WithdrawalStatus status, Instant requestedAt,
                                    ActorRef requestedBy, String bankAccountLast4, String utr, Instant paidAt,
                                    Instant closedAt, long version) {
}
