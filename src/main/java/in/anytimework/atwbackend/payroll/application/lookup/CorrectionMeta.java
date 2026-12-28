package in.anytimework.atwbackend.payroll.application.lookup;

import java.util.Objects;
import java.util.UUID;

/**
 * Who asked for a correction, who approved it, why, and what they reviewed (plan §18 AS;
 * {@link PayrollCorrectionService#correctDay}). Payroll keeps it on the correction's header
 * ({@code payroll_correction}), the audit record of the change.
 *
 * <p>The attendance approval is the correction's natural key: one correction per approval, so posting the same
 * approval again (a retry, or two requests racing) finds the first one and writes nothing.</p>
 *
 * @param attendanceApprovalId the attendance approval that decided the change (required)
 * @param reason               why the day was corrected, as the maker wrote it (required; not blank, at most 500
 *                             characters once trimmed)
 * @param requestedByAdminId   the maker: the admin who asked for the change ({@code null} when no admin did)
 * @param approvedByAdminId    the checker: the admin who approved it ({@code null} when no admin did)
 * @param selfApproved         whether the maker approved it themselves; then maker and checker must be the same
 *                             admin
 * @param expectedFingerprint  the {@link CorrectionPreview#fingerprint() fingerprint} of the preview the checker
 *                             reviewed (required): the correction is posted only if it would still post exactly that
 * @param changeSummary        a short text of what changed, as attendance writes it (plan §18 AS-61), e.g.
 *                             "Check-out 17:00 → 18:00; overtime 0 → 60 min" (times in IST); saved on the header
 *                             ({@code payroll_correction.change_summary}) for the pay slip and the corrections list.
 *                             Optional: {@code null} (or blank) saves none; a longer text than
 *                             {@value #CHANGE_SUMMARY_MAX_LENGTH} characters is cut to that length, ending with "…"
 */
public record CorrectionMeta(UUID attendanceApprovalId, String reason, UUID requestedByAdminId,
                             UUID approvedByAdminId, boolean selfApproved, String expectedFingerprint,
                             String changeSummary) {

    /** The longest change summary the header keeps ({@code payroll_correction.change_summary}, VARCHAR(500)). */
    public static final int CHANGE_SUMMARY_MAX_LENGTH = 500;

    /**
     * Checks the required parts and fits the change summary (a blank one becomes {@code null}; a longer one is cut to
     * {@value #CHANGE_SUMMARY_MAX_LENGTH} characters, the last one "…").
     *
     * @throws NullPointerException when the approval, the reason or the fingerprint is missing (its name is said)
     */
    public CorrectionMeta {
        Objects.requireNonNull(attendanceApprovalId, "attendanceApprovalId");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(expectedFingerprint, "expectedFingerprint");
        if (changeSummary != null) {
            changeSummary = changeSummary.strip();
            if (changeSummary.isEmpty()) {
                changeSummary = null;
            } else if (changeSummary.length() > CHANGE_SUMMARY_MAX_LENGTH) {
                changeSummary = changeSummary.substring(0, CHANGE_SUMMARY_MAX_LENGTH - 1) + "…";
            }
        }
    }

    /** The same without a change summary (a posting that has no text of what changed, and step 2a-1's callers). */
    public CorrectionMeta(UUID attendanceApprovalId, String reason, UUID requestedByAdminId, UUID approvedByAdminId,
                          boolean selfApproved, String expectedFingerprint) {
        this(attendanceApprovalId, reason, requestedByAdminId, approvedByAdminId, selfApproved, expectedFingerprint,
                null);
    }
}
