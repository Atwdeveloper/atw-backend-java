package in.anytimework.atwbackend.payroll.domain;

import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;

/**
 * Refuses to run a lock-then-read payroll step in a transaction stricter than READ COMMITTED (plan §18 AJ-17, AR-4).
 *
 * <p>The credit writer, a month's release and an exit release each wait for a lock and then read or update what other
 * transactions committed while they waited (a month's state, the Pending credits). Under REPEATABLE READ or
 * SERIALIZABLE the statements would use a snapshot taken before the wait and miss those commits, so a credit could stay
 * Pending in a released month. PostgreSQL's default, READ COMMITTED, takes a fresh snapshot for every statement.</p>
 */
public final class ReadCommittedGuard {

    private ReadCommittedGuard() {
    }

    /**
     * Throws when the current transaction was started with an isolation level above READ COMMITTED. The database
     * default (no level set) and READ COMMITTED pass, as does a call outside any transaction.
     *
     * @param what the step, for the message (e.g. "A month release")
     * @throws IllegalStateException when the current transaction is REPEATABLE READ or SERIALIZABLE
     */
    public static void requireAtMostReadCommitted(String what) {
        Integer level = TransactionSynchronizationManager.getCurrentTransactionIsolationLevel();
        if (level != null && level > Connection.TRANSACTION_READ_COMMITTED) {
            throw new IllegalStateException(what + " must run in a READ COMMITTED transaction: an older snapshot can't "
                    + "see what committed while it waited for its lock.");
        }
    }
}
