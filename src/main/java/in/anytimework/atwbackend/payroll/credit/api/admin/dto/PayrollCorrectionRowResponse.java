package in.anytimework.atwbackend.payroll.credit.api.admin.dto;

import in.anytimework.atwbackend.payroll.credit.application.PayrollCorrectionRowView;
import in.anytimework.atwbackend.payroll.credit.domain.CorrectionSource;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

/**
 * One row of the corrections list (see {@link PayrollCorrectionRowView}, plan §18 AS-65): one posted correction in
 * one payroll month, with its correction credits of that month summed. A late government notice's arrears
 * ({@code source} LATE_NOTICE, step 2a-3) have no maker, checker or approval: those fields are left out.
 */
public record PayrollCorrectionRowResponse(
        @Schema(description = "The correction (its header). Its credits are on the credits list "
                + "(vacancyApplicationId, creditTypes=CORRECTION, the work date); open one for the full chain.")
        UUID payrollCorrectionId,
        @Schema(description = "What asked for the correction: ATTENDANCE (an approved attendance correction) or "
                + "LATE_NOTICE (a late government notice's arrears, posted by payroll itself: no maker, checker or "
                + "approval).", example = "ATTENDANCE")
        CorrectionSource source,
        @Schema(description = "LATE_NOTICE only: the late notice (statutory version) the arrears are for, as on "
                + "GET /api/v1/admin/payroll/late-notices. Empty for ATTENDANCE.", nullable = true)
        UUID statutoryCategoryVersionId,
        @Schema(description = "The month this row's correction credits are paid in (yyyy-MM).", example = "2026-12")
        YearMonth payrollMonth,
        UUID companyId,
        @Schema(description = "The corrected assignment.")
        UUID vacancyApplicationId,
        UUID workerId,
        @Schema(description = "The corrected day.")
        LocalDate workDate,
        @Schema(description = "Why the day was corrected, as the maker wrote it (LATE_NOTICE: the notice and its "
                + "reason).")
        String reason,
        @Schema(description = "What changed, as attendance wrote it (times in IST), e.g. \"Check-out 17:00 → 18:00\" "
                + "(LATE_NOTICE: the rate changes, e.g. \"Arrears: Employee ESIC 0.75% → 1.00% from 01-Apr-2026\").",
                nullable = true)
        String changeSummary,
        @Schema(description = "The admin who asked for the correction (the maker); empty when that admin was "
                + "deleted, and for LATE_NOTICE.", nullable = true)
        UUID requestedByAdminId,
        @Schema(description = "The maker, for display (\"Unknown admin\" when no longer found).", nullable = true)
        ActorRef requestedBy,
        @Schema(description = "The admin who approved it (the checker; the maker too for a self-approval). Empty for "
                + "LATE_NOTICE.", nullable = true)
        UUID approvedByAdminId,
        @Schema(description = "The checker, for display (\"Unknown admin\" when no longer found).", nullable = true)
        ActorRef approvedBy,
        @Schema(description = "True when the maker approved it themselves when submitting (allowed only when no "
                + "other admin could approve and the change was small).")
        boolean selfApproved,
        @Schema(description = "When the correction was posted.")
        Instant postedAt,
        @Schema(description = "The status of this row's credits, which they share (a correction's credits of one "
                + "month are released, held or forfeited together): PENDING or RELEASED are payable and on the pay "
                + "slip; HELD is an unpaid trial's, not payable until the trial's release; FORFEITED means the trial "
                + "failed and it is never paid. Left out if they ever didn't share one.", nullable = true,
                example = "RELEASED")
        PayrollCreditStatus status,
        @Schema(description = "How many of the correction's credits are paid in this month (any status).")
        int creditCount,
        @Schema(description = "The change in gross over those credits (either sign, 6 decimals).",
                example = "100.000000")
        BigDecimal grossChange,
        @Schema(description = "The change in net over those credits (either sign, 6 decimals).",
                example = "88.000000")
        BigDecimal netChange,
        @Schema(description = "Pay already released that is owed back: the net of those credits that are RELEASED "
                + "and below zero, as a positive amount; 0 when none. It is already inside the released totals, so it "
                + "already lowers what the worker can withdraw (wallet v1).", example = "0.000000")
        BigDecimal toRecover
) {
    public static PayrollCorrectionRowResponse from(PayrollCorrectionRowView v) {
        return new PayrollCorrectionRowResponse(v.payrollCorrectionId(), v.source(), v.statutoryCategoryVersionId(),
                v.payrollMonth(), v.companyId(), v.vacancyApplicationId(), v.workerId(), v.workDate(), v.reason(),
                v.changeSummary(), v.requestedByAdminId(), v.requestedBy(), v.approvedByAdminId(), v.approvedBy(),
                v.selfApproved(), v.postedAt(), v.status(), v.creditCount(), v.grossChange(), v.netChange(),
                v.toRecover());
    }
}
