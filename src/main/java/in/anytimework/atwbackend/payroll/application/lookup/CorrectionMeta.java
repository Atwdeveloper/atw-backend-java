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
 */
public record CorrectionMeta(UUID attendanceApprovalId, String reason, UUID requestedByAdminId,
                             UUID approvedByAdminId, boolean selfApproved, String expectedFingerprint) {

    /** @throws NullPointerException when the approval, the reason or the fingerprint is missing (its name is said) */
    public CorrectionMeta {
        Objects.requireNonNull(attendanceApprovalId, "attendanceApprovalId");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(expectedFingerprint, "expectedFingerprint");
    }
}
