package in.anytimework.atwbackend.wallet.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The workers below zero ({@code wallet_negative_balance}, V100; wallet v1, slice 3). Every write is native and is
 * made while holding the worker's wallet lock ({@link WalletWithdrawalRepository#lockWorker}). The writes never clear
 * the persistence context: payroll calls them from inside its postings.
 */
public interface NegativeBalanceRepository extends JpaRepository<NegativeBalance, UUID> {

    /**
     * Records the worker as below zero: inserts the row, or updates its balance (and its source, unless
     * {@code keepSource}). {@code updated_at} moves only when the balance or the source changes; {@code first_seen_at}
     * never does.
     *
     * @param balance    the Available just read: below zero
     * @param source     what reported the worker
     * @param keepSource keep the source of a row already there (a re-check, not a new report)
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO wallet_negative_balance (worker_id, first_seen_at, last_balance, last_source, updated_at)
            VALUES (:workerId, :now, :balance, :source, :now)
            ON CONFLICT (worker_id) DO UPDATE SET
                last_balance = EXCLUDED.last_balance,
                last_source = CASE WHEN CAST(:keepSource AS boolean) THEN wallet_negative_balance.last_source
                                   ELSE EXCLUDED.last_source END,
                updated_at = CASE WHEN wallet_negative_balance.last_balance = EXCLUDED.last_balance
                                       AND (CAST(:keepSource AS boolean)
                                            OR wallet_negative_balance.last_source = EXCLUDED.last_source)
                                  THEN wallet_negative_balance.updated_at
                                  ELSE EXCLUDED.updated_at END
            """, nativeQuery = true)
    int record(@Param("workerId") UUID workerId, @Param("balance") BigDecimal balance, @Param("source") String source,
               @Param("keepSource") boolean keepSource, @Param("now") Instant now);

    /** Takes the worker off the list (their balance is back to zero or more). */
    @Modifying(flushAutomatically = true)
    @Query(value = "DELETE FROM wallet_negative_balance WHERE worker_id = :workerId", nativeQuery = true)
    int clear(@Param("workerId") UUID workerId);

    /** Whether the worker is on the list. Native, so it reads what the native writes above just did. */
    @Query(value = "SELECT EXISTS (SELECT 1 FROM wallet_negative_balance WHERE worker_id = :workerId)",
            nativeQuery = true)
    boolean isListed(@Param("workerId") UUID workerId);

    /** Every listed worker with the balance last recorded, for the list's re-check. */
    @Query(value = "SELECT worker_id AS workerId, last_balance AS lastBalance FROM wallet_negative_balance",
            nativeQuery = true)
    List<ListedWorker> findAllListed();

    /** One row of {@link #findAllListed}. Spring Data fills it from the column aliases. */
    interface ListedWorker {

        UUID getWorkerId();

        BigDecimal getLastBalance();
    }
}
