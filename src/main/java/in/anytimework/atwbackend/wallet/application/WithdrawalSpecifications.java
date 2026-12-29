package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.wallet.domain.WalletWithdrawal;
import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;

/** The withdrawal list's filters, combined by {@code WithdrawalService} with {@code Specification::and}. */
final class WithdrawalSpecifications {

    private WithdrawalSpecifications() {
    }

    /** Every withdrawal: used when no filter is set. */
    static Specification<WalletWithdrawal> all() {
        return (root, query, cb) -> cb.conjunction();
    }

    static Specification<WalletWithdrawal> hasStatusIn(Collection<WithdrawalStatus> statuses) {
        return (root, query, cb) -> root.get("status").in(statuses);
    }

    static Specification<WalletWithdrawal> hasWorkerId(UUID workerId) {
        return (root, query, cb) -> cb.equal(root.get("workerId"), workerId);
    }

    /** Asked for at or after {@code from}. */
    static Specification<WalletWithdrawal> requestedAtOrAfter(Instant from) {
        return (root, query, cb) -> cb.greaterThanOrEqualTo(root.get("requestedAt"), from);
    }

    /** Asked for before {@code until} (left out), so a whole India day is covered without an end-of-day guess. */
    static Specification<WalletWithdrawal> requestedBefore(Instant until) {
        return (root, query, cb) -> cb.lessThan(root.get("requestedAt"), until);
    }
}
