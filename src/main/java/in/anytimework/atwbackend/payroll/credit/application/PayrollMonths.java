package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository.MonthCloseStatus;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.payroll.domain.ReadCommittedGuard;
import org.springframework.stereotype.Component;

import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Picks the month a credit is paid in, its payroll month (plan §18 AJ-17, AL-9): the work month, unless the company
 * has already fully closed it; then the first later month that isn't fully closed. A month without a close row is
 * open. A month whose earnings are closed (released: an admin's "Release last month", or the nightly job on billing
 * day, plan §18 AJ-20) still takes credits until its full close; a Salary credit made in it starts RELEASED instead of
 * PENDING, so no Pending pay is ever left in a month that was already released (plan §18 AR-3).
 *
 * <p><b>Locking.</b> Each month looked at is locked in shared mode before its state is read
 * ({@link PayrollMonthCloseRepository#lockMonthForCredit}), oldest first, and stays locked until the transaction
 * ends. A month's release and its full close take the same lock exclusively, so a credit and a close of its month
 * never overlap: a credit that had to wait for a release reads the state the release committed (and starts RELEASED),
 * and a release that had to wait for the credits already being written releases them with the rest (its UPDATE runs
 * once they have committed). The state is read as plain values, never a possibly stale entity. {@link #lockShared}
 * takes the same shared locks for months a change has already found (the exit release).</p>
 *
 * <p><b>Transaction.</b> Must run in a READ COMMITTED transaction (the database default): a REPEATABLE READ or
 * SERIALIZABLE snapshot taken before the wait could not see a release or close that committed meanwhile, and would
 * leave a credit Pending in a released month, or pay it into a fully closed one. Such a call is refused
 * ({@link ReadCommittedGuard}).</p>
 *
 * <p>Normally two statements (one lock, one read on {@code uq_payroll_month_close_company_period}); each fully closed
 * month skipped adds two more. Only a month that has ended can be closed, so the walk stops at the current month at
 * the latest. Runs inside the caller's transaction.</p>
 */
@Component
class PayrollMonths {

    private final PayrollMonthCloseRepository monthCloses;

    PayrollMonths(PayrollMonthCloseRepository monthCloses) {
        this.monthCloses = monthCloses;
    }

    /**
     * The payroll month for a credit of a day worked in {@code workMonth}, with every month looked at locked for the
     * credit until the transaction ends.
     *
     * @throws IllegalStateException when called inside a REPEATABLE READ or SERIALIZABLE transaction
     */
    OpenMonth lockOpenMonth(UUID companyId, YearMonth workMonth) {
        ReadCommittedGuard.requireAtMostReadCommitted("Picking a credit's payroll month");
        YearMonth month = workMonth;
        while (true) {
            monthCloses.lockMonthForCredit(companyId, month);
            Optional<MonthCloseStatus> close = monthCloses.findStatusByCompanyIdAndPeriodMonth(companyId,
                    month.atDay(1));
            PayrollMonthCloseState state = close.map(MonthCloseStatus::getState).orElse(PayrollMonthCloseState.OPEN);
            if (state != PayrollMonthCloseState.FULLY_CLOSED) {
                return new OpenMonth(month, state == PayrollMonthCloseState.EARNINGS_CLOSED);
            }
            month = month.plusMonths(1);
        }
    }

    /**
     * Locks the company's months in shared mode, in the order given, until the transaction ends: for a change to the
     * credits already paid in them that moves none to another month (the exit release releases an assignment's
     * Pending credits where they are). It holds off a release or a full close of those months while the change runs,
     * exactly as a credit being written does. Oldest first, like {@link #lockOpenMonth}, so two transactions never wait
     * for each other in a circle; a wrong order is refused before any lock is taken.
     *
     * @param ascending the months, each later than the one before it
     * @throws IllegalArgumentException when the months aren't in ascending order, or one is given twice
     * @throws IllegalStateException    when called inside a REPEATABLE READ or SERIALIZABLE transaction
     */
    void lockShared(UUID companyId, List<YearMonth> ascending) {
        ReadCommittedGuard.requireAtMostReadCommitted("Locking a company's payroll months");
        for (int i = 1; i < ascending.size(); i++) {
            if (!ascending.get(i).isAfter(ascending.get(i - 1))) {
                throw new IllegalArgumentException("The payroll months must be locked oldest first, each once: "
                        + ascending);
            }
        }
        for (YearMonth month : ascending) {
            monthCloses.lockMonthForCredit(companyId, month);
        }
    }

    /**
     * A month a credit can be paid in.
     *
     * @param month          the payroll month
     * @param earningsClosed whether the month's earnings are closed (it was released, not fully closed yet): a Salary
     *                       credit made in it now starts RELEASED with its month; {@code false} while the month is open
     */
    record OpenMonth(YearMonth month, boolean earningsClosed) {
    }
}
