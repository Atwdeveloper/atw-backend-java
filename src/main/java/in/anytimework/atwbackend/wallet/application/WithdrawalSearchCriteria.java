package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * The finance queue's filters (build spec D20); each is optional.
 *
 * @param statuses      only these statuses; {@code null} or empty for all
 * @param workerId      only this worker's withdrawals
 * @param requestedFrom withdrawals asked for on or after this India date
 * @param requestedTo   withdrawals asked for on or before this India date; not before {@code requestedFrom}
 */
public record WithdrawalSearchCriteria(Set<WithdrawalStatus> statuses, UUID workerId, LocalDate requestedFrom,
                                       LocalDate requestedTo) {
}
