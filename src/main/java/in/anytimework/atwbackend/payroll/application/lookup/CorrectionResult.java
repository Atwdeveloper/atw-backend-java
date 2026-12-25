package in.anytimework.atwbackend.payroll.application.lookup;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * What {@link PayrollCorrectionService#correctDay} did (plan §18 AS).
 *
 * @param payrollCorrectionId the correction's header: written even when no credit changed (the audit of the approval)
 * @param alreadyPosted       {@code true} when this approval had already been posted: nothing was written now, and
 *                            the ids are those of the first posting
 * @param correctionCreditIds the CORRECTION credits posted under the header (may be empty: no credit changed)
 * @param posted              what was posted, exactly as previewed; {@code null} when {@code alreadyPosted}
 */
public record CorrectionResult(UUID payrollCorrectionId, boolean alreadyPosted, List<UUID> correctionCreditIds,
                               CorrectionPreview posted) {

    /**
     * @throws NullPointerException     when the header id or the credit ids are missing
     * @throws IllegalArgumentException when {@code posted} is given for a repeat, or missing for a new posting
     */
    public CorrectionResult {
        Objects.requireNonNull(payrollCorrectionId, "payrollCorrectionId");
        correctionCreditIds = List.copyOf(correctionCreditIds);
        if (alreadyPosted == (posted != null)) {
            throw new IllegalArgumentException("A repeat carries no preview and a new posting always does");
        }
    }
}
