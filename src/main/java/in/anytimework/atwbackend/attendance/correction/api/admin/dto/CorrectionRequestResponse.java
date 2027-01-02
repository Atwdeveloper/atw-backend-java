package in.anytimework.atwbackend.attendance.correction.api.admin.dto;

import in.anytimework.atwbackend.attendance.correction.application.CorrectionRequestView;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.CorrectionFacts;
import in.anytimework.atwbackend.payroll.application.lookup.PostedCorrection;
import in.anytimework.atwbackend.payroll.application.lookup.PostedCorrectionCredit;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

@Schema(description = "A correction request's details (CORRECTION only): what the maker asked for and why, the day as "
        + "it was, the amounts of the preview the maker reviewed, and - once approved - what payroll posted. Approve "
        + "it with the fingerprint of a fresh preview (GET /api/v1/admin/attendance/approvals/{approvalId}/"
        + "correction-preview), not this stored one.")
public record CorrectionRequestResponse(
        @Schema(description = "Why the maker asked for the correction.") String reason,
        @Schema(description = "The facts asked for. `status` is left out: it is worked out when the correction is "
                + "approved (an absence is excused when approved leave covers the day).")
        CorrectionFactsResponse corrected,
        @Schema(description = "The day's facts before the correction.") CorrectionFactsResponse prior,
        @Schema(description = "The change in gross pay the maker's preview showed (6 decimals; either sign).")
        BigDecimal previewGrossChange,
        @Schema(description = "The change in net pay the maker's preview showed (6 decimals; either sign).")
        BigDecimal previewNetChange,
        @Schema(description = "The fingerprint of the preview the maker reviewed. The approver sends the fingerprint "
                + "of their own, fresh preview.")
        String previewFingerprint,
        @Schema(description = "How old the corrected day is: whole days from its date to today (India time).")
        long dayAgeDays,
        @Schema(nullable = true, description = "Once approved: what payroll posted. Left out while the request waits, "
                + "and for a rejected, cancelled or replaced one.")
        PostedCorrectionResponse posted
) {

    /** The response for a correction request's view; null when there is none (any other subject). */
    public static CorrectionRequestResponse from(CorrectionRequestView v) {
        if (v == null) {
            return null;
        }
        return new CorrectionRequestResponse(v.reason(), CorrectionFactsResponse.from(v.corrected()),
                CorrectionFactsResponse.from(v.prior()), v.previewGrossChange(), v.previewNetChange(),
                v.previewFingerprint(), v.dayAgeDays(), PostedCorrectionResponse.from(v.posted()));
    }

    @Schema(description = "One side of a correction: the day's facts before it, or the facts it asks for.")
    public record CorrectionFactsResponse(
            @Schema(nullable = true, description = "The day's status (prior facts only).") AttendanceStatus status,
            @Schema(nullable = true, description = "Left out for an absence or an unworked week-off.")
            Instant checkInAt,
            @Schema(nullable = true, description = "Left out for an absence or an unworked week-off.")
            Instant checkOutAt,
            @Schema(nullable = true, description = "PIECE_RATE only: the units. In the corrected facts, left out when "
                    + "the day's approved units are kept.")
            BigDecimal units,
            @Schema(nullable = true, description = "Prior facts: the overtime minutes the day paid. Corrected facts: "
                    + "the approved overtime minutes asked for in Manual overtime mode (left out in Auto mode, where "
                    + "the times decide them).")
            Integer overtimeMinutes,
            @Schema(description = "Whether the day is (prior) or becomes (corrected) a day not worked.") boolean absent
    ) {

        static CorrectionFactsResponse from(CorrectionFacts f) {
            if (f == null) {
                return null;
            }
            return new CorrectionFactsResponse(f.status(), f.checkInAt(), f.checkOutAt(), f.units(),
                    f.overtimeMinutes(), f.absent());
        }
    }

    @Schema(description = "A correction payroll posted: its audit record and the CORRECTION credits it made.")
    public record PostedCorrectionResponse(
            UUID payrollCorrectionId,
            UUID attendanceApprovalId,
            Instant postedAt,
            @Schema(description = "True when the maker approved it at submit, because no other admin could.")
            boolean selfApproved,
            @Schema(nullable = true, description = "What changed, as shown on the pay slip, for example "
                    + "\"Check-out 17:00 → 18:00; overtime 0 → 60 min\".")
            String changeSummary,
            @Schema(description = "The CORRECTION credits, oldest payroll month first; empty when no pay changed.")
            List<PostedCorrectionCreditResponse> credits,
            @Schema(description = "The credits' total gross change (6 decimals; either sign).") BigDecimal grossChange,
            @Schema(description = "The credits' total net change (6 decimals; either sign).") BigDecimal netChange
    ) {

        static PostedCorrectionResponse from(PostedCorrection p) {
            if (p == null) {
                return null;
            }
            return new PostedCorrectionResponse(p.payrollCorrectionId(), p.attendanceApprovalId(), p.postedAt(),
                    p.selfApproved(), p.changeSummary(),
                    p.credits().stream().map(PostedCorrectionCreditResponse::from).toList(), p.grossChange(),
                    p.netChange());
        }
    }

    @Schema(description = "One CORRECTION credit: the difference made to one of the day's credits.")
    public record PostedCorrectionCreditResponse(
            UUID creditId,
            @Schema(description = "The day's credit it corrects.") UUID correctsCreditId,
            @Schema(description = "That credit's type, for example DAY, SALARY_DAY or OVERTIME.")
            String correctedCreditType,
            @Schema(description = "The month it is paid in: the corrected credit's month while that isn't released, "
                    + "else a later one.", example = "2026-12")
            YearMonth payrollMonth,
            @Schema(description = "HELD, PENDING, RELEASED or FORFEITED.") String status,
            @Schema(nullable = true, description = "AT_ONCE, MONTH_RELEASE or EXIT; left out until released.")
            String releaseKind,
            @Schema(description = "The change in gross pay (6 decimals; either sign).") BigDecimal grossChange,
            @Schema(description = "The change in net pay (6 decimals; either sign).") BigDecimal netChange,
            @Schema(description = "True for a released correction that takes money back: money to recover from the "
                    + "worker.")
            boolean toRecover
    ) {

        static PostedCorrectionCreditResponse from(PostedCorrectionCredit c) {
            return new PostedCorrectionCreditResponse(c.creditId(), c.correctsCreditId(), c.correctedCreditType(),
                    c.payrollMonth(), c.status(), c.releaseKind(), c.grossChange(), c.netChange(), c.toRecover());
        }
    }
}
