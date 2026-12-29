package in.anytimework.atwbackend.wallet.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import in.anytimework.atwbackend.shared.security.WorkerEncryptedStringConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * One withdrawal from a worker's Earnings (wallet v1; table {@code wallet_withdrawal}, V99). An admin asks for it on
 * the worker's behalf, and finance pays it by hand in the bank portal. The wallet keeps no copy of pay: Available is
 * payroll's Released pay less the withdrawals that are on their way or paid ({@link WithdrawalStatus}).
 *
 * <p>Everything about the money is frozen when it is requested and never changes: the amount, the charge inside it,
 * what the bank receives, which withdrawal of the month it is, and a copy of the worker's bank account. The account
 * number is encrypted with the worker key; its last 4 characters are kept in clear text for the lists.</p>
 *
 * <p>Each step records who did it and when. The status moves only through the methods named after the action
 * ({@link #startProcessing}, {@link #markPaid}, {@link #markFailed}, {@link #markReturned}, {@link #reject},
 * {@link #cancel}). The service checks every rule first and answers with a coded error; the checks here are only a
 * backstop and throw {@link IllegalStateException}. The two-person rule is a backstop here too: the admin who asked
 * for a withdrawal never moves it on, except to cancel it.</p>
 */
@Getter
@Entity
@Table(name = "wallet_withdrawal")
public class WalletWithdrawal extends BaseEntity {

    /** The longest reason ({@code wallet_withdrawal.close_reason}, VARCHAR(500)). */
    public static final int REASON_MAX_LENGTH = 500;

    /** What every reference number starts with, as in VAC0000009. */
    private static final String REFERENCE_PREFIX = "WDR";

    /** The human reference, for example WDR0000012: shown on screens and put in the bank remark. */
    @Column(name = "reference_number", nullable = false, updatable = false, length = 20)
    private String referenceNumber;

    @Column(name = "worker_id", nullable = false, updatable = false)
    private UUID workerId;

    /** What leaves Available, the charge included. */
    @Column(name = "amount", nullable = false, updatable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    /** The extra-withdrawal charge inside {@link #amount}; 0.00 when the withdrawal was free. */
    @Column(name = "charge_amount", nullable = false, updatable = false, precision = 14, scale = 2)
    private BigDecimal chargeAmount;

    /** What the bank receives: {@link #amount} less {@link #chargeAmount}. */
    @Column(name = "bank_amount", nullable = false, updatable = false, precision = 14, scale = 2)
    private BigDecimal bankAmount;

    /** Which withdrawal of the India month it was, from 1 (not unique: a cancelled one frees its place). */
    @Column(name = "month_sequence", nullable = false, updatable = false)
    private int monthSequence;

    /** The free withdrawals a month allowed on the request day. */
    @Column(name = "free_count_at_request", nullable = false, updatable = false)
    private int freeCountAtRequest;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private WithdrawalStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "requested_via", nullable = false, updatable = false, length = 20)
    private WithdrawalRequestedVia requestedVia;

    @Enumerated(EnumType.STRING)
    @Column(name = "payout_method", nullable = false, updatable = false, length = 20)
    private PayoutMethod payoutMethod;

    /** The full account number, encrypted at rest. Never log it, and show it masked unless the viewer may see it. */
    @Convert(converter = WorkerEncryptedStringConverter.class)
    @Column(name = "bank_account_number", nullable = false, updatable = false, length = 255)
    private String bankAccountNumber;

    @Column(name = "bank_account_last4", nullable = false, updatable = false, length = 4)
    private String bankAccountLast4;

    @Column(name = "bank_ifsc", nullable = false, updatable = false, length = 15)
    private String bankIfsc;

    @Column(name = "bank_holder_name", nullable = false, updatable = false, length = 150)
    private String bankHolderName;

    @Column(name = "bank_name", updatable = false, length = 150)
    private String bankName;

    /** The admin who asked for it. Always set for {@link WithdrawalRequestedVia#ADMIN}. */
    @Column(name = "requested_by_admin_id", updatable = false)
    private UUID requestedByAdminId;

    /** When it was asked for (the application clock). The month's free count is decided by this time. */
    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    @Column(name = "processing_by_admin_id")
    private UUID processingByAdminId;

    @Column(name = "processing_at")
    private Instant processingAt;

    @Column(name = "paid_by_admin_id")
    private UUID paidByAdminId;

    @Column(name = "paid_at")
    private Instant paidAt;

    /** The bank's reference for the payment: upper case letters and digits, unique. Set when it is paid. */
    @Column(name = "utr", length = 30)
    private String utr;

    /** Who failed, returned, rejected or cancelled it. */
    @Column(name = "closed_by_admin_id")
    private UUID closedByAdminId;

    @Column(name = "closed_at")
    private Instant closedAt;

    /** Why it failed, was returned, rejected or cancelled. Required except for a cancel. */
    @Column(name = "close_reason", length = REASON_MAX_LENGTH)
    private String closeReason;

    protected WalletWithdrawal() {
        // required by JPA
    }

    /**
     * A new withdrawal, asked for by an admin on the worker's behalf: REQUESTED, to be paid by hand. The service has
     * already checked the worker, the balance, the bank account and the charge.
     *
     * @param referenceNumber    from {@link #referenceNumberOf}
     * @param quote              the money, frozen on the row
     * @param bank               the worker's bank account at this moment
     * @param requestedByAdminId the admin who asks for it; never {@code null}
     * @param at                 now, from the application clock
     */
    public static WalletWithdrawal request(String referenceNumber, UUID workerId, WithdrawalQuote quote,
                                           BankSnapshot bank, UUID requestedByAdminId, Instant at) {
        WalletWithdrawal withdrawal = new WalletWithdrawal();
        Objects.requireNonNull(referenceNumber, "referenceNumber");
        if (!referenceNumber.startsWith(REFERENCE_PREFIX) || referenceNumber.length() > 20) {
            throw new IllegalArgumentException("A withdrawal's reference looks like WDR0000012, not " + referenceNumber);
        }
        withdrawal.referenceNumber = referenceNumber;
        withdrawal.workerId = Objects.requireNonNull(workerId, "workerId");
        Objects.requireNonNull(quote, "quote");
        withdrawal.amount = quote.amount();
        withdrawal.chargeAmount = quote.chargeAmount();
        withdrawal.bankAmount = quote.bankAmount();
        withdrawal.monthSequence = quote.monthSequence();
        withdrawal.freeCountAtRequest = quote.freeCountAtRequest();
        Objects.requireNonNull(bank, "bank");
        withdrawal.bankAccountNumber = bank.accountNumber();
        withdrawal.bankAccountLast4 = bank.accountLast4();
        withdrawal.bankIfsc = bank.ifscCode();
        withdrawal.bankHolderName = bank.accountHolderName();
        withdrawal.bankName = bank.bankName();
        withdrawal.status = WithdrawalStatus.REQUESTED;
        withdrawal.requestedVia = WithdrawalRequestedVia.ADMIN;
        withdrawal.payoutMethod = PayoutMethod.MANUAL;
        withdrawal.requestedByAdminId = Objects.requireNonNull(requestedByAdminId, "requestedByAdminId");
        withdrawal.requestedAt = Objects.requireNonNull(at, "at");
        return withdrawal;
    }

    /** The reference for a value of {@code wallet_withdrawal_reference_seq}: "WDR" and 7 digits, e.g. WDR0000012. */
    public static String referenceNumberOf(long sequenceValue) {
        if (sequenceValue < 1) {
            throw new IllegalArgumentException("A reference sequence value starts at 1, not " + sequenceValue);
        }
        return REFERENCE_PREFIX + String.format(Locale.ROOT, "%07d", sequenceValue);
    }

    /**
     * Finance takes it to the bank (REQUESTED to PROCESSING). From now on it can't be cancelled.
     *
     * @throws IllegalStateException when it is not REQUESTED, or {@code adminId} asked for it
     */
    public void startProcessing(UUID adminId, Instant at) {
        requireStatus(WithdrawalStatus.REQUESTED, "taken to the bank");
        requireNotRequester(adminId, "take it to the bank");
        this.status = WithdrawalStatus.PROCESSING;
        this.processingByAdminId = adminId;
        this.processingAt = Objects.requireNonNull(at, "at");
    }

    /**
     * The bank paid it (PROCESSING to PAID), with the bank's reference.
     *
     * @param utr the bank's reference, already cleaned by the service (upper case letters and digits)
     * @throws IllegalStateException when it is not PROCESSING, or {@code adminId} asked for it
     */
    public void markPaid(UUID adminId, String utr, Instant at) {
        requireStatus(WithdrawalStatus.PROCESSING, "marked paid");
        requireNotRequester(adminId, "mark it paid");
        if (utr == null || utr.isBlank()) {
            throw new IllegalArgumentException("A paid withdrawal needs the bank's reference (UTR)");
        }
        this.status = WithdrawalStatus.PAID;
        this.paidByAdminId = adminId;
        this.paidAt = Objects.requireNonNull(at, "at");
        this.utr = utr;
    }

    /**
     * The bank could not pay it (PROCESSING to FAILED). The whole amount goes back to Available.
     *
     * @throws IllegalStateException when it is not PROCESSING, or {@code adminId} asked for it
     */
    public void markFailed(UUID adminId, String reason, Instant at) {
        requireStatus(WithdrawalStatus.PROCESSING, "marked failed");
        requireNotRequester(adminId, "mark it failed");
        close(WithdrawalStatus.FAILED, adminId, requireReason(reason), at);
    }

    /**
     * The bank sent the money back after it was paid (PAID to RETURNED). The whole amount goes back to Available; the
     * UTR and the payment stay on the row.
     *
     * @throws IllegalStateException when it is not PAID, or {@code adminId} asked for it
     */
    public void markReturned(UUID adminId, String reason, Instant at) {
        requireStatus(WithdrawalStatus.PAID, "marked returned");
        requireNotRequester(adminId, "mark it returned");
        close(WithdrawalStatus.RETURNED, adminId, requireReason(reason), at);
    }

    /**
     * Finance refuses it before taking it to the bank (REQUESTED to REJECTED). The whole amount goes back to Available.
     *
     * @throws IllegalStateException when it is not REQUESTED, or {@code adminId} asked for it
     */
    public void reject(UUID adminId, String reason, Instant at) {
        requireStatus(WithdrawalStatus.REQUESTED, "rejected");
        requireNotRequester(adminId, "reject it");
        close(WithdrawalStatus.REJECTED, adminId, requireReason(reason), at);
    }

    /**
     * Withdraws the request before finance takes it to the bank (REQUESTED to CANCELLED). Anyone allowed to ask for a
     * withdrawal may cancel it, the admin who asked for it included. The whole amount goes back to Available.
     *
     * @param reason optional; {@code null} when none was given
     * @throws IllegalStateException when it is not REQUESTED
     */
    public void cancel(UUID adminId, String reason, Instant at) {
        requireStatus(WithdrawalStatus.REQUESTED, "cancelled");
        Objects.requireNonNull(adminId, "adminId");
        if (reason != null && (reason.isBlank() || reason.length() > REASON_MAX_LENGTH)) {
            throw new IllegalArgumentException("A cancel reason is left out or 1 to " + REASON_MAX_LENGTH
                    + " characters");
        }
        close(WithdrawalStatus.CANCELLED, adminId, reason, at);
    }

    private void close(WithdrawalStatus closedStatus, UUID adminId, String reason, Instant at) {
        this.status = closedStatus;
        this.closedByAdminId = adminId;
        this.closedAt = Objects.requireNonNull(at, "at");
        this.closeReason = reason;
    }

    private void requireStatus(WithdrawalStatus expected, String action) {
        if (status != expected) {
            throw new IllegalStateException("Withdrawal " + referenceNumber + " is " + status + ", so it can't be "
                    + action + "; only a " + expected + " one can.");
        }
    }

    private void requireNotRequester(UUID adminId, String action) {
        Objects.requireNonNull(adminId, "adminId");
        if (adminId.equals(requestedByAdminId)) {
            throw new IllegalStateException("The admin who asked for withdrawal " + referenceNumber
                    + " can't " + action + ": another admin must.");
        }
    }

    private static String requireReason(String reason) {
        if (reason == null || reason.isBlank() || reason.length() > REASON_MAX_LENGTH) {
            throw new IllegalArgumentException("A reason of 1 to " + REASON_MAX_LENGTH + " characters is required");
        }
        return reason;
    }
}
