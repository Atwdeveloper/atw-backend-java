package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.payroll.application.lookup.WorkerEarningsLookup;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.persistence.PageValidation;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.wallet.domain.NegativeBalance;
import in.anytimework.atwbackend.wallet.domain.NegativeBalanceRepository;
import in.anytimework.atwbackend.wallet.domain.WalletWithdrawalRepository;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The workers below zero (wallet v1, slice 3; {@code wallet_negative_balance}). A worker's Available can go below zero
 * only when payroll lowers pay already released after part of it was withdrawn; an admin's correction doing that is
 * refused ({@link WalletReleasedPayGuard}), automatic postings are not, and those workers are listed here.
 *
 * <p><b>Always right on read.</b> A row is only a pointer: every change to it ({@link #refresh}) takes the worker's
 * wallet lock, reads the balance live and then inserts, updates or deletes the row, so it can't be left out of date by
 * a withdrawal or a posting at the same moment. Payroll reports workers after its postings; opening the worker's wallet
 * ({@link #syncAfterRead}) and reading the list ({@link #list}) check the rows again, so a worker whose balance is back
 * to zero or more drops off by itself.</p>
 *
 * <p><b>Scale.</b> The list re-check reads every listed worker's balance in two queries per 1,000 workers and locks only
 * the rows that change. The list holds only workers below zero, which should stay few; no other read covers every
 * worker.</p>
 */
@Service
public class NegativeBalanceService {

    private static final Logger log = LoggerFactory.getLogger(NegativeBalanceService.class);

    /** The source of a row found when a wallet was read, not reported by payroll. */
    static final String WALLET_CHECK = "WALLET_CHECK";
    /** The list's sort fields: how long the worker has been below zero, and when the row last changed. */
    static final Set<String> ALLOWED_SORT = Set.of("firstSeenAt", "updatedAt");
    /** The most worker ids one IN list carries. */
    static final int IN_LIST_CHUNK = 1000;
    /** The wallet lock order: ascending lock key, so two transactions locking several workers never deadlock. */
    static final Comparator<UUID> LOCK_ORDER = Comparator.comparingLong(WithdrawalService::workerLockKey)
            .thenComparing(Comparator.naturalOrder());

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);

    private final NegativeBalanceRepository rows;
    private final WalletWithdrawalRepository withdrawals;
    private final WorkerEarningsLookup earnings;
    private final WorkerLookupService workers;
    private final Clock clock;

    public NegativeBalanceService(NegativeBalanceRepository rows, WalletWithdrawalRepository withdrawals,
                                  WorkerEarningsLookup earnings, WorkerLookupService workers, Clock clock) {
        this.rows = rows;
        this.withdrawals = withdrawals;
        this.earnings = earnings;
        this.workers = workers;
        this.clock = clock;
    }

    /**
     * Takes the worker's wallet lock, reads their Available live and lists them (below zero) or takes them off (zero or
     * more). The lock is held until the caller's transaction ends.
     *
     * @param source     what reports the worker (kept on the row)
     * @param keepSource keep the source of a row already there (a re-check rather than a new report)
     * @return the Available read
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal refresh(UUID workerId, String source, boolean keepSource) {
        Objects.requireNonNull(workerId, "workerId");
        Objects.requireNonNull(source, "source");
        withdrawals.lockWorker(WithdrawalService.workerLockKey(workerId));
        BigDecimal available = available(workerId);
        if (available.signum() < 0) {
            rows.record(workerId, available, source, keepSource, clock.instant());
            log.info("Worker {} is below zero in the wallet: available {} ({})", workerId, available.toPlainString(),
                    source);
        } else if (rows.clear(workerId) > 0) {
            log.info("Worker {} is no longer below zero in the wallet: available {}", workerId,
                    available.toPlainString());
        }
        return available;
    }

    /**
     * After the worker's wallet was read: puts the list right when it disagrees with {@code available} (a row for a
     * worker at zero or more, or none for one below zero). Usually just one cheap read.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void syncAfterRead(UUID workerId, BigDecimal available) {
        if ((available.signum() < 0) != rows.isListed(workerId)) {
            refresh(workerId, WALLET_CHECK, true);
        }
    }

    /**
     * One page of the workers below zero, every listed worker checked again first (see the class Javadoc), so the
     * amounts are current and a worker back at zero or more is gone. Longest below zero first by default.
     *
     * @throws in.anytimework.atwbackend.shared.exception.ValidationException for a sort field other than
     *                                                                         {@link #ALLOWED_SORT}, or a page too far
     *                                                                         in (400)
     */
    @Transactional
    public PageResponse<NegativeBalanceView> list(Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        PageValidation.assertOffsetFits(pageable);
        recheckAll();
        Page<NegativeBalance> page = rows.findAll(withTieBreaker(pageable));
        Map<UUID, WorkerSummary> names = workers.getAll(page.getContent().stream()
                .map(NegativeBalance::getWorkerId).toList());
        return PageResponse.from(page.map(row -> NegativeBalanceView.of(row, names.get(row.getWorkerId()))));
    }

    /** What has left or is leaving the worker's Available: their REQUESTED, PROCESSING and PAID withdrawals. */
    BigDecimal outgoing(UUID workerId) {
        return outgoing(List.of(workerId)).getOrDefault(workerId, ZERO);
    }

    private BigDecimal available(UUID workerId) {
        return WalletBalance.available(earnings.totals(workerId).released(), outgoing(workerId));
    }

    /** Each listed worker's balance in batches; then, in the lock order, every row whose balance moved is refreshed. */
    private void recheckAll() {
        List<NegativeBalanceRepository.ListedWorker> listed = rows.findAllListed();
        if (listed.isEmpty()) {
            return;
        }
        List<UUID> ids = listed.stream().map(NegativeBalanceRepository.ListedWorker::getWorkerId).toList();
        Map<UUID, BigDecimal> released = earnings.released(ids);
        Map<UUID, BigDecimal> outgoing = outgoing(ids);
        listed.stream()
                .filter(row -> {
                    BigDecimal available = WalletBalance.available(released.getOrDefault(row.getWorkerId(), ZERO),
                            outgoing.getOrDefault(row.getWorkerId(), ZERO));
                    return available.compareTo(row.getLastBalance()) != 0;
                })
                .map(NegativeBalanceRepository.ListedWorker::getWorkerId)
                .sorted(LOCK_ORDER)
                .forEach(workerId -> refresh(workerId, WALLET_CHECK, true));
    }

    private Map<UUID, BigDecimal> outgoing(Collection<UUID> workerIds) {
        List<UUID> ids = workerIds.stream().distinct().toList();
        Map<UUID, BigDecimal> result = new HashMap<>();
        for (int from = 0; from < ids.size(); from += IN_LIST_CHUNK) {
            List<UUID> chunk = ids.subList(from, Math.min(from + IN_LIST_CHUNK, ids.size()));
            for (WalletWithdrawalRepository.WorkerOutgoing row : withdrawals.sumOutgoingByWorker(chunk)) {
                result.put(row.getWorkerId(), row.getOutgoing().setScale(2, RoundingMode.UNNECESSARY));
            }
        }
        return result;
    }

    /** The asked order, then the worker id, so the order is total and paging never repeats or skips a row. */
    private static Pageable withTieBreaker(Pageable pageable) {
        Sort sort = pageable.getSort().and(Sort.by(Sort.Direction.ASC, "workerId"));
        return pageable.isPaged() ? PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort)
                : Pageable.unpaged(sort);
    }
}
