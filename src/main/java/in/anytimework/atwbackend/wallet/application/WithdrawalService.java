package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import in.anytimework.atwbackend.shared.persistence.PageValidation;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.security.PermissionChecker;
import in.anytimework.atwbackend.shared.security.PiiMasking;
import in.anytimework.atwbackend.wallet.application.lookup.WithdrawalStatusChangedEvent;
import in.anytimework.atwbackend.wallet.domain.BankSnapshot;
import in.anytimework.atwbackend.wallet.domain.WalletWithdrawal;
import in.anytimework.atwbackend.wallet.domain.WalletWithdrawalRepository;
import in.anytimework.atwbackend.wallet.domain.WithdrawalQuote;
import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerPayoutAccount;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Withdrawals from a worker's Earnings (wallet v1, build spec D3-D15, D18-D20). An admin asks for one on the worker's
 * behalf, and finance pays it by hand in the bank portal: REQUESTED, then PROCESSING once taken to the bank, then PAID
 * with the bank's reference (UTR). Before PROCESSING it can be rejected or cancelled; the bank can fail it or send the
 * money back later. Every one of those gives the whole amount back to Available.
 *
 * <ul>
 *   <li><b>A request</b> takes the worker's wallet lock first (D6), so two requests for one worker run one after the
 *       other, then checks in this order, the first failure winning (D15): the worker exists (404), no withdrawal is
 *       open (409), the settings exist (500), the minimum (422), the balance (422), a payable bank account (422), and
 *       a charge that leaves something to send (422). The money and a copy of the bank account are frozen on the
 *       row.</li>
 *   <li><b>The quote</b> runs the same checks without the lock and saves nothing.</li>
 *   <li><b>Every later step</b> locks the row, refuses a stale screen (409, D10), a wrong status (422, D11), and the
 *       admin who asked for it (422, D9; a cancel excepted). It never lowers Available, so it doesn't take the
 *       worker's lock.</li>
 * </ul>
 *
 * <p>Each change publishes {@link WithdrawalStatusChangedEvent} after the row is written (D18). The acting admin is
 * never {@code null}: the controllers pass the signed-in admin. Lists never read the account number (D5); the detail
 * masks it unless the viewer holds {@code workers.view_bank_details}. Never log an account number.</p>
 */
@Service
public class WithdrawalService {

    /** The list sorts (D20): real columns only. */
    static final Set<String> ALLOWED_SORT = Set.of("requestedAt", "amount");

    /** "WALLET" in ASCII: the salt of the worker's wallet lock key (D6). */
    static final long WORKER_LOCK_SALT = 0x57414C4C4554L;

    /** The permission that shows a withdrawal's bank details unmasked (the worker bank screen's permission). */
    static final String VIEW_BANK_DETAILS = "workers.view_bank_details";

    /** The name a list shows for a deleted worker, whose withdrawals stay payable (D4). */
    static final String DELETED_WORKER = "Deleted worker";

    /** The index that allows one open withdrawal per worker (V99). */
    static final String OPEN_PER_WORKER_INDEX = "uq_wallet_withdrawal_open_per_worker";

    /** The unique constraint on the UTR (V99). */
    static final String UTR_CONSTRAINT = "uq_wallet_withdrawal_utr";

    /**
     * The first and last dates the finance queue's date filters take (400 outside them). A date outside them is a
     * typo, and an extreme one would break the query: the last date Java knows has no next day, and the database's
     * timestamps stop at year 294276.
     */
    static final LocalDate EARLIEST_FILTER_DATE = LocalDate.of(2000, 1, 1);
    static final LocalDate LATEST_FILTER_DATE = LocalDate.of(9999, 12, 31);

    private static final Pattern UTR_FORMAT = Pattern.compile("^[A-Z0-9]{6,30}$");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final String NOT_FOUND = "Withdrawal not found";
    private static final String STALE = "This withdrawal was changed by someone else. Refresh and try again.";
    private static final String UTR_PROBLEM = "Enter the bank's reference (UTR): 6 to 30 letters or digits.";
    private static final String REASON_REQUIRED = "Give a reason.";
    private static final String REASON_TOO_LONG = "A reason can have at most "
            + WalletWithdrawal.REASON_MAX_LENGTH + " characters.";

    private final WalletWithdrawalRepository withdrawals;
    private final WithdrawalListQuery listQuery;
    private final WalletBalanceService balances;
    private final WalletSettingReader settingReader;
    private final WorkerLookupService workers;
    private final AdminActorLookupService adminActors;
    private final PermissionChecker permissionChecker;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final TransactionTemplate freshRead;

    public WithdrawalService(WalletWithdrawalRepository withdrawals, WithdrawalListQuery listQuery,
                             WalletBalanceService balances, WalletSettingReader settingReader,
                             WorkerLookupService workers, AdminActorLookupService adminActors,
                             PermissionChecker permissionChecker, ApplicationEventPublisher events, Clock clock,
                             PlatformTransactionManager transactionManager) {
        this.withdrawals = withdrawals;
        this.listQuery = listQuery;
        this.balances = balances;
        this.settingReader = settingReader;
        this.workers = workers;
        this.adminActors = adminActors;
        this.permissionChecker = permissionChecker;
        this.events = events;
        this.clock = clock;
        this.freshRead = new TransactionTemplate(transactionManager);
        this.freshRead.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.freshRead.setReadOnly(true);
    }

    /**
     * The key of the worker's wallet lock: the same fold as payroll's per-worker lock, with the wallet's own salt, so
     * the two never share a key by design.
     */
    static long workerLockKey(UUID workerId) {
        return (workerId.getMostSignificantBits() ^ workerId.getLeastSignificantBits()) ^ WORKER_LOCK_SALT;
    }

    /**
     * What a withdrawal of {@code amount} would cost now, with the same checks as {@link #request} in the same order.
     * Saves nothing and takes no lock, so a request right after it can still differ if something changes in between.
     *
     * @throws ValidationException      when the amount is missing, not above 0, or has more than 2 decimals (400)
     * @throws ResourceNotFoundException when the id was never a worker
     * @throws WalletException          the first rule the amount breaks (see the class Javadoc)
     */
    @Transactional(readOnly = true)
    public WithdrawalQuoteView quote(UUID workerId, BigDecimal amount) {
        Objects.requireNonNull(workerId, "workerId");
        BigDecimal money = requireAmount(amount);
        LocalDate today = LocalDate.ofInstant(clock.instant(), clock.getZone());
        Checked checked = check(workerId, money, today);
        WithdrawalQuote quote = checked.quote();
        BigDecimal available = checked.balance().available();
        return new WithdrawalQuoteView(workerId, quote.amount(), quote.chargeAmount(), quote.bankAmount(), available,
                available.subtract(quote.amount()), quote.monthSequence(), checked.rules().freePerMonth(),
                WithdrawalChargePolicy.freeLeft(checked.balance().countedThisMonth(), checked.rules()),
                quote.chargeApplies(), checked.rules().minimumAmount().setScale(2, RoundingMode.UNNECESSARY));
    }

    /**
     * Asks for a withdrawal on the worker's behalf (REQUESTED). The worker's wallet lock comes first, so a second
     * request for the same worker waits and then sees this one. The money, the month's place and free count, and a
     * copy of the bank account are frozen on the row.
     *
     * @param adminId the signed-in admin who asks for it
     * @throws ValidationException      when the amount is missing, not above 0, or has more than 2 decimals (400)
     * @throws ResourceNotFoundException when the id was never a worker
     * @throws WalletException          the first rule the amount breaks (see the class Javadoc)
     */
    @Transactional
    public WithdrawalView request(UUID workerId, BigDecimal amount, UUID adminId) {
        Objects.requireNonNull(workerId, "workerId");
        requireActor(adminId);
        BigDecimal money = requireAmount(amount);

        withdrawals.lockWorker(workerLockKey(workerId));
        Instant now = now();
        LocalDate today = LocalDate.ofInstant(now, clock.getZone());
        Checked checked = check(workerId, money, today);

        String referenceNumber = WalletWithdrawal.referenceNumberOf(withdrawals.nextReferenceNumber());
        WalletWithdrawal withdrawal = WalletWithdrawal.request(referenceNumber, workerId, checked.quote(),
                snapshotOf(checked.account()), adminId, now);
        WalletWithdrawal saved;
        try {
            saved = withdrawals.saveAndFlush(withdrawal);
        } catch (DataIntegrityViolationException e) {
            if (violates(e, OPEN_PER_WORKER_INDEX)) {
                throw WalletException.withdrawalAlreadyOpen(committedOpenReference(workerId).orElse(null));
            }
            throw e;
        }
        return published(saved, now);
    }

    /**
     * Finance takes the withdrawal to the bank (REQUESTED to PROCESSING). From now on it can't be cancelled.
     *
     * @param version the version the screen showed
     * @throws ResourceNotFoundException when there is no such withdrawal
     * @throws ConflictException         when someone else changed it since the screen was loaded (409)
     * @throws BusinessRuleException     when it is not REQUESTED (422)
     * @throws WalletException           SAME_ADMIN_NOT_ALLOWED when {@code adminId} asked for it (422)
     */
    @Transactional
    public WithdrawalView startProcessing(UUID id, long version, UUID adminId) {
        requireActor(adminId);
        WalletWithdrawal withdrawal = lockForAction(id, version);
        requireStatus(withdrawal, WithdrawalStatus.REQUESTED, "Only a requested withdrawal can be taken to the bank.");
        requireNotRequester(withdrawal, adminId, "take this withdrawal to the bank");
        Instant now = now();
        withdrawal.startProcessing(adminId, now);
        return published(withdrawals.saveAndFlush(withdrawal), now);
    }

    /**
     * The bank paid the withdrawal (PROCESSING to PAID). The UTR is cleaned first: spaces removed, upper case.
     *
     * @param utr the bank's reference for the payment: 6 to 30 letters or digits once cleaned, never used before
     * @throws BusinessRuleException     when the UTR is not 6 to 30 letters or digits (422, field {@code utr}), or the
     *                                   withdrawal is not PROCESSING (422)
     * @throws ResourceNotFoundException when there is no such withdrawal
     * @throws ConflictException         when someone else changed it since the screen was loaded (409)
     * @throws WalletException           SAME_ADMIN_NOT_ALLOWED (422), or DUPLICATE_UTR when another withdrawal already
     *                                   records this UTR (409)
     */
    @Transactional
    public WithdrawalView markPaid(UUID id, long version, String utr, UUID adminId) {
        requireActor(adminId);
        String cleanUtr = normalizeUtr(utr);
        WalletWithdrawal withdrawal = lockForAction(id, version);
        requireStatus(withdrawal, WithdrawalStatus.PROCESSING,
                "Only a withdrawal that is being processed can be marked paid.");
        requireNotRequester(withdrawal, adminId, "mark this withdrawal paid");
        Optional<String> recordedOn = withdrawals.findReferenceNumberByUtr(cleanUtr);
        if (recordedOn.isPresent()) {
            throw WalletException.duplicateUtr(cleanUtr, recordedOn.get());
        }
        Instant now = now();
        withdrawal.markPaid(adminId, cleanUtr, now);
        WalletWithdrawal saved;
        try {
            saved = withdrawals.saveAndFlush(withdrawal);
        } catch (DataIntegrityViolationException e) {
            if (violates(e, UTR_CONSTRAINT)) {
                throw WalletException.duplicateUtr(cleanUtr, committedUtrReference(cleanUtr).orElse(null));
            }
            throw e;
        }
        return published(saved, now);
    }

    /**
     * The bank could not pay the withdrawal (PROCESSING to FAILED). The whole amount goes back to Available.
     *
     * @param reason required, 1 to 500 characters once trimmed
     * @throws BusinessRuleException     when the reason is missing or too long (422, field {@code reason}), or the
     *                                   withdrawal is not PROCESSING (422)
     * @throws ResourceNotFoundException when there is no such withdrawal
     * @throws ConflictException         when someone else changed it since the screen was loaded (409)
     * @throws WalletException           SAME_ADMIN_NOT_ALLOWED when {@code adminId} asked for it (422)
     */
    @Transactional
    public WithdrawalView markFailed(UUID id, long version, String reason, UUID adminId) {
        requireActor(adminId);
        String why = requireReason(reason);
        WalletWithdrawal withdrawal = lockForAction(id, version);
        requireStatus(withdrawal, WithdrawalStatus.PROCESSING,
                "Only a withdrawal that is being processed can be marked failed.");
        requireNotRequester(withdrawal, adminId, "mark this withdrawal failed");
        Instant now = now();
        withdrawal.markFailed(adminId, why, now);
        return published(withdrawals.saveAndFlush(withdrawal), now);
    }

    /**
     * The bank sent the money back after it was paid (PAID to RETURNED). The whole amount goes back to Available.
     *
     * @param reason required, 1 to 500 characters once trimmed
     * @throws BusinessRuleException     when the reason is missing or too long (422, field {@code reason}), or the
     *                                   withdrawal is not PAID (422)
     * @throws ResourceNotFoundException when there is no such withdrawal
     * @throws ConflictException         when someone else changed it since the screen was loaded (409)
     * @throws WalletException           SAME_ADMIN_NOT_ALLOWED when {@code adminId} asked for it (422)
     */
    @Transactional
    public WithdrawalView markReturned(UUID id, long version, String reason, UUID adminId) {
        requireActor(adminId);
        String why = requireReason(reason);
        WalletWithdrawal withdrawal = lockForAction(id, version);
        requireStatus(withdrawal, WithdrawalStatus.PAID, "Only a paid withdrawal can be marked returned.");
        requireNotRequester(withdrawal, adminId, "mark this withdrawal returned");
        Instant now = now();
        withdrawal.markReturned(adminId, why, now);
        return published(withdrawals.saveAndFlush(withdrawal), now);
    }

    /**
     * Finance refuses the withdrawal before taking it to the bank (REQUESTED to REJECTED). The whole amount goes back
     * to Available.
     *
     * @param reason required, 1 to 500 characters once trimmed
     * @throws BusinessRuleException     when the reason is missing or too long (422, field {@code reason}), or the
     *                                   withdrawal is not REQUESTED (422)
     * @throws ResourceNotFoundException when there is no such withdrawal
     * @throws ConflictException         when someone else changed it since the screen was loaded (409)
     * @throws WalletException           SAME_ADMIN_NOT_ALLOWED when {@code adminId} asked for it (422)
     */
    @Transactional
    public WithdrawalView reject(UUID id, long version, String reason, UUID adminId) {
        requireActor(adminId);
        String why = requireReason(reason);
        WalletWithdrawal withdrawal = lockForAction(id, version);
        requireStatus(withdrawal, WithdrawalStatus.REQUESTED, "Only a requested withdrawal can be rejected.");
        requireNotRequester(withdrawal, adminId, "reject this withdrawal");
        Instant now = now();
        withdrawal.reject(adminId, why, now);
        return published(withdrawals.saveAndFlush(withdrawal), now);
    }

    /**
     * Withdraws the request before finance takes it to the bank (REQUESTED to CANCELLED). The admin who asked for it
     * may cancel it too. The whole amount goes back to Available.
     *
     * @param reason optional, at most 500 characters once trimmed
     * @throws BusinessRuleException     when the reason is too long (422, field {@code reason}), or the withdrawal is
     *                                   not REQUESTED (422)
     * @throws ResourceNotFoundException when there is no such withdrawal
     * @throws ConflictException         when someone else changed it since the screen was loaded (409)
     */
    @Transactional
    public WithdrawalView cancel(UUID id, long version, String reason, UUID adminId) {
        requireActor(adminId);
        String why = optionalReason(reason);
        WalletWithdrawal withdrawal = lockForAction(id, version);
        requireStatus(withdrawal, WithdrawalStatus.REQUESTED, "Only a requested withdrawal can be cancelled.");
        Instant now = now();
        withdrawal.cancel(adminId, why, now);
        return published(withdrawals.saveAndFlush(withdrawal), now);
    }

    /**
     * One withdrawal in full. The bank details are masked unless the viewer holds {@code workers.view_bank_details}
     * (D5).
     *
     * @throws ResourceNotFoundException when there is no such withdrawal
     */
    @Transactional(readOnly = true)
    public WithdrawalView get(UUID id) {
        Objects.requireNonNull(id, "id");
        return toView(withdrawals.findById(id).orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND)));
    }

    /**
     * One page of a worker's withdrawals, a deleted worker's included.
     *
     * @param statuses only these statuses; {@code null} or empty for all
     * @throws ValidationException      when the sort is not {@code requestedAt} or {@code amount}, or the page starts
     *                                  too far in (400)
     * @throws ResourceNotFoundException when the id was never a worker
     */
    @Transactional(readOnly = true)
    public PageResponse<WithdrawalSummaryView> listForWorker(UUID workerId, Set<WithdrawalStatus> statuses,
                                                             Pageable pageable) {
        Objects.requireNonNull(workerId, "workerId");
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        PageValidation.assertOffsetFits(pageable);
        workers.payrollProfile(workerId);
        List<Specification<WalletWithdrawal>> filters = new ArrayList<>();
        filters.add(WithdrawalSpecifications.hasWorkerId(workerId));
        if (statuses != null && !statuses.isEmpty()) {
            filters.add(WithdrawalSpecifications.hasStatusIn(statuses));
        }
        return page(filters, pageable);
    }

    /**
     * One page of the finance queue: every worker's withdrawals, filtered.
     *
     * @throws ValidationException when the sort is not {@code requestedAt} or {@code amount}, the page starts too far
     *                             in, a date is outside 2000-01-01 to 9999-12-31, or {@code requestedFrom} is after
     *                             {@code requestedTo} (400)
     */
    @Transactional(readOnly = true)
    public PageResponse<WithdrawalSummaryView> list(WithdrawalSearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        PageValidation.assertOffsetFits(pageable);
        WithdrawalSearchCriteria c = criteria == null ? new WithdrawalSearchCriteria(null, null, null, null) : criteria;
        requireFilterDate("requestedFrom", c.requestedFrom());
        requireFilterDate("requestedTo", c.requestedTo());
        if (c.requestedFrom() != null && c.requestedTo() != null && c.requestedFrom().isAfter(c.requestedTo())) {
            throw new ValidationException("requestedFrom can't be after requestedTo.");
        }
        ZoneId zone = clock.getZone();
        List<Specification<WalletWithdrawal>> filters = new ArrayList<>();
        if (c.statuses() != null && !c.statuses().isEmpty()) {
            filters.add(WithdrawalSpecifications.hasStatusIn(c.statuses()));
        }
        if (c.workerId() != null) {
            filters.add(WithdrawalSpecifications.hasWorkerId(c.workerId()));
        }
        if (c.requestedFrom() != null) {
            filters.add(WithdrawalSpecifications.requestedAtOrAfter(c.requestedFrom().atStartOfDay(zone).toInstant()));
        }
        if (c.requestedTo() != null) {
            filters.add(WithdrawalSpecifications.requestedBefore(
                    c.requestedTo().plusDays(1).atStartOfDay(zone).toInstant()));
        }
        return page(filters, pageable);
    }

    /** The checks a request and a quote share, in the order of build spec D15. */
    private Checked check(UUID workerId, BigDecimal amount, LocalDate today) {
        workers.payrollProfile(workerId);
        Optional<WalletWithdrawal> open =
                withdrawals.findFirstByWorkerIdAndStatusIn(workerId, WithdrawalStatus.openStatuses());
        if (open.isPresent()) {
            throw WalletException.withdrawalAlreadyOpen(open.get().getReferenceNumber());
        }
        WithdrawalRules rules = settingReader.rulesOn(today);
        WithdrawalChargePolicy.requireMinimum(amount, rules);
        WalletBalance balance = balances.balance(workerId, today);
        WithdrawalChargePolicy.requireAvailable(amount, balance.available());
        WorkerPayoutAccount account = workers.payoutAccount(workerId).orElse(null);
        String bankProblem = WalletBalanceService.bankProblem(account);
        if (bankProblem != null) {
            throw WalletException.bankNotVerified(bankProblem);
        }
        WithdrawalQuote quote = WithdrawalChargePolicy.quote(amount, balance.countedThisMonth(), rules);
        return new Checked(rules, balance, account, quote);
    }

    private WalletWithdrawal lockForAction(UUID id, long version) {
        Objects.requireNonNull(id, "id");
        WalletWithdrawal withdrawal = withdrawals.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
        if (withdrawal.getVersion() != version) {
            throw new ConflictException(STALE);
        }
        return withdrawal;
    }

    private WithdrawalView published(WalletWithdrawal saved, Instant at) {
        events.publishEvent(new WithdrawalStatusChangedEvent(saved.getId(), saved.getWorkerId(),
                saved.getReferenceNumber(), saved.getStatus().name(), saved.getAmount(), saved.getChargeAmount(),
                saved.getBankAmount(), at));
        return toView(saved);
    }

    /**
     * The open withdrawal another transaction saved first, read in a new transaction: this one can't run a query any
     * more once its insert broke the unique index.
     */
    private Optional<String> committedOpenReference(UUID workerId) {
        return Optional.ofNullable(freshRead.execute(status -> withdrawals
                .findFirstByWorkerIdAndStatusIn(workerId, WithdrawalStatus.openStatuses())
                .map(WalletWithdrawal::getReferenceNumber)
                .orElse(null)));
    }

    /** The withdrawal another transaction recorded this UTR on first, read in a new transaction. */
    private Optional<String> committedUtrReference(String utr) {
        return Optional.ofNullable(freshRead.execute(status -> withdrawals.findReferenceNumberByUtr(utr).orElse(null)));
    }

    private PageResponse<WithdrawalSummaryView> page(List<Specification<WalletWithdrawal>> filters,
                                                     Pageable pageable) {
        Specification<WalletWithdrawal> specification = filters.stream()
                .reduce(Specification::and)
                .orElse(WithdrawalSpecifications.all());
        Page<WithdrawalListQuery.Row> rows = listQuery.find(specification, pageable);
        Set<UUID> workerIds = rows.stream().map(WithdrawalListQuery.Row::workerId).collect(Collectors.toSet());
        Map<UUID, WorkerSummary> workerById = workerIds.isEmpty() ? Map.of() : workers.getAll(workerIds);
        Map<UUID, String> names = adminNames(rows.stream()
                .map(WithdrawalListQuery.Row::requestedByAdminId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()));
        return PageResponse.from(rows.map(row -> summaryOf(row, workerById.get(row.workerId()), names)));
    }

    private WithdrawalView toView(WalletWithdrawal w) {
        WorkerSummary worker = workers.getAll(Set.of(w.getWorkerId())).get(w.getWorkerId());
        Map<UUID, String> names = adminNames(Stream.of(w.getRequestedByAdminId(), w.getProcessingByAdminId(),
                        w.getPaidByAdminId(), w.getClosedByAdminId())
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()));
        return new WithdrawalView(w.getId(), w.getReferenceNumber(), w.getWorkerId(), workerName(worker),
                workerCode(worker), w.getAmount(), w.getChargeAmount(), w.getBankAmount(), w.getStatus(),
                w.getRequestedAt(), actor(w.getRequestedByAdminId(), names), w.getBankAccountLast4(), w.getUtr(),
                w.getPaidAt(), w.getClosedAt(), w.getVersion(), w.getMonthSequence(), w.getFreeCountAtRequest(),
                w.getRequestedVia(), w.getPayoutMethod(), bankOf(w), actor(w.getProcessingByAdminId(), names),
                w.getProcessingAt(), actor(w.getPaidByAdminId(), names), actor(w.getClosedByAdminId(), names),
                w.getCloseReason());
    }

    /** The bank details, masked like the worker bank screen unless the viewer may see them (D5). */
    private WithdrawalView.Bank bankOf(WalletWithdrawal w) {
        if (permissionChecker.has(VIEW_BANK_DETAILS)) {
            return new WithdrawalView.Bank(w.getBankHolderName(), w.getBankName(), w.getBankAccountNumber(),
                    w.getBankIfsc(), w.getBankAccountLast4(), true);
        }
        return new WithdrawalView.Bank(
                PiiMasking.maskTail(w.getBankHolderName()),
                PiiMasking.maskTail(w.getBankName()),
                PiiMasking.maskTail(w.getBankAccountNumber()),
                PiiMasking.maskMiddle(w.getBankIfsc(), 2, 2),
                w.getBankAccountLast4(), false);
    }

    private Map<UUID, String> adminNames(Set<UUID> adminIds) {
        return adminIds.isEmpty() ? Map.of() : adminActors.findNames(adminIds);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static WithdrawalSummaryView summaryOf(WithdrawalListQuery.Row row, WorkerSummary worker,
                                                   Map<UUID, String> names) {
        return new WithdrawalSummaryView(row.id(), row.referenceNumber(), row.workerId(), workerName(worker),
                workerCode(worker), row.amount(), row.chargeAmount(), row.bankAmount(), row.status(),
                row.requestedAt(), actor(row.requestedByAdminId(), names), row.bankAccountLast4(), row.utr(),
                row.paidAt(), row.closedAt(), row.version());
    }

    private static BankSnapshot snapshotOf(WorkerPayoutAccount account) {
        return new BankSnapshot(account.accountHolderName(), account.bankName(), account.accountNumber(),
                account.ifscCode());
    }

    private static void requireActor(UUID adminId) {
        if (adminId == null) {
            throw new IllegalArgumentException("A withdrawal action needs the acting admin");
        }
    }

    private static void requireStatus(WalletWithdrawal withdrawal, WithdrawalStatus expected, String rule) {
        if (withdrawal.getStatus() != expected) {
            throw new BusinessRuleException(rule + " This one is " + withdrawal.getStatus().label() + ".");
        }
    }

    private static void requireNotRequester(WalletWithdrawal withdrawal, UUID adminId, String action) {
        if (adminId.equals(withdrawal.getRequestedByAdminId())) {
            throw WalletException.sameAdminNotAllowed(action);
        }
    }

    /** A finance queue date filter, when given, is from 2000-01-01 to 9999-12-31 (400 otherwise). */
    private static void requireFilterDate(String name, LocalDate date) {
        if (date != null && (date.isBefore(EARLIEST_FILTER_DATE) || date.isAfter(LATEST_FILTER_DATE))) {
            throw new ValidationException(name + " must be between " + EARLIEST_FILTER_DATE + " and "
                    + LATEST_FILTER_DATE + ".");
        }
    }

    /**
     * The amount as money: more than 0, at most 2 decimals and 12 digits before the point. The request body checks
     * the same first; this keeps any other caller honest.
     */
    private static BigDecimal requireAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new ValidationException("Enter an amount above ₹0.00.");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new ValidationException("An amount can have at most 2 decimals.");
        }
        BigDecimal money = amount.setScale(2, RoundingMode.UNNECESSARY);
        if (money.precision() - money.scale() > WithdrawalQuote.MAX_INTEGER_DIGITS) {
            throw new ValidationException("An amount can have at most " + WithdrawalQuote.MAX_INTEGER_DIGITS
                    + " digits before the decimal point.");
        }
        return money;
    }

    /** The UTR as stored (D13): spaces removed, upper case, then 6 to 30 letters or digits. */
    static String normalizeUtr(String utr) {
        String clean = utr == null ? "" : WHITESPACE.matcher(utr).replaceAll("").toUpperCase(Locale.ROOT);
        if (!UTR_FORMAT.matcher(clean).matches()) {
            throw fieldProblem("utr", UTR_PROBLEM);
        }
        return clean;
    }

    private static String requireReason(String reason) {
        String trimmed = reason == null ? "" : reason.strip();
        if (trimmed.isEmpty()) {
            throw fieldProblem("reason", REASON_REQUIRED);
        }
        if (trimmed.length() > WalletWithdrawal.REASON_MAX_LENGTH) {
            throw fieldProblem("reason", REASON_TOO_LONG);
        }
        return trimmed;
    }

    private static String optionalReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return null;
        }
        String trimmed = reason.strip();
        if (trimmed.length() > WalletWithdrawal.REASON_MAX_LENGTH) {
            throw fieldProblem("reason", REASON_TOO_LONG);
        }
        return trimmed;
    }

    private static BusinessRuleException fieldProblem(String field, String message) {
        return new BusinessRuleException(message, List.of(new ApiError.FieldError(field, message)));
    }

    /**
     * Whether a failed save broke {@code constraintName}: Hibernate's constraint name when it has one, else the
     * database message. Walks the whole cause chain.
     */
    private static boolean violates(DataIntegrityViolationException e, String constraintName) {
        for (Throwable cause = e; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation
                    && constraintName.equalsIgnoreCase(violation.getConstraintName())) {
                return true;
            }
            String message = cause.getMessage();
            if (message != null && message.contains(constraintName)) {
                return true;
            }
        }
        return false;
    }

    private static String workerName(WorkerSummary worker) {
        return worker == null ? DELETED_WORKER : worker.fullName();
    }

    private static String workerCode(WorkerSummary worker) {
        return worker == null ? null : worker.workerCode();
    }

    private static ActorRef actor(UUID adminId, Map<UUID, String> names) {
        return adminId == null ? null : ActorRefs.fromAdminId(adminId, names);
    }

    /** What the checks found, kept for the quote or the new row. */
    private record Checked(WithdrawalRules rules, WalletBalance balance, WorkerPayoutAccount account,
                           WithdrawalQuote quote) {
    }
}
