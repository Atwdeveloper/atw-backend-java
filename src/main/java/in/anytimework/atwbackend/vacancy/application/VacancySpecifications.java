package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.springframework.data.jpa.domain.Specification;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Dynamic multi-field filtering for the admin vacancy list - same {@link Specification}-per-filter
 * pattern as {@code company.application.CompanySpecifications}/{@code masterdata.application.MinimumWageRateSpecifications}.
 * Composed and combined by the service via {@code shared.persistence.Specifications.allOf} - never via
 * {@code Specification.where(null).and(...)}, which throws on this project's Spring Data version.
 */
final class VacancySpecifications {

    private VacancySpecifications() {
    }

    static Specification<Vacancy> hasStatus(Set<VacancyStatus> statuses) {
        return (root, query, cb) -> root.get("status").in(statuses);
    }

    static Specification<Vacancy> hasVacancyType(Set<VacancyType> vacancyTypes) {
        return (root, query, cb) -> root.get("vacancyType").in(vacancyTypes);
    }

    /** Single-valued tenant scope (e.g. a company viewing only its own postings) - deliberately not a multiselect, unlike every other filter here. */
    static Specification<Vacancy> hasCompanyId(UUID companyId) {
        return (root, query, cb) -> cb.equal(root.get("companyId"), companyId);
    }

    static Specification<Vacancy> hasDesignationId(Set<UUID> designationIds) {
        return (root, query, cb) -> root.get("designationId").in(designationIds);
    }

    static Specification<Vacancy> matchesSearch(String term) {
        String pattern = "%" + term.trim().toLowerCase(Locale.ROOT) + "%";
        return (root, query, cb) -> cb.like(cb.lower(root.get("vacancyCode")), pattern);
    }
}
