package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.credit.domain.CorrectionSource;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.CorrectionRow;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;
import java.util.UUID;

/**
 * One row of the corrections list (plan §18 AS-65): one posted correction (its {@code payroll_correction} header) in
 * one payroll month, with its correction credits of that month summed. A header's credits can be paid in different
 * months (each correction goes into its own original's month, or the first later one not released, AS-6; a held one
 * moves at its trial's release, AS-27), and then the header has a row in each. Amounts are the exact 6-decimal sums
 * of signed changes, as on the credits list (never rounded: these are not a worker's month figures).
 *
 * <p>A late government notice's arrears (source LATE_NOTICE, step 2a-3) are corrections too, one header per
 * (notice, assignment, day): payroll posts them itself, so they have no maker, checker or approval.</p>
 *
 * @param payrollCorrectionId  the correction header (open a credit of it for the full chain)
 * @param source               what asked for the correction: ATTENDANCE (an approved attendance correction) or
 *                             LATE_NOTICE (a late government notice's arrears)
 * @param statutoryCategoryVersionId the late notice (statutory version) the arrears are for; empty for ATTENDANCE
 * @param payrollMonth         the month this row's correction credits are paid in
 * @param companyId            the company of the corrected assignment
 * @param vacancyApplicationId the corrected assignment
 * @param workerId             the assignment's worker
 * @param workDate             the corrected day
 * @param reason               why the day was corrected, as the maker wrote it (LATE_NOTICE: the notice and its
 *                             reason)
 * @param changeSummary        what changed, as attendance wrote it (times in IST; LATE_NOTICE: the rate changes);
 *                             empty for a header written without one
 * @param requestedByAdminId   the maker (empty when that admin was deleted, and for LATE_NOTICE)
 * @param requestedBy          the maker, resolved for display; empty when {@code requestedByAdminId} is
 * @param approvedByAdminId    the checker (the maker too for a self-approval; empty for LATE_NOTICE)
 * @param approvedBy           the checker, resolved for display; empty when {@code approvedByAdminId} is
 * @param selfApproved         the maker approved it themselves when submitting (allowed only when no other admin
 *                             could approve and the change was small, plan §18 AS-55)
 * @param postedAt             when the correction was posted
 * @param status               the status of the row's credits, which they share (a header's credits of one month are
 *                             released, held or forfeited together): PENDING or RELEASED (payable, on the pay slip),
 *                             HELD (an unpaid trial's, not payable yet) or FORFEITED (the trial failed: never paid);
 *                             empty if they ever didn't share one
 * @param creditCount          how many of the header's correction credits are paid in this month (any status)
 * @param grossChange          the change in gross over those credits (either sign)
 * @param netChange            the change in net over those credits (either sign)
 * @param toRecover            the sum of the net of those credits that are RELEASED and below zero, as a positive
 *                             amount; 0 when none (plan §18 AS-10)
 */
public record PayrollCorrectionRowView(
        UUID payrollCorrectionId,
        CorrectionSource source,
        UUID statutoryCategoryVersionId,
        YearMonth payrollMonth,
        UUID companyId,
        UUID vacancyApplicationId,
        UUID workerId,
        LocalDate workDate,
        String reason,
        String changeSummary,
        UUID requestedByAdminId,
        ActorRef requestedBy,
        UUID approvedByAdminId,
        ActorRef approvedBy,
        boolean selfApproved,
        Instant postedAt,
        PayrollCreditStatus status,
        int creditCount,
        BigDecimal grossChange,
        BigDecimal netChange,
        BigDecimal toRecover
) {

    /**
     * The view of one row of {@code PayrollCreditRepository#findCorrectionRows}, its admins named from
     * {@code namesById} (one batched lookup for the whole page).
     */
    static PayrollCorrectionRowView from(CorrectionRow row, Map<UUID, String> namesById) {
        return new PayrollCorrectionRowView(row.getPayrollCorrectionId(), row.getSource(),
                row.getStatutoryCategoryVersionId(), YearMonth.from(row.getPayrollMonth()), row.getCompanyId(),
                row.getVacancyApplicationId(), row.getWorkerId(), row.getWorkDate(),
                row.getReason(), row.getChangeSummary(), row.getRequestedByAdminId(),
                actor(row.getRequestedByAdminId(), namesById), row.getApprovedByAdminId(),
                actor(row.getApprovedByAdminId(), namesById), Boolean.TRUE.equals(row.getSelfApproved()),
                row.getPostedAt(), row.getStatus(),
                row.getCreditCount() == null ? 0 : Math.toIntExact(row.getCreditCount()),
                row.getGrossChange(), row.getNetChange(),
                row.getToRecover() == null ? BigDecimal.ZERO : row.getToRecover());
    }

    /**
     * An admin resolved for display, the way the attendance decisions show their maker: empty when there is no id (the
     * admin was deleted), else the admin's name, or "Unknown admin" when the lookup no longer finds them.
     */
    static ActorRef actor(UUID adminId, Map<UUID, String> namesById) {
        return adminId == null ? null : ActorRefs.fromAdminId(adminId, namesById);
    }
}
