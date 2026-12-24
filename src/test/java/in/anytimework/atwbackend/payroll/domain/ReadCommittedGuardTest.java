package in.anytimework.atwbackend.payroll.domain;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ReadCommittedGuard} refuses a transaction stricter than READ COMMITTED and lets the database default, READ
 * COMMITTED (and anything looser) through. The isolation level is set on Spring's transaction state directly, as a
 * transaction manager does when it begins a transaction with an explicit level.
 */
class ReadCommittedGuardTest {

    @AfterEach
    void forgetTheLevel() {
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(null);
    }

    @Test
    void theDatabaseDefault_andReadCommitted_pass() {
        assertThatCode(() -> ReadCommittedGuard.requireAtMostReadCommitted("A month release"))
                .as("no level set (the default, or no transaction)").doesNotThrowAnyException();

        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);
        assertThatCode(() -> ReadCommittedGuard.requireAtMostReadCommitted("A month release"))
                .doesNotThrowAnyException();

        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_UNCOMMITTED);
        assertThatCode(() -> ReadCommittedGuard.requireAtMostReadCommitted("A month release"))
                .doesNotThrowAnyException();
    }

    @Test
    void repeatableReadAndSerializable_areRefused() {
        for (int level : new int[]{Connection.TRANSACTION_REPEATABLE_READ, Connection.TRANSACTION_SERIALIZABLE}) {
            TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(level);

            assertThatThrownBy(() -> ReadCommittedGuard.requireAtMostReadCommitted("A month release"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("A month release must run in a READ COMMITTED transaction: an older snapshot can't "
                            + "see what committed while it waited for its lock.");
        }
    }
}
