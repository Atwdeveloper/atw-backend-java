package in.anytimework.atwbackend.payroll.application.lookup;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A correction payroll posted for an attendance approval ({@link PayrollCorrectionService#findPosted}, plan §18 AS,
 * AS-58): its header and its CORRECTION credits, read back for a retried approve and the approvals queue.
 *
 * @param payrollCorrectionId  the correction's header ({@code payroll_correction})
 * @param attendanceApprovalId the attendance approval it was posted for
 * @param postedAt             when it was posted (the header's creation time)
 * @param selfApproved         whether the maker approved it themselves
 * @param changeSummary        the text of what changed that attendance wrote (plan §18 AS-61); {@code null} when the
 *                             posting had none
 * @param credits              the CORRECTION credits posted under the header, oldest payroll month first; empty when
 *                             no credit changed (the header is still the audit record of the approval)
 * @param grossChange          the sum of the credits' gross changes, at scale 6 (0 when there is no credit)
 * @param netChange            the sum of the credits' net changes, at scale 6 (0 when there is no credit)
 */
public record PostedCorrection(UUID payrollCorrectionId, UUID attendanceApprovalId, Instant postedAt,
                               boolean selfApproved, String changeSummary, List<PostedCorrectionCredit> credits,
                               BigDecimal grossChange, BigDecimal netChange) {

    /** Zero at the scale payroll stores money. */
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(6);

    /** @throws NullPointerException when an id, the time, the credits or an amount is missing (its name is said) */
    public PostedCorrection {
        Objects.requireNonNull(payrollCorrectionId, "payrollCorrectionId");
        Objects.requireNonNull(attendanceApprovalId, "attendanceApprovalId");
        Objects.requireNonNull(postedAt, "postedAt");
        credits = List.copyOf(credits);
        Objects.requireNonNull(grossChange, "grossChange");
        Objects.requireNonNull(netChange, "netChange");
    }

    /** The header with its credits; the gross and net changes are the sums over the credits. */
    public static PostedCorrection of(UUID payrollCorrectionId, UUID attendanceApprovalId, Instant postedAt,
                                      boolean selfApproved, String changeSummary,
                                      List<PostedCorrectionCredit> credits) {
        BigDecimal gross = credits.stream().map(PostedCorrectionCredit::grossChange).reduce(ZERO, BigDecimal::add);
        BigDecimal net = credits.stream().map(PostedCorrectionCredit::netChange).reduce(ZERO, BigDecimal::add);
        return new PostedCorrection(payrollCorrectionId, attendanceApprovalId, postedAt, selfApproved, changeSummary,
                credits, gross, net);
    }
}
