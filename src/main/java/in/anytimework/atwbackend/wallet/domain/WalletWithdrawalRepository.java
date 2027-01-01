package in.anytimework.atwbackend.wallet.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** The workers' withdrawals ({@code wallet_withdrawal}, V99; wallet v1). */
public interface WalletWithdrawalRepository extends JpaRepository<WalletWithdrawal, UUID>,
        JpaSpecificationExecutor<WalletWithdrawal> {

    /**
     * One withdrawal, locked for update until the transaction ends: every status action reads it through this, so two
     * admins acting on it at the same moment go one after the other, and the second one sees the first one's change.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from WalletWithdrawal w where w.id = :id")
    Optional<WalletWithdrawal> findByIdForUpdate(@Param("id") UUID id);

    /**
     * The worker's wallet lock ({@code pg_advisory_xact_lock}, build spec D6), held until the transaction ends and
     * released by itself at commit or rollback; call it only inside a transaction. A request takes it before it reads
     * anything, so two requests for one worker run one after the other: the second one sees the first one's
     * withdrawal. The key comes from {@code WithdrawalService.workerLockKey}. While holding it, never take a payroll
     * or attendance lock: the wallet's lock comes last in the global lock order.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(:key)", nativeQuery = true)
    void lockWorker(@Param("key") long key);

    /** The next value of {@code wallet_withdrawal_reference_seq}, for {@link WalletWithdrawal#referenceNumberOf}. */
    @Query(value = "SELECT nextval('wallet_withdrawal_reference_seq')", nativeQuery = true)
    long nextReferenceNumber();

    /**
     * The worker's withdrawal in one of {@code statuses}, if any. With the open statuses there is at most one
     * ({@code uq_wallet_withdrawal_open_per_worker}).
     */
    Optional<WalletWithdrawal> findFirstByWorkerIdAndStatusIn(UUID workerId, Collection<WithdrawalStatus> statuses);

    /** The reference number of the withdrawal that already records this UTR, if any ({@code uq_wallet_withdrawal_utr}). */
    @Query("select w.referenceNumber from WalletWithdrawal w where w.utr = :utr")
    Optional<String> findReferenceNumberByUtr(@Param("utr") String utr);

    /**
     * The statuses still on their way (REQUESTED, PROCESSING), as a native SQL list: the same set as
     * {@link WithdrawalStatus#isOpen}. {@code WalletWithdrawalRepositoryTest} keeps the two in step.
     */
    String ON_THE_WAY_STATUSES_SQL = "'REQUESTED', 'PROCESSING'";

    /** The paid-out status (PAID) as a native SQL list: outgoing but no longer on its way. */
    String WITHDRAWN_STATUSES_SQL = "'PAID'";

    /**
     * The outgoing statuses (REQUESTED, PROCESSING, PAID) as a native SQL list: the withdrawals whose amount is out of
     * Available, the same set as {@link WithdrawalStatus#countsAgainstBalance}. Every wallet sum uses this one list
     * (plan §18 BC-9), so the balance can't be worked out two ways. {@code WalletWithdrawalRepositoryTest} keeps it in
     * step with the enum.
     */
    String OUTGOING_STATUSES_SQL = ON_THE_WAY_STATUSES_SQL + ", " + WITHDRAWN_STATUSES_SQL;

    /**
     * The worker's withdrawal sums in one statement (build spec D3, D15), so a request racing this read is seen
     * entirely or not at all. Always one row, zeros for a worker with no withdrawal. Uses
     * {@code idx_wallet_withdrawal_worker_requested}.
     *
     * @param monthStart the India month's first moment (included)
     * @param monthEnd   the next month's first moment (left out)
     */
    @Query(value = "SELECT COALESCE(SUM(amount) FILTER (WHERE status IN (" + ON_THE_WAY_STATUSES_SQL + ")), 0)"
            + " AS onTheWay,"
            + " COALESCE(SUM(amount) FILTER (WHERE status IN (" + WITHDRAWN_STATUSES_SQL + ")), 0) AS withdrawn,"
            + " COUNT(*) FILTER (WHERE status IN (" + OUTGOING_STATUSES_SQL + ")"
            + " AND requested_at >= :monthStart AND requested_at < :monthEnd) AS countedThisMonth"
            + " FROM wallet_withdrawal WHERE worker_id = :workerId",
            nativeQuery = true)
    WorkerWithdrawalSums sumForWorker(@Param("workerId") UUID workerId, @Param("monthStart") Instant monthStart,
                                      @Param("monthEnd") Instant monthEnd);

    /**
     * What has left (or is leaving) each of these workers' Available: the amounts of their REQUESTED, PROCESSING and
     * PAID withdrawals (wallet slice 3). No row for a worker without such a withdrawal. Uses
     * {@code idx_wallet_withdrawal_worker_requested}; the caller passes at most 1,000 ids.
     */
    @Query(value = "SELECT worker_id AS workerId, SUM(amount) AS outgoing FROM wallet_withdrawal"
            + " WHERE worker_id IN (:workerIds) AND status IN (" + OUTGOING_STATUSES_SQL + ")"
            + " GROUP BY worker_id",
            nativeQuery = true)
    List<WorkerOutgoing> sumOutgoingByWorker(@Param("workerIds") Collection<UUID> workerIds);

    /** One row of {@link #sumOutgoingByWorker}. Spring Data fills it from the column aliases. */
    interface WorkerOutgoing {

        UUID getWorkerId();

        BigDecimal getOutgoing();
    }

    /** One row of {@link #sumForWorker}. Spring Data fills it from the query's column aliases. */
    interface WorkerWithdrawalSums {

        /** The amounts of the REQUESTED and PROCESSING withdrawals (On the way). */
        BigDecimal getOnTheWay();

        /** The amounts of the PAID withdrawals. RETURNED ones are not in it: their money came back. */
        BigDecimal getWithdrawn();

        /** The REQUESTED, PROCESSING and PAID withdrawals asked for in the month (the free-withdrawal count). */
        Long getCountedThisMonth();
    }
}
