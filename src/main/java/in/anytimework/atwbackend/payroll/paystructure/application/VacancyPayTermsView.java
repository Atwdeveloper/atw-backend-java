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
 * each with the Pay Structure version, the complete values and the quote saved with it.
 */
public record VacancyPayTermsView(UUID vacancyId, List<Period> periods) {

    /**
     * One period.
     *
     * @param changedBy     who published (or, in Phase 2, moved or broke the lock); {@code System} when unknown
     * @param quoteSnapshot the quote saved with the period, as saved ({@code {"backfilled": true}} for periods V73
     *                      backfilled)
     */
    public record Period(UUID id, LocalDate effectiveFrom, VacancyPayChangeKind changeKind, String reason,
                         ActorRef changedBy, Instant createdAt, UUID payStructureVersionId, Integer versionNo,
                         List<Value> values,
                         @Schema(types = {"object"},
                                 additionalProperties = Schema.AdditionalPropertiesValue.TRUE,
                                 description = "The cost quote saved with the period, as it was saved: "
                                         + "the `VacancyPayQuote` the publish used, or "
                                         + "`{\"backfilled\": true}` for a period the V73 migration backfilled.")
                         Object quoteSnapshot) {
    }

    /** One locked value; {@code name} and {@code unitLabel} are the version's. */
    public record Value(UUID componentId, String name, BigDecimal value, String unitLabel, Integer startsAfterHours) {
    }
}
