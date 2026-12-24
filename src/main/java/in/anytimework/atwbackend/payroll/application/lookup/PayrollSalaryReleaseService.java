package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.LocalDate;

/**
 * The automatic Salary release on billing day (plan §18 AJ-20, AR-8): attendance's nightly job calls it once a night
 * as its "Salary release" step. Each company-month that is due is released exactly as an admin's "Release last month"
 * does it (its earnings are closed and its Pending Salary pay becomes Released), with the System as the one who
 * released it. It never fully closes a month: that stays an admin action.
 *
 * <p><b>What is due.</b> The months up to {@code releasedThrough}: the previous month once today's day of the month is
 * on or after the Billing day in force today, otherwise the month before that. With Billing day 5, the night of 4 Jan
 * releases up to November and the night of 5 Jan up to December. Due are every company-month up to
 * {@code releasedThrough} that still holds a Pending credit (a late or failed month is caught up), and every company
 * with credits in {@code releasedThrough} whose month isn't released yet (a Daily-only company gets its earnings closed
 * too, with no money moving).</p>
 *
 * <p><b>Transactions.</b> Call it outside any transaction: each company-month is released in its own READ COMMITTED
 * transaction, so a failure (logged and counted) never undoes the others, and the next night tries it again. Safe to
 * run again or at the same time as an admin's release: a month is never released twice.</p>
 */
public interface PayrollSalaryReleaseService {

    /**
     * Releases every company-month that is due on {@code today} (see the class Javadoc).
     *
     * @param today the night's date by the application clock (IST)
     * @return what the run did; {@link SalaryReleaseRun#skippedRun()} when no Billing day is in force today (logged
     *         at WARN: admins can still release by hand)
     * @throws IllegalStateException when called inside a transaction
     */
    SalaryReleaseRun releaseDue(LocalDate today);
}
