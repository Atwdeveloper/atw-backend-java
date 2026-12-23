package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * The "narrow to one assignment, vacancy or company" filter the attendance screens share: attendance rows only carry
 * the {@code vacancy_application_id}, so a vacancy or company is expanded into its assignments through the vacancy
 * module's lookup (never its repositories). The MOST SPECIFIC id given wins (application &gt; vacancy &gt; company).
 */
final class AssignmentIdFilter {

    private AssignmentIdFilter() {
    }

    /**
     * @return the assignment ids to keep; {@code null} when no filter was asked for (distinct from an empty set: a filter
     *         that matched nothing, so the caller returns nothing without querying)
     */
    static Set<UUID> resolve(VacancyAssignmentLookupService lookup, UUID vacancyApplicationId, UUID vacancyId,
                             UUID companyId) {
        if (vacancyApplicationId != null) {
            return Set.of(vacancyApplicationId);
        }
        if (vacancyId != null) {
            return new HashSet<>(lookup.applicationIdsForVacancy(vacancyId));
        }
        if (companyId != null) {
            return new HashSet<>(lookup.applicationIdsForCompany(companyId));
        }
        return null;
    }
}
