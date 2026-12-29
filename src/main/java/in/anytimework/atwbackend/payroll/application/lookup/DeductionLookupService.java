package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * The worker deductions one credit takes (governing spec Sec 5.6; reworked by the deduction fix, plan §18 AX). A
 * deduction belongs to one vacancy assignment and is read only when that assignment is credited.
 *
 * <p><strong>Exactly ONE Spring bean implements this interface</strong> ({@code DeductionLookupServiceImpl}, backed
 * by the real repositories): no placeholder bean, a lesson from an earlier phase.</p>
 */
public interface DeductionLookupService {

    /**
     * The deductions a credit of {@code vacancyApplicationId} dated {@code creditDate} may take, oldest first, each
     * row locked until the caller's transaction ends (so a stop or a decision waits for the credit):
     * <ul>
     *   <li>only {@code NOT_REQUIRED} or {@code APPROVED} ones (an unapproved deduction never reduces pay), not
     *       stopped, with {@code deductFrom} on or before {@code creditDate};</li>
     *   <li>a recurring one whose {@code deductUntil} is empty or on or after {@code creditDate}, with its per-day
     *       amount;</li>
     *   <li>a one-time one not fully recovered, with what it still owes as its amount: the amount less its lines on
     *       credits that aren't FORFEITED (carry forward).</li>
     * </ul>
     * Whether a recurring one was already charged on the date is the caller's check. Empty, never throws, when there
     * is nothing due.
     *
     * @param workerId the credited worker: a second guard, the assignment already names one worker
     */
    List<DeductionAmount> dueFor(UUID vacancyApplicationId, UUID workerId, LocalDate creditDate);

    /**
     * Marks a one-time deduction fully recovered, once the credit being made takes the last of what it owed. The caller
     * holds its row lock ({@link #dueFor}) and runs in the credit's transaction: if the credit fails, the mark rolls
     * back with it.
     */
    void markFullyRecovered(UUID deductionId);

    /**
     * After an unpaid trial's HELD credits are forfeited: the one-time deductions they took part of are owed again
     * (a forfeited credit is never paid), so "fully recovered" is cleared on them. Recurring charges on a forfeited day
     * are simply not recovered.
     *
     * @return how many deductions were reopened
     */
    int reopenAfterForfeit(Collection<UUID> forfeitedCreditIds);
}
