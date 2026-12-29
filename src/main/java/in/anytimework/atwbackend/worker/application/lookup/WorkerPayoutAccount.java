package in.anytimework.atwbackend.worker.application.lookup;

import in.anytimework.atwbackend.shared.security.PiiMasking;

import java.time.Instant;
import java.util.UUID;

/**
 * Where a worker's pay goes: their bank row, decrypted, for the wallet's withdrawals (wallet build D5), which copy it
 * onto a withdrawal when it is requested. Returned as the real values, not masked: masking is each module's own
 * API-boundary concern (the same reasoning as {@link WorkerStatutorySummary}), and the wallet masks what it shows
 * unless the admin holds {@code workers.view_bank_details}. {@link #toString()} masks the details, so this record
 * never puts them in a log.
 *
 * <p>Any field but {@code workerId} may be {@code null}, even on a verified row: a bank row can be saved half filled,
 * so a caller that needs a full account checks each field itself.</p>
 *
 * @param verified   whether the details were checked with the bank since they last changed (a change clears it)
 * @param verifiedAt when they were checked; {@code null} while not verified
 */
public record WorkerPayoutAccount(UUID workerId, String accountHolderName, String bankName, String accountNumber,
                                  String ifscCode, boolean verified, Instant verifiedAt) {

    /**
     * The record with its details masked as the worker bank screen masks them for an admin without
     * {@code workers.view_bank_details}: the holder name, bank name and account number show only their last 4
     * characters, the IFSC only its first 2 and last 2.
     */
    @Override
    public String toString() {
        return "WorkerPayoutAccount[workerId=" + workerId
                + ", accountHolderName=" + PiiMasking.maskTail(accountHolderName)
                + ", bankName=" + PiiMasking.maskTail(bankName)
                + ", accountNumber=" + PiiMasking.maskTail(accountNumber)
                + ", ifscCode=" + PiiMasking.maskMiddle(ifscCode, 2, 2)
                + ", verified=" + verified
                + ", verifiedAt=" + verifiedAt + "]";
    }
}
