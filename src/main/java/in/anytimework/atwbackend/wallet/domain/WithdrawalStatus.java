package in.anytimework.atwbackend.wallet.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * Where a withdrawal stands (wallet v1, build spec D8; table {@code wallet_withdrawal}, V99). The only moves are:
 *
 * <pre>
 * REQUESTED  -&gt; PROCESSING | REJECTED | CANCELLED
 * PROCESSING -&gt; PAID | FAILED
 * PAID       -&gt; RETURNED
 * </pre>
 *
 * <p>REQUESTED, PROCESSING and PAID take the amount out of Available and count towards the month's free withdrawals.
 * FAILED, RETURNED, REJECTED and CANCELLED give the whole amount back, charge included.</p>
 *
 * <p><b>Stored contract.</b> The names are saved in {@code wallet_withdrawal.status} (its CHECKs and the
 * open-per-worker index name them) and sent in {@code WithdrawalStatusChangedEvent}: never rename a value without
 * migrating the rows.</p>
 */
public enum WithdrawalStatus {

    /** Asked for and waiting for finance. It can be taken to the bank, rejected or cancelled. */
    REQUESTED("Requested", true, true),

    /** Finance has taken it to the bank. It can no longer be cancelled, so it is never paid twice. */
    PROCESSING("Processing", true, true),

    /** The bank paid it; the UTR is recorded. Final, unless the bank sends the money back. */
    PAID("Paid", false, true),

    /** The bank could not pay it (from PROCESSING). The whole amount goes back to Available. Final. */
    FAILED("Failed", false, false),

    /** The bank sent the money back after it was paid (from PAID). The whole amount goes back to Available. Final. */
    RETURNED("Returned", false, false),

    /** Finance refused it before taking it to the bank. The whole amount goes back to Available. Final. */
    REJECTED("Rejected", false, false),

    /** Withdrawn before finance took it to the bank. The whole amount goes back to Available. Final. */
    CANCELLED("Cancelled", false, false);

    private final String label;
    private final boolean open;
    private final boolean countsAgainstBalance;

    WithdrawalStatus(String label, boolean open, boolean countsAgainstBalance) {
        this.label = label;
        this.open = open;
        this.countsAgainstBalance = countsAgainstBalance;
    }

    /** The status in plain words for messages, for example "Cancelled". */
    public String label() {
        return label;
    }

    /** REQUESTED or PROCESSING: still on its way. A worker has at most one open withdrawal. */
    public boolean isOpen() {
        return open;
    }

    /**
     * REQUESTED, PROCESSING or PAID: its amount is out of Available, and it counts towards the month's free
     * withdrawals.
     */
    public boolean countsAgainstBalance() {
        return countsAgainstBalance;
    }

    /** The open statuses (REQUESTED and PROCESSING), as a new set the caller may keep. */
    public static Set<WithdrawalStatus> openStatuses() {
        EnumSet<WithdrawalStatus> statuses = EnumSet.noneOf(WithdrawalStatus.class);
        for (WithdrawalStatus status : values()) {
            if (status.isOpen()) {
                statuses.add(status);
            }
        }
        return statuses;
    }
}
