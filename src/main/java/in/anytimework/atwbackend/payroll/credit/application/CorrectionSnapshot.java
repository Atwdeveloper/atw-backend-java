package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What a correction credit's change was worked out from (plan §18 AS; spec §0.2: every amount can be explained
 * later), saved as JSON in its {@code payroll_credit.settings_snapshot}. A correction keeps its original's versions
 * (the lock period, the Pay Structure version, the minimum wage rate) by id and its original's settings by reference:
 * it was worked out with exactly the original's saved inputs, so this keeps only what differs, the corrected facts,
 * and what the monthly ceilings did to it.
 *
 * <p>The credit detail view shows the JSON as it is. The correction engine reads back only {@link #limitedChange} of
 * the day's earlier corrections: the parts of statutory increases a ceiling cut, which a later decrease uses up first
 * (they were never deducted).</p>
 *
 * @param originalCreditId      the credit this correction corrects
 * @param dayKind               the corrected day: worked, a paid day off or an absence
 * @param checkInAt             the corrected check-in (worked days only)
 * @param checkOutAt            the corrected check-out (worked days only)
 * @param minutesInShift        the corrected minutes inside the shift (worked days only)
 * @param overtimeMinutes       the corrected approved overtime minutes
 * @param unitsCompleted        the corrected approved units (Piece Rate)
 * @param weekOffWorkPayable    whether the corrected day's Week-off Work pay is payable
 * @param targetFacts           the facts the engine ran with for what the day should pay: the corrected facts and the
 *                              original's pinned rest; {@code null} when the corrected day no longer pays this credit
 *                              type (the target is zero)
 * @param statutoryVersions     the statutory category versions of the original, which the correction used
 * @param limitedChange         per capped statutory row (Employee PF today): the change in the part a monthly ceiling
 *                              kept from being deducted; above 0 when this correction's increase was cut, below 0 when
 *                              a decrease used up an earlier cut part first
 * @param runningTotalShortfall per capped statutory row: the amount a decrease could not take off the month's running
 *                              total because the total stops at zero (normally empty)
 */
record CorrectionSnapshot(UUID originalCreditId, DayKind dayKind, Instant checkInAt, Instant checkOutAt,
                          Integer minutesInShift, Integer overtimeMinutes, BigDecimal unitsCompleted,
                          boolean weekOffWorkPayable, CreditSnapshot.Facts targetFacts,
                          List<VacancyPayQuote.StatutoryVersionUsed> statutoryVersions,
                          Map<UUID, BigDecimal> limitedChange, Map<UUID, BigDecimal> runningTotalShortfall) {

    /** The snapshot of a correction of {@code originalCreditId} to the corrected {@code day}. */
    static CorrectionSnapshot of(UUID originalCreditId, PayrollIngestionRequest.Day day,
                                 CreditSnapshot.Facts targetFacts,
                                 List<VacancyPayQuote.StatutoryVersionUsed> statutoryVersions,
                                 Map<UUID, BigDecimal> limitedChange, Map<UUID, BigDecimal> runningTotalShortfall) {
        return new CorrectionSnapshot(originalCreditId, day.kind(), day.checkInAt(), day.checkOutAt(),
                day.minutesInShift(), day.overtimeMinutes(), day.unitsCompleted(), day.weekOffWorkPayable(),
                targetFacts, statutoryVersions, limitedChange, runningTotalShortfall);
    }
}
