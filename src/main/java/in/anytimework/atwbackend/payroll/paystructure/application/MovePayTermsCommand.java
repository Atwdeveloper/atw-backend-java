package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeScope;

import java.time.LocalDate;
import java.util.UUID;

/**
 * A Super Admin's "Move to a newer version" (payroll redesign step 2e): put one running vacancy, or every running
 * vacancy of the version's type, on the ACTIVE Pay Structure version {@code payStructureVersionId} from
 * {@code effectiveFrom}. The preview and the save take the same command; the preview ignores the reason.
 *
 * @param scope                 {@code VACANCY} (one vacancy: send {@code vacancyId}) or {@code TYPE} (every running
 *                              vacancy of the version's type: send none)
 * @param vacancyId             the vacancy, for scope {@code VACANCY} only
 * @param payStructureVersionId the ACTIVE version to move to: a newer version of the vacancy's own Pay Structure,
 *                              starting on or before {@code effectiveFrom}
 * @param effectiveFrom         the first day of the new terms: tomorrow (IST) or later, any day of the month
 * @param reason                why; required to save, kept for the audit trail, never emailed to companies
 */
public record MovePayTermsCommand(VacancyPayChangeScope scope, UUID vacancyId, UUID payStructureVersionId,
                                  LocalDate effectiveFrom, String reason) {
}
