package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.payroll.application.lookup.ReleasedPayGuard;
import in.anytimework.atwbackend.payroll.application.lookup.WorkerEarningsLookup;
import in.anytimework.atwbackend.wallet.domain.WalletWithdrawalRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The wallet's side of payroll's {@link ReleasedPayGuard} (wallet v1, slice 3): what lowering a worker's RELEASED pay
 * does to their Available, worked out exactly as the wallet works the balance out (payroll's month rounding, with the
 * change in the months it changes, minus the withdrawals on their way and paid).
 *
 * <ul>
 *   <li>An admin's correction that lowers the balance and leaves it below zero is refused (422
 *       {@code CORRECTION_MAKES_BALANCE_NEGATIVE}), under the worker's wallet lock, so a withdrawal can't pass at the
 *       same moment: whichever commits first, the other sees it. One that raises the balance, or keeps it at zero or
 *       more, passes; so does any correction of a worker already below zero that doesn't lower them further.</li>
 *   <li>The preview shows the same answer without the lock and without refusing.</li>
 *   <li>After an automatic posting, each reported worker is checked under their lock, in the lock order, and listed
 *       when below zero ({@link NegativeBalanceService#refresh}).</li>
 * </ul>
 */
@Component
class WalletReleasedPayGuard implements ReleasedPayGuard {

    private static final Logger log = LoggerFactory.getLogger(WalletReleasedPayGuard.class);

    private final WorkerEarningsLookup earnings;
    private final WalletWithdrawalRepository withdrawals;
    private final NegativeBalanceService negativeBalances;

    WalletReleasedPayGuard(WorkerEarningsLookup earnings, WalletWithdrawalRepository withdrawals,
                           NegativeBalanceService negativeBalances) {
        this.earnings = earnings;
        this.withdrawals = withdrawals;
        this.negativeBalances = negativeBalances;
    }

    @Override
    @Transactional(readOnly = true)
    public BalanceImpact impactOf(UUID workerId, Map<YearMonth, BigDecimal> releasedNetChangeByMonth) {
        return impact(workerId, releasedNetChangeByMonth);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireNotBelowZero(UUID workerId, Map<YearMonth, BigDecimal> releasedNetChangeByMonth) {
        Objects.requireNonNull(workerId, "workerId");
        withdrawals.lockWorker(WithdrawalService.workerLockKey(workerId));
        BalanceImpact impact = impact(workerId, releasedNetChangeByMonth);
        if (impact != null && impact.blocked()) {
            log.info("Correction refused for worker {}: available {} would go to {}", workerId,
                    impact.availableNow().toPlainString(), impact.availableAfter().toPlainString());
            throw WalletException.correctionMakesBalanceNegative(impact.availableNow(), impact.change(),
                    impact.availableAfter());
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void mayHaveFallen(Map<UUID, String> sourceByWorker) {
        Objects.requireNonNull(sourceByWorker, "sourceByWorker");
        sourceByWorker.keySet().stream()
                .sorted(NegativeBalanceService.LOCK_ORDER)
                .forEach(workerId -> negativeBalances.refresh(workerId, sourceByWorker.get(workerId), false));
    }

    /** {@code null} when the change doesn't lower the balance; blocked when it lowers it and leaves it below zero. */
    private BalanceImpact impact(UUID workerId, Map<YearMonth, BigDecimal> releasedNetChangeByMonth) {
        Objects.requireNonNull(workerId, "workerId");
        Objects.requireNonNull(releasedNetChangeByMonth, "releasedNetChangeByMonth");
        WorkerEarningsLookup.ReleasedChange released = earnings.releasedWithChange(workerId,
                releasedNetChangeByMonth);
        BigDecimal outgoing = negativeBalances.outgoing(workerId);
        BigDecimal availableNow = WalletBalance.available(released.before(), outgoing);
        BigDecimal availableAfter = WalletBalance.available(released.after(), outgoing);
        if (availableAfter.compareTo(availableNow) >= 0) {
            return null;
        }
        BigDecimal change = availableAfter.subtract(availableNow);
        boolean blocked = availableAfter.signum() < 0;
        String message = blocked
                ? WalletException.correctionBlockedMessage(availableNow, change, availableAfter)
                : WalletException.correctionAllowedMessage(availableNow, change, availableAfter);
        return new BalanceImpact(availableNow, change, availableAfter, blocked, message);
    }
}
