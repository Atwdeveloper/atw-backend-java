package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository.MonthCloseStatus;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.time.YearMonth;
import java.util.Optional;
import java.util.UUID;

/**
 * Picks the month a credit is paid in, its payroll month (plan §18 AJ-17, AL-9): the work month, unless the company
 * has already fully closed it; then the first later month that isn't fully closed. A month without a close row is
 * open. A month whose earnings are closed (between the 1st and the billing day) still takes credits: they start
 * EARNINGS_CLOSED with its close.
 *
 * <p><b>Locking.</b> Each month looked at is locked in shared mode before its state is read
 * ({@link PayrollMonthCloseRepository#lockMonthForCredit}), oldest first, and stays locked until the transaction
 * ends. A month close takes the same lock exclusively, so a credit and the close of its month never overlap: a credit
 * that had to wait for a close reads the state the close committed, and a close that had to wait for the credits
 * already being written then moves them too. The state is read as plain values, never a possibly stale entity.</p>
 *
 * <p><b>Transaction.</b> Must run in a READ COMMITTED transaction (the database default): a REPEATABLE READ or
 * SERIALIZABLE snapshot taken before the wait could not see a close that committed meanwhile, and would pay the credit
 * into a closed month. Such a call is refused.</p>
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
        Integer isolation = TransactionSynchronizationManager.getCurrentTransactionIsolationLevel();
        if (isolation != null && isolation > Connection.TRANSACTION_READ_COMMITTED) {
            throw new IllegalStateException("The payroll month must be picked in a READ COMMITTED transaction: an older"
                    + " snapshot can't see a month close that committed while the credit waited for it.");
        }
        YearMonth month = workMonth;
        while (true) {
            monthCloses.lockMonthForCredit(companyId, month);
            Optional<MonthCloseStatus> close = monthCloses.findStatusByCompanyIdAndPeriodMonth(companyId,
                    month.atDay(1));
            PayrollMonthCloseState state = close.map(MonthCloseStatus::getState).orElse(PayrollMonthCloseState.OPEN);
            if (state != PayrollMonthCloseState.FULLY_CLOSED) {
                return new OpenMonth(month,
                        state == PayrollMonthCloseState.EARNINGS_CLOSED ? close.get().getId() : null);
            }
            month = month.plusMonths(1);
        }
    }

    /**
     * A month a credit can be paid in.
     *
     * @param month           the payroll month
     * @param earningsCloseId the month's close when its earnings are closed (a credit made now starts EARNINGS_CLOSED
     *                        with it); {@code null} while the month is open
     */
    record OpenMonth(YearMonth month, UUID earningsCloseId) {
    }
}
