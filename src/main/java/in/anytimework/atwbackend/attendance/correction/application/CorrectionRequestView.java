package in.anytimework.atwbackend.attendance.correction.application;

import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.CorrectionFacts;
import in.anytimework.atwbackend.payroll.application.lookup.PostedCorrection;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * What the approvals queue shows about one correction request (payroll redesign step 2a-2, plan §18 AS-19, AS-56,
 * AS-58): the maker's reason, the facts it asks for next to the day's facts before it, and the amounts of the preview
 * the maker reviewed, all stored on the request, so a page of the queue shows amounts without running payroll's engine
 * for each row. The checker reviews a fresh preview before approving ({@code AttendanceCorrectionService
 * #previewForChecker}).
 *
 * @param reason             why the maker asked for the correction
 * @param corrected          the facts asked for; {@code status} is null (worked out at approval, AS-52)
 * @param prior              the day's facts before the correction (the audit, AS-59)
 * @param previewGrossChange the gross change of the preview the maker reviewed (scale 6)
 * @param previewNetChange   the net change of that preview (scale 6)
 * @param previewFingerprint the fingerprint of that preview (AS-56)
 * @param dayAgeDays         how old the corrected day is: whole days from its date to today, in IST (AS-19)
 * @param posted             once approved, what payroll posted, read back from payroll (AS-58); null while the request
 *                           waits, and for a rejected, cancelled or replaced one
 */
public record CorrectionRequestView(
        String reason,
        CorrectionFacts corrected,
        CorrectionFacts prior,
        BigDecimal previewGrossChange,
        BigDecimal previewNetChange,
        String previewFingerprint,
        long dayAgeDays,
        PostedCorrection posted
) {

    /** The view of a correction request, with its day's age and what payroll posted for it (null if nothing yet). */
    public static CorrectionRequestView of(AttendanceApproval request, long dayAgeDays, PostedCorrection posted) {
        if (!Objects.requireNonNull(request, "request").isCorrection()) {
            throw new IllegalArgumentException("Only a correction request has a correction view, not "
                    + request.getSubject());
        }
        return new CorrectionRequestView(request.getRequestReason(), request.correctedFacts(), request.priorFacts(),
                request.getPreviewGrossChange(), request.getPreviewNetChange(), request.getPreviewFingerprint(),
                dayAgeDays, posted);
    }
}
