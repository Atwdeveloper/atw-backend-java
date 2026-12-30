package in.anytimework.atwbackend.devseed;

import in.anytimework.atwbackend.wallet.application.WalletBalanceService;
import in.anytimework.atwbackend.wallet.application.WithdrawalService;
import in.anytimework.atwbackend.wallet.application.WithdrawalView;
import in.anytimework.atwbackend.worker.api.admin.dto.UpdateWorkerBankDetailRequest;
import in.anytimework.atwbackend.worker.application.WorkerBankDetailService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/**
 * Dev-seed phase 6 (wallet v1): withdrawals in every status, so the wallet screens and the finance queue can be
 * clicked through. Runs last, after the month release, when the seeded workers have Released pay.
 *
 * <p>Seven workers get a bank account saved and verified the real way ({@link WorkerBankDetailService#update} then
 * {@link WorkerBankDetailService#verify}); the stub bank confirms every account, and the account numbers are made up.
 * The other workers keep no bank account, so the screens also show a worker who can't be paid yet.</p>
 *
 * <p>Every withdrawal goes through the real {@link WithdrawalService}: the seed's Super Admin asks for it and the
 * second admin takes every payment step (the two-person rule). Each one is for 40% of what the worker has, in whole
 * rupees. A worker with less than ₹1.00 is skipped with a warning, and so is a step the wallet refuses: a wallet
 * problem never stops the seed.</p>
 * <ul>
 *   <li>Ramesh (security_guard_a): one PAID, then one REQUESTED, waiting in the finance queue.</li>
 *   <li>Suresh (security_guard_b): PROCESSING, taken to the bank.</li>
 *   <li>Vijay (security_guard_c, removed earlier, so a leaver withdrawing what he earned): FAILED at the bank, so
 *       the money is back in his balance.</li>
 *   <li>Manoj (site_supervisor, Salary released): PAID, then RETURNED by the bank.</li>
 *   <li>Sunita (housekeeping_a): REJECTED by finance.</li>
 *   <li>Rakesh (mason_a): CANCELLED before finance took it.</li>
 *   <li>Mohan (warehouse_packer, a no-show on day 1): a verified bank account and nothing to withdraw, so a request
 *       is refused as more than is available.</li>
 * </ul>
 * <p>The below-zero list stays empty: only a correction or a release that takes back paid-out pay fills it.</p>
 */
@Component
public class DevSeedWallet {

    private static final Logger log = LoggerFactory.getLogger(DevSeedWallet.class);

    private static final BigDecimal SHARE = new BigDecimal("0.40");
    private static final BigDecimal MINIMUM = new BigDecimal("1.00");
    private static final String BANK_NAME = "State Bank of India";
    private static final String IFSC = "SBIN0001234";

    private final WorkerBankDetailService bankDetails;
    private final WalletBalanceService balances;
    private final WithdrawalService withdrawals;
    private int accountSeq;
    private int utrSeq;

    public DevSeedWallet(WorkerBankDetailService bankDetails, WalletBalanceService balances,
                         WithdrawalService withdrawals) {
        this.bankDetails = bankDetails;
        this.balances = balances;
        this.withdrawals = withdrawals;
    }

    /** Step 9: bank accounts and withdrawals. */
    public void seed(SeedContext ctx) {
        UUID requester = ctx.superAdminId;
        UUID payer = ctx.secondAdminId;

        attempt("Ramesh's paid and open withdrawals", () -> {
            UUID ramesh = withBank(ctx, "security_guard_a", "Ramesh Kumar");
            paid(withdraw(ramesh, requester), payer);
            withdraw(ramesh, requester);
        });
        attempt("Suresh's withdrawal at the bank", () -> {
            WithdrawalView w = withdraw(withBank(ctx, "security_guard_b", "Suresh Yadav"), requester);
            withdrawals.startProcessing(w.id(), w.version(), payer);
        });
        attempt("Vijay's failed withdrawal", () -> {
            WithdrawalView w = withdraw(withBank(ctx, "security_guard_c", "Vijay Singh"), requester);
            WithdrawalView atBank = withdrawals.startProcessing(w.id(), w.version(), payer);
            withdrawals.markFailed(atBank.id(), atBank.version(),
                    "Dev seed: the bank refused the transfer (account dormant).", payer);
        });
        attempt("Manoj's returned withdrawal", () -> {
            WithdrawalView sent = paid(withdraw(withBank(ctx, "site_supervisor", "Manoj Tiwari"), requester), payer);
            withdrawals.markReturned(sent.id(), sent.version(),
                    "Dev seed: the bank sent the money back (name mismatch at the bank).", payer);
        });
        attempt("Sunita's rejected withdrawal", () -> {
            WithdrawalView w = withdraw(withBank(ctx, "housekeeping_a", "Sunita Devi"), requester);
            withdrawals.reject(w.id(), w.version(), "Dev seed: the worker asked to wait until the month end.", payer);
        });
        attempt("Rakesh's cancelled withdrawal", () -> {
            WithdrawalView w = withdraw(withBank(ctx, "mason_a", "Rakesh Mehta"), requester);
            withdrawals.cancel(w.id(), w.version(), "Dev seed: asked for by mistake.", requester);
        });
        attempt("Mohan's bank account", () -> withBank(ctx, "warehouse_packer", "Mohan Lal"));
    }

    /** Saves and verifies a made-up bank account for the seeded worker; returns the worker's id. */
    private UUID withBank(SeedContext ctx, String workerKey, String accountHolder) {
        UUID workerId = ctx.workers.get(workerKey);
        accountSeq++;
        String accountNumber = "5010000000" + String.format("%04d", accountSeq);
        bankDetails.update(workerId, new UpdateWorkerBankDetailRequest(accountHolder, BANK_NAME, accountNumber, IFSC));
        bankDetails.verify(workerId);
        return workerId;
    }

    /** Asks for 40% of what the worker has, in whole rupees. */
    private WithdrawalView withdraw(UUID workerId, UUID requester) {
        BigDecimal available = balances.summary(workerId).available();
        BigDecimal amount = available.multiply(SHARE).setScale(0, RoundingMode.DOWN).setScale(2, RoundingMode.UNNECESSARY);
        if (amount.compareTo(MINIMUM) < 0) {
            throw new IllegalStateException("only " + available + " available");
        }
        WithdrawalView requested = withdrawals.request(workerId, amount, requester);
        log.info("[dev-seed] Withdrawal {} of {} asked for (worker {} had {})", requested.referenceNumber(), amount,
                requested.workerName(), available);
        return requested;
    }

    /** Takes the withdrawal to the bank and marks it paid with a made-up UTR. */
    private WithdrawalView paid(WithdrawalView requested, UUID payer) {
        WithdrawalView atBank = withdrawals.startProcessing(requested.id(), requested.version(), payer);
        utrSeq++;
        return withdrawals.markPaid(atBank.id(), atBank.version(), "DEVSEEDUTR" + String.format("%06d", utrSeq),
                payer);
    }

    private static void attempt(String what, Runnable step) {
        try {
            step.run();
        } catch (RuntimeException e) {
            log.warn("[dev-seed] Skipped {}: {}", what, e.getMessage());
        }
    }
}
