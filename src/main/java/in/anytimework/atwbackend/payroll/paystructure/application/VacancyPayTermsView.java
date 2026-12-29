package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeKind;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * A vacancy's locked pay terms (plan §10 {@code GET /vacancies/{vacancyId}/pay-terms}): its periods, oldest first,
 * each with the Pay Structure version, the complete values and the quote saved with it. Publishing creates the first
 * period; a Super Admin's move to a newer version or lock break adds a later one from a future date (step 2e), and
 * the earlier periods stay as they were, as history.
 */
public record VacancyPayTermsView(UUID vacancyId, List<Period> periods) {

    /**
     * Where a period stands on today's date (IST): only one period pays on a given day, the latest one that has
     * started.
     */
    public enum PeriodStatus {
        /** A later period has started, so this one no longer pays. */
        ENDED,
        /** It has started and no later period has: the terms that pay today. */
        IN_FORCE,
        /**
         * It starts after today: a saved move or lock break (its change can still be cancelled), or a first period
         * that starts on the vacancy's first day, still to come.
         */
        SCHEDULED
    }

    /**
     * One period.
     *
     * @param effectiveTo   the period's last day: the day before the next period starts; {@code null} for the last
     *                      period, which runs until the vacancy ends
     * @param status        ended, in force or scheduled on today's date (IST)
     * @param changeId      the step 2e change (a move or a lock break) that added this period: its details and its
     *                      cancel go through the change endpoints; {@code null} for the PUBLISH period
     * @param changedBy     who published, moved the vacancy or broke the lock; {@code System} when unknown
     * @param quoteSnapshot the quote saved with the period, as saved ({@code {"backfilled": true}} for periods V73
     *                      backfilled)
     */
    public record Period(UUID id, LocalDate effectiveFrom, LocalDate effectiveTo, PeriodStatus status,
                         VacancyPayChangeKind changeKind, UUID changeId, String reason, ActorRef changedBy,
                         Instant createdAt, UUID payStructureVersionId, Integer versionNo, List<Value> values,
                         @Schema(types = {"object"},
                                 additionalProperties = Schema.AdditionalPropertiesValue.TRUE,
                                 description = "The cost quote saved with the period, as it was saved: "
                                         + "the `VacancyPayQuote` the publish, move or lock break used, or "
                                         + "`{\"backfilled\": true}` for a period the V73 migration backfilled.")
                         Object quoteSnapshot) {
    }

    /**
     * One locked value; {@code name}, {@code unitLabel} and the limits are the period's version's, all {@code null}
     * (and {@code breakable} false) when the component isn't found in it.
     *
     * @param companyMin     the version's lower limit for the company's value
     * @param companyMax     the version's upper limit; equal to the lower one when the value is fixed
     * @param startsAfterMin Overtime Pay's lowest "starts after" hours; {@code null} for every other component
     * @param startsAfterMax Overtime Pay's highest "starts after" hours; {@code null} for every other component
     * @param breakable      whether a Super Admin may break the lock on this value: a company choice of the version
     *                       (its value, or Overtime Pay's hours, can move), except Festival Pay, which is never set per
     *                       vacancy: each company festival sets its own multiplier (step 2f). A lock break starts from the vacancy's last
     *                       period and stays inside these limits, so read it there
     */
    public record Value(UUID componentId, String name, BigDecimal value, String unitLabel, Integer startsAfterHours,
                        BigDecimal companyMin, BigDecimal companyMax, Integer startsAfterMin, Integer startsAfterMax,
                        boolean breakable) {
    }
}
