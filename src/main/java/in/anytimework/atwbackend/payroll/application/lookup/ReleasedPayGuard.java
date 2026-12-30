package in.anytimework.atwbackend.payroll.application.lookup;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * What lowering a worker's RELEASED pay does to the money they can still withdraw (wallet v1, slice 3). Released pay
 * is what the wallet pays out from, so taking some of it back after part of it was withdrawn can leave the worker
 * below zero.
 *
 * <p>A separated interface: payroll declares it and the wallet module implements it, because payroll may not depend
 * on the wallet (the wallet reads payroll, and Spring Modulith refuses a cycle). Same pattern as
 * {@link RunningVacancyLookup}. Payroll calls it in three places:</p>
 * <ul>
 *   <li>an admin's attendance correction, before it is posted: {@link #requireNotBelowZero} refuses it (422) when it
 *       would take the worker below zero;</li>
 *   <li>the correction preview: {@link #impactOf} says what the correction would do, without refusing anything;</li>
 *   <li>after an automatic posting or release that may have lowered Released pay (late-notice arrears, a Salary
 *       month-end adjustment, a month or exit release whose total is below zero, ...): {@link #mayHaveFallen} lets
 *       the wallet record the workers now below zero. These are never refused.</li>
 * </ul>
 *
 * <p>A change map holds the RELEASED net change of each payroll month, exact (6 decimals, either sign), before any
 * rounding: the wallet rounds each month the pay slip's way, the change included.</p>
 */
public interface ReleasedPayGuard {

    /**
     * What these RELEASED net changes would do to the worker's balance, or {@code null} when they can't lower it (no
     * month goes down). Read-only, no lock: the preview's answer can differ from the one at posting time.
     *
     * @param releasedNetChangeByMonth the change of each payroll month's RELEASED net; months that don't change are left
     *                                 out
     */
    BalanceImpact impactOf(UUID workerId, Map<YearMonth, BigDecimal> releasedNetChangeByMonth);

    /**
     * Refuses an admin's correction that would take the worker's balance below zero (or further below it). Takes the
     * worker's wallet lock first, so a withdrawal can't pass at the same moment; the lock is held until the caller's
     * transaction ends. Call it after every payroll lock (the wallet's lock comes last), inside the posting's
     * transaction and before anything is saved. Does nothing when no month goes down.
     *
     * @throws in.anytimework.atwbackend.shared.exception.ApplicationException 422
     *         {@code CORRECTION_MAKES_BALANCE_NEGATIVE} when it would
     */
    void requireNotBelowZero(UUID workerId, Map<YearMonth, BigDecimal> releasedNetChangeByMonth);

    /**
     * Tells the wallet these workers' RELEASED pay may have just gone down by an automatic posting or release, which is
     * never refused. Call it as the posting's last step, after its writes, inside its transaction: the wallet takes
     * each worker's wallet lock (in a fixed order), reads the balance with the posting in it, and records the workers
     * now below zero. Nothing happens for an empty collection.
     *
     * @param sourceByWorker what posted, for each worker: a credit type name (for example {@code CORRECTION} or
     *                       {@code MONTH_END_ADJUSTMENT}), {@code MONTH_RELEASE} or {@code EXIT_RELEASE}
     */
    void mayHaveFallen(Map<UUID, String> sourceByWorker);

    /**
     * The worker's balance before and after a change that lowers their Released pay.
     *
     * @param availableNow   what the worker can withdraw now (it may already be below zero)
     * @param change         {@code availableAfter − availableNow}: below zero
     * @param availableAfter what the worker could withdraw once the change is posted
     * @param blocked        whether an admin's correction making this change is refused: it lowers the balance and
     *                       leaves it below zero
     * @param message        what the screen shows, in words
     */
    record BalanceImpact(BigDecimal availableNow, BigDecimal change, BigDecimal availableAfter, boolean blocked,
                         String message) {

        /** Every amount is required and kept at 2 decimals. */
        public BalanceImpact {
            availableNow = Objects.requireNonNull(availableNow, "availableNow").setScale(2, RoundingMode.UNNECESSARY);
            change = Objects.requireNonNull(change, "change").setScale(2, RoundingMode.UNNECESSARY);
            availableAfter = Objects.requireNonNull(availableAfter, "availableAfter")
                    .setScale(2, RoundingMode.UNNECESSARY);
            Objects.requireNonNull(message, "message");
        }
    }
}
