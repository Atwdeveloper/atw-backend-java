package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Corrects a day that was already credited (plan §18 AS, step 2a; TRD TR-PAY-01, spec §0.4, §9.5). Attendance hands
 * payroll the day's corrected facts, the same {@link PayrollIngestionRequest} it sends for crediting, possibly an
 * {@link PayrollIngestionRequest.DayKind#ABSENT absence}, and payroll posts the difference.
 *
 * <p><b>How a correction is worked out.</b> A saved credit is never changed. Each of the day's credits whose amounts
 * change gets a new CORRECTION credit that references it, whose amounts are what the day should pay minus what is
 * already posted for that credit (the original and its earlier corrections), line by line. "What the day should pay"
 * re-runs the engine with exactly the inputs the original saved (settings, month days, pay rate, age, minimum wage,
 * eligibility, the month totals at the time, the statutory law and the locked pay terms); only the corrected facts
 * differ. So a later pay rate rise never reaches a corrected day (Q4). Before that, the original's own facts are run
 * again and must give back exactly what was saved; when they don't, nothing is corrected (TR-CC-03).</p>
 *
 * <p><b>What it never does.</b> It never corrects a forfeited credit (an unpaid trial that wasn't passed), never
 * re-decides a trial, never makes a credit type the day doesn't have yet (the normal crediting does, see
 * {@link CorrectionPreview#newCreditTypes()}), and takes and refunds no deductions.</p>
 *
 * <p><b>Two steps.</b> {@link #previewCorrection} shows what would be posted, with a fingerprint of it, for the admin
 * who reviews the change; {@link #correctDay} posts it once the change is approved, and only when it would still post
 * exactly what was reviewed. {@link #findPosted} reads back what was posted for an approval (step 2a-2: a retried
 * approve answers with it, plan §18 AS-58).</p>
 */
public interface PayrollCorrectionService {

    /**
     * What correcting the day to these facts would post; writes nothing and takes no lock. Runs in the caller's
     * transaction, or a read-only one of its own. The answer can change before it is posted (a month release, another
     * correction of the day, the worker's statutory totals for the month); {@link #correctDay} works it out again under
     * its locks and compares the fingerprints.
     *
     * @param corrected the day as it should have been
     * @return the corrections, the new credit types the day would need, the credits left as they are, and the
     *         fingerprint to give back to {@link #correctDay}
     * @throws BusinessRuleException    when the day has no credit, its pay terms or statutory rules changed after it
     *                                  was paid, a saved credit can't be worked out again exactly, or the corrected
     *                                  facts can't be worked out
     * @throws IllegalArgumentException for facts that can't happen (an absence on a Salary week-off) or that belong to
     *                                  another worker, company or vacancy type than the day's credits
     */
    CorrectionPreview previewCorrection(PayrollIngestionRequest corrected);

    /**
     * Posts the correction (in the caller's transaction, READ COMMITTED). It should be the transaction that records the
     * approval, so the two commit or roll back together, and it must be READ COMMITTED (the database default): the
     * months and totals are read under locks that a month's release also takes, and an older snapshot could miss a
     * release that committed while the correction waited.
     *
     * <p>Idempotent per approval: when {@link CorrectionMeta#attendanceApprovalId()} was already posted, nothing is
     * written and the first posting's ids come back with {@code alreadyPosted}. The header is written even when no
     * credit changes, so every approved correction leaves its audit record.</p>
     *
     * @param corrected the day as it should have been
     * @param meta      who asked and approved, why, and the fingerprint of the preview they reviewed
     * @throws ConflictException        when the amounts changed since the preview (another fingerprint): nothing is
     *                                  written; preview again
     * @throws BusinessRuleException    for the same reasons as {@link #previewCorrection}
     * @throws IllegalArgumentException as {@link #previewCorrection}; also for an invalid meta (a blank reason, a
     *                                  malformed fingerprint, a self-approval by two admins) or an approval that
     *                                  already posted another day
     * @throws IllegalStateException    inside a REPEATABLE READ or SERIALIZABLE transaction, before any lock
     */
    CorrectionResult correctDay(PayrollIngestionRequest corrected, CorrectionMeta meta);

    /** The posted corrections of these attendance approvals, by approval id (one query for the headers, one for their
     *  credits); an approval with no posted correction is missing from the map. Read-only. */
    Map<UUID, PostedCorrection> findPosted(Collection<UUID> attendanceApprovalIds);
}
