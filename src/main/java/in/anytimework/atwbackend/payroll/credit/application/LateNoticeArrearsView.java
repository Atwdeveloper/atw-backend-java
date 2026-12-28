package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One late government notice on the late-notices list (step 2a-3, plan §18 AT-10): the statutory version saved for a
 * date that had already started, and what payroll did about the credits already made for its dates.
 *
 * @param statutoryCategoryVersionId the notice (its statutory version)
 * @param categoryId                 its statutory category
 * @param categoryCode               the category's code (e.g. ESIC)
 * @param categoryName               the category's name
 * @param effectiveFrom              the first day the notice is in force
 * @param effectiveTo                the last day: the day before the category's next live version; {@code null} while
 *                                   none is saved (open)
 * @param reason                     why the law changed, as the Super Admin wrote it
 * @param savedAt                    when the notice was saved
 * @param savedBy                    who saved it, resolved for display
 * @param status                     what payroll did with it (see {@link Status})
 * @param notAutomaticReason         NOT_AUTOMATIC only: why payroll works out no arrears for it
 * @param rateChanges                the rows whose rate the notice changes, in display order (empty for a category's
 *                                   first version, or when no rate changes)
 * @param daysPosted                 the days arrears were posted on (one correction header per assignment and day)
 * @param creditsPosted              the arrears credits posted, FORFEITED ones not counted
 * @param workerStatutoryTotal       the change in worker statutory over those credits (either sign, 6 decimals)
 * @param companyStatutoryTotal      the change in company statutory over those credits (either sign, 6 decimals)
 * @param lastRunAt                  when payroll last worked on it; {@code null} before the first run
 * @param completedAt                when it finished (DONE or NOT_AUTOMATIC); {@code null} while not finished
 * @param lastSummary                what the last run did, in plain words; {@code null} before the first run
 */
public record LateNoticeArrearsView(
        UUID statutoryCategoryVersionId,
        UUID categoryId,
        String categoryCode,
        String categoryName,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String reason,
        Instant savedAt,
        ActorRef savedBy,
        Status status,
        String notAutomaticReason,
        List<RateChange> rateChanges,
        long daysPosted,
        long creditsPosted,
        BigDecimal workerStatutoryTotal,
        BigDecimal companyStatutoryTotal,
        Instant lastRunAt,
        Instant completedAt,
        String lastSummary
) {

    public LateNoticeArrearsView {
        rateChanges = rateChanges == null ? List.of() : List.copyOf(rateChanges);
    }

    /** What payroll did with a late notice. */
    public enum Status {
        /** Payroll hasn't picked it up yet (it does right after the save, and every night). */
        NOT_STARTED,
        /**
         * Payroll started on it and isn't finished: days still to look at, the settle time after the save not over
         * yet, or a pass with a failed day.
         */
        PENDING,
        /** Every credit already made for its dates got its arrears, needed none, or was flagged for staff. */
        DONE,
        /** It isn't only a rate change: payroll works out no arrears for it; staff settle them by hand. */
        NOT_AUTOMATIC
    }

    /**
     * One row whose rate the notice changes.
     *
     * @param componentId    the statutory row
     * @param name           the row's name in the notice
     * @param paidBy         who pays it in the notice
     * @param oldRatePercent the rate in the version the notice replaced
     * @param newRatePercent the rate in the notice
     */
    public record RateChange(UUID componentId, String name, PaidBy paidBy, BigDecimal oldRatePercent,
                             BigDecimal newRatePercent) {
    }
}
