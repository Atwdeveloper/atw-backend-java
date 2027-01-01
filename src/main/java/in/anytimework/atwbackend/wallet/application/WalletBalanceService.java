package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.payroll.application.lookup.WorkerEarningsLookup;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.persistence.PageValidation;
import in.anytimework.atwbackend.wallet.domain.BankSnapshot;
import in.anytimework.atwbackend.wallet.domain.WalletWithdrawal;
import in.anytimework.atwbackend.wallet.domain.WalletWithdrawalRepository;
import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerPayoutAccount;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * A worker's wallet figures and Earnings page (wallet v1, build spec D2-D4, D21). The wallet keeps no copy of pay:
 * Released, Pending and Trial pay come from payroll ({@link WorkerEarningsLookup}) every time, and only the
 * withdrawals are the wallet's own. So Available = Released − the withdrawals on their way − the withdrawals paid
 * (D3).
 *
 * <p>A soft-deleted worker keeps their wallet: earned pay is never withheld (D4). Only an id that never was a worker
 * gives 404.</p>
 */
@Service
public class WalletBalanceService {

    /** The payroll statuses the Earnings page can show (D21). FORFEITED never counts. */
    static final Set<String> EARNING_STATUSES = Set.of("HELD", "PENDING", "RELEASED");

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);

    private final WorkerEarningsLookup earningsLookup;
    private final WalletWithdrawalRepository withdrawals;
    private final WalletSettingReader settingReader;
    private final WorkerLookupService workers;
    private final NegativeBalanceService negativeBalances;
    private final Clock clock;

    public WalletBalanceService(WorkerEarningsLookup earningsLookup, WalletWithdrawalRepository withdrawals,
                                WalletSettingReader settingReader, WorkerLookupService workers,
                                NegativeBalanceService negativeBalances, Clock clock) {
        this.earningsLookup = earningsLookup;
        this.withdrawals = withdrawals;
        this.settingReader = settingReader;
        this.workers = workers;
        this.negativeBalances = negativeBalances;
        this.clock = clock;
    }

    /**
     * The worker's figures now: payroll's totals and the worker's withdrawal sums, and how many withdrawals of
     * {@code today}'s India month count towards its free ones. It doesn't check the worker exists; the caller does
     * (an unknown id simply has zeros). Three queries.
     *
     * @param today today in India, worked out once by the caller from the clock
     */
    @Transactional(readOnly = true)
    public WalletBalance balance(UUID workerId, LocalDate today) {
        Objects.requireNonNull(workerId, "workerId");
        Objects.requireNonNull(today, "today");
        WorkerEarningsLookup.Totals totals = earningsLookup.totals(workerId);
        WithdrawalChargePolicy.MonthRange month = WithdrawalChargePolicy.monthOf(today, clock.getZone());
        WalletWithdrawalRepository.WorkerWithdrawalSums sums =
                withdrawals.sumForWorker(workerId, month.start(), month.end());
        BigDecimal onTheWay = money(sums.getOnTheWay());
        BigDecimal withdrawn = money(sums.getWithdrawn());
        BigDecimal available = WalletBalance.available(totals.released(), onTheWay.add(withdrawn));
        Long counted = sums.getCountedThisMonth();
        return new WalletBalance(workerId, totals.released(), totals.pending(), totals.held(), onTheWay, withdrawn,
                available, available.signum() < 0, counted == null ? 0 : Math.toIntExact(counted));
    }

    /**
     * The worker's wallet for the admin screen: the figures, the open withdrawal, this month's free withdrawals and
     * the settings in force today, and whether the bank account can be paid (its last 4 characters only).
     *
     * <p>Slice 3: it also keeps the below-zero list right for this worker ({@link NegativeBalanceService#syncAfterRead}),
     * which is why it is not a read-only transaction.</p>
     *
     * @throws in.anytimework.atwbackend.shared.exception.ResourceNotFoundException when the id was never a worker
     * @throws WalletException WALLET_SETTING_NOT_CONFIGURED (500) when a wallet setting has no value today
     */
    @Transactional
    public WalletSummaryView summary(UUID workerId) {
        Objects.requireNonNull(workerId, "workerId");
        workers.payrollProfile(workerId);
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, clock.getZone());
        WithdrawalRules rules = settingReader.rulesOn(today);
        WalletBalance balance = balance(workerId, today);
        negativeBalances.syncAfterRead(workerId, balance.available());
        WalletSummaryView.OpenWithdrawal open = withdrawals
                .findFirstByWorkerIdAndStatusIn(workerId, WithdrawalStatus.openStatuses())
                .map(WalletBalanceService::openWithdrawal)
                .orElse(null);
        WalletSummaryView.ThisMonth thisMonth = new WalletSummaryView.ThisMonth(rules.freePerMonth(),
                balance.countedThisMonth(), WithdrawalChargePolicy.freeLeft(balance.countedThisMonth(), rules),
                money(rules.extraCharge()), money(rules.minimumAmount()));
        WalletSummaryView.BankAccount bankAccount = bankAccount(workers.payoutAccount(workerId).orElse(null));
        return new WalletSummaryView(workerId, balance.available(), balance.released(), balance.pending(),
                balance.trialPay(), balance.onTheWay(), balance.withdrawn(), balance.belowZero(), open, thisMonth,
                bankAccount, now);
    }

    /**
     * One page of the worker's Earnings: payroll's HELD, PENDING and RELEASED credits, newest first. Payroll fixes the
     * order, so a client sort is refused (D21).
     *
     * @param payrollMonth only the credits paid in this month; {@code null} for every month
     * @param statuses     any of HELD, PENDING and RELEASED; {@code null} or empty for all three
     * @throws ValidationException when the pageable carries a sort, the page starts too far in, or a status is not one
     *                             of the three (400)
     * @throws in.anytimework.atwbackend.shared.exception.ResourceNotFoundException when the id was never a worker
     */
    @Transactional(readOnly = true)
    public PageResponse<WorkerEarningsLookup.EarningLine> earnings(UUID workerId, YearMonth payrollMonth,
                                                                   Set<String> statuses, Pageable pageable) {
        Objects.requireNonNull(workerId, "workerId");
        if (pageable.getSort().isSorted()) {
            throw new ValidationException("Earnings are always shown newest first, so they can't be sorted.");
        }
        PageValidation.assertOffsetFits(pageable);
        Set<String> wanted = earningStatuses(statuses);
        workers.payrollProfile(workerId);
        return PageResponse.from(earningsLookup.earnings(workerId, payrollMonth, wanted, pageable));
    }

    /**
     * Whether a withdrawal can be paid to this bank account (D5): saved, verified, and with an account number, an IFSC
     * code and the holder's name.
     *
     * @return {@code null} when it can be paid; otherwise what is missing, in plain words that finish the sentence
     *         "This worker can't be paid yet: …" ({@link WalletException#bankNotVerified})
     */
    static String bankProblem(WorkerPayoutAccount account) {
        if (account == null) {
            return "no bank account is saved for this worker";
        }
        Set<String> missing = new LinkedHashSet<>();
        if (isBlank(account.accountNumber())) {
            missing.add("account number");
        }
        if (isBlank(account.ifscCode())) {
            missing.add("IFSC code");
        }
        if (isBlank(account.accountHolderName())) {
            missing.add("account holder's name");
        }
        String gaps = missing.isEmpty() ? null : "the bank account has no " + orList(missing);
        if (!account.verified()) {
            return gaps == null ? "the bank account is not verified yet" : gaps + ", and it is not verified yet";
        }
        return gaps;
    }

    private static WalletSummaryView.OpenWithdrawal openWithdrawal(WalletWithdrawal withdrawal) {
        return new WalletSummaryView.OpenWithdrawal(withdrawal.getId(), withdrawal.getReferenceNumber(),
                withdrawal.getStatus(), withdrawal.getAmount(), withdrawal.getRequestedAt(), withdrawal.getVersion());
    }

    private static WalletSummaryView.BankAccount bankAccount(WorkerPayoutAccount account) {
        if (account == null) {
            return new WalletSummaryView.BankAccount(false, false, null);
        }
        return new WalletSummaryView.BankAccount(true, bankProblem(account) == null,
                BankSnapshot.lastFourOf(account.accountNumber()));
    }

    private static Set<String> earningStatuses(Set<String> requested) {
        if (requested == null || requested.isEmpty()) {
            return EARNING_STATUSES;
        }
        Set<String> wanted = new LinkedHashSet<>();
        for (String status : requested) {
            if (status == null || status.isBlank()) {
                continue;
            }
            String name = status.strip();
            if (!EARNING_STATUSES.contains(name)) {
                throw new ValidationException("Unknown earnings status '" + name
                        + "'. Use HELD, PENDING or RELEASED.");
            }
            wanted.add(name);
        }
        return wanted.isEmpty() ? EARNING_STATUSES : wanted;
    }

    private static String orList(Set<String> items) {
        String[] parts = items.toArray(new String[0]);
        if (parts.length == 1) {
            return parts[0];
        }
        return String.join(", ", Arrays.copyOf(parts, parts.length - 1)) + " or " + parts[parts.length - 1];
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? ZERO : value.setScale(2, RoundingMode.UNNECESSARY);
    }
}
